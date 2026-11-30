import fs from 'node:fs/promises';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const safeName = name => typeof name === 'string' && /^[\p{L}\p{N}_.-]+$/u.test(name) && !['.', '..'].includes(name);
export function createBridge(root, getBot, getLoader) {
  const supports = new Map();
  let activeSandbox = false;
  async function configs() {
    const output = [];
    for (const entry of await fs.readdir(path.join(root, 'plugins'), { withFileTypes: true })) {
      if (!entry.isDirectory() || !safeName(entry.name)) continue;
      const file = path.join(root, 'plugins', entry.name, 'guoba.support.js');
      try {
        const stat = await fs.lstat(file); if (!stat.isFile()) continue;
        let cached = supports.get(file);
        if (!cached || cached.time !== stat.mtimeMs) {
          const mod = await import(pathToFileURL(file).href + '?v=' + stat.mtimeMs);
          const support = await mod.supportGuoba();
          cached = { time: stat.mtimeMs, support }; supports.set(file, cached);
        }
        const support = cached.support, config = support.configInfo;
        output.push({ name: entry.name, title: support.pluginInfo?.title || entry.name,
          description: support.pluginInfo?.description || '', hasConfig: !!config?.getConfigData,
          editable: typeof config?.setConfigData === 'function', config });
      } catch (error) { output.push({ name: entry.name, title: entry.name, hasConfig: false, error: String(error.message) }); }
    }
    return output;
  }
  async function rules() {
    const loader = await getLoader();
    return (loader.priority || []).map(item => ({ name: item.plugin?.name || item.name || item.key,
      key: item.key, priority: item.priority, rules: (item.plugin?.rule || []).map(rule => ({ fnc: rule.fnc,
        reg: String(rule.reg?.source || rule.reg), permission: rule.permission || '' })) }));
  }
  return async function call(route, body) {
    const url = new URL(route, 'http://local.invalid');
    if (url.pathname === '/api/system-info') {
      const bot = getBot(); return { version: JSON.parse(await fs.readFile(path.join(root, 'package.json'), 'utf8')).version,
        node: process.version, memory: process.memoryUsage(), uptime: process.uptime(), bots: Object.entries(bot.bots || {}).filter(([id]) => id !== 'jiuli-app-sandbox').map(([id, value]) => ({ id, nickname: value.nickname, adapter: value.adapter?.name })) };
    }
    if (url.pathname === '/api/plugins-config/list') return { plugins: (await configs()).map(({ config, ...metadata }) => metadata) };
    if (url.pathname.startsWith('/api/plugins-config/')) {
      const name = decodeURIComponent(url.pathname.split('/').at(-1)); if (!safeName(name)) throw Error('插件路径无效');
      const plugin = (await configs()).find(item => item.name === name);
      if (!plugin?.config) throw Error('该插件没有有效的 guoba.support.js / configInfo');
      if (!body) return { name, schemas: plugin.config.schemas || [], data: await plugin.config.getConfigData() };
      if (typeof plugin.config.setConfigData !== 'function') throw Error('插件配置为只读');
      class Result {
        constructor(code, result, message) { Object.assign(this, { code, result, message }); }
        static ok(result, message = '保存成功') { return new Result(0, result, message); }
        static error(code, message) { return new Result(typeof code === 'number' ? code : -1, {}, message || String(code)); }
        static VOID = Symbol('VOID');
      }
      const output = await plugin.config.setConfigData(body, { Result });
      if (output?.code && output.code !== 0 || output?.ok === false) throw Error(output.message || '插件拒绝保存');
      return { ok: true, message: output?.message || '保存成功' };
    }
    if (url.pathname === '/api/sandbox/rules') return { plugins: await rules() };
    if (url.pathname === '/api/sandbox/match') {
      const text = String(body?.text || '').slice(0, 16000), matches = [];
      for (const plugin of await rules()) for (const rule of plugin.rules) {
        try { if (new RegExp(rule.reg).test(text)) matches.push({ ...rule, name: plugin.name, key: plugin.key }); } catch {}
      }
      return { query: text, matches };
    }
    if (url.pathname === '/api/sandbox/run') {
      if (activeSandbox) throw Error('另一个沙盒任务尚未结束');
      const bot = getBot(), loader = await getLoader(), captured = [], id = 'jiuli-app-sandbox';
      if (!body || typeof body.message !== 'string' || body.message.length > 16000 || !Array.isArray(body.segments || [])) throw Error('模拟消息格式无效');
      activeSandbox = true;
      const user = Number(body.userId || 80000000), group = Number(body.groupId || 10000000);
      const send = async message => { if (captured.length >= 100) throw Error('沙盒回复超过100条'); captured.push({ text: typeof message === 'string' ? message : '', message }); return { message_id: 'sandbox-' + captured.length }; };
      const member = { user_id: user, nickname: body.nickname || '沙盒用户', card: '', is_admin: !!body.isAdmin, is_owner: !!body.isOwner, role: body.isOwner ? 'owner' : body.isAdmin ? 'admin' : 'member' };
      const friend = { user_id: user, nickname: member.nickname, sendMsg: send, getInfo: async () => member, makeForwardMsg: async nodes => nodes };
      const room = { group_id: group, group_name: body.groupName || '沙盒群', name: body.groupName || '沙盒群', sendMsg: send,
        pickMember: () => member, getMemberMap: async () => new Map([[user, member]]), getInfo: async () => ({ group_id: group }), makeForwardMsg: async nodes => nodes, mute_left: 0, is_admin: true };
      const fake = { uin: id, self_id: id, nickname: 'App 沙盒', adapter: { id: 'jiuli-app', name: 'AppSandbox' },
        fl: new Map(), gl: new Map(), pickFriend: () => friend, pickGroup: () => room, pickMember: () => member,
        sendPrivateMsg: send, sendGroupMsg: send, makeForwardMsg: async nodes => nodes, stat: {} };
      const previous = bot.bots[id]; bot.bots[id] = fake;
      try {
        const event = { self_id: id, bot: fake, user_id: user, sender: member, friend, member,
          post_type: 'message', message_type: body.chatType === 'private' ? 'private' : 'group', sub_type: body.chatType === 'private' ? 'friend' : 'normal',
          time: Math.floor(Date.now() / 1000), message_id: 'sandbox-' + Date.now(), raw_message: String(body.message || ''),
          message: [{ type: 'text', text: String(body.message || '') }, ...(body.segments || [])], isMaster: !!body.asMaster, reply: send };
        if (event.message_type === 'group') { event.group_id = group; event.group = room; event.group_name = room.group_name; }
        if (body.atBot) event.message.push({ type: 'at', qq: id });
        bot.prepareEvent?.(event);
        await loader.deal(event);
        return { ok: true, captured, matched: captured.length > 0, note: '在框架真实插件链执行；回复由App捕获。插件自身文件和网络副作用仍然存在。' };
      } finally { if (previous) bot.bots[id] = previous; else delete bot.bots[id]; activeSandbox = false; }
    }
    if (url.pathname.startsWith('/api/db/redis/')) {
      const redis = globalThis.redis; if (!redis) throw Error('框架 Redis 未就绪');
      const command = (...args) => redis.sendCommand(args.map(String));
      const key = body?.key || url.searchParams.get('key');
      if (url.pathname.endsWith('/scan')) {
        const result = await command('SCAN', url.searchParams.get('cursor') || '0', 'MATCH', url.searchParams.get('pattern') || '*', 'COUNT', '100');
        return { cursor: String(result[0]), keys: result[1] };
      }
      if (typeof key !== 'string' || !key || key.length > 2048) throw Error('Redis 键无效');
      if (url.pathname.endsWith('/get')) {
        const type = await command('TYPE', key), ttl = await command('TTL', key);
        const actions = { string: ['GET'], hash: ['HGETALL'], list: ['LRANGE', '0', '999'], set: ['SMEMBERS'], zset: ['ZRANGE', '0', '999', 'WITHSCORES'] };
        const action = actions[type]; let value = action ? await command(action[0], key, ...action.slice(1)) : null;
        if (type === 'hash' && Array.isArray(value)) value = Object.fromEntries(Array.from({ length: Math.floor(value.length / 2) }, (_, index) => [value[index * 2], value[index * 2 + 1]]));
        if (type === 'zset' && Array.isArray(value)) value = Array.from({ length: Math.floor(value.length / 2) }, (_, index) => ({ value: value[index * 2], score: Number(value[index * 2 + 1]) }));
        return { type, ttl, value };
      }
      if (url.pathname.endsWith('/del')) { await command('DEL', key); return { ok: true }; }
      if (url.pathname.endsWith('/set')) {
        const ttl = Number(body.ttl); if (!Number.isInteger(ttl) || ttl < -1) throw Error('TTL无效');
        const type = body.type, value = body.value;
        const parsed = type === 'string' ? value : JSON.parse(value);
        let args;
        if (type === 'string') args = ['SET', key, value];
        else if (type === 'hash' && parsed && !Array.isArray(parsed)) args = ['HSET', key, ...Object.entries(parsed).flat()];
        else if (type === 'zset' && Array.isArray(parsed)) args = ['ZADD', key, ...parsed.flatMap(item => {
          if (!item || !Number.isFinite(Number(item.score)) || typeof item.value !== 'string') throw Error('zset需填写value和score对象数组');
          return [item.score, item.value];
        })];
        else if (['list', 'set'].includes(type) && Array.isArray(parsed)) args = [type === 'list' ? 'RPUSH' : 'SADD', key, ...parsed];
        else throw Error('Redis类型或值格式无效');
        if (args.length < 3) throw Error('不能保存空集合');
        const transaction = redis.multi(); transaction.addCommand(['DEL', key]); transaction.addCommand(args.map(String));
        if (ttl >= 0) transaction.addCommand(['EXPIRE', key, String(ttl)]);
        const result = await transaction.exec(); if (result?.some(item => item instanceof Error)) throw Error('Redis事务失败');
        return { ok: true };
      }
    }
    throw Error('本机桥接不支持此操作：' + url.pathname);
  };
}

const directory = process.env.JIULI_APP_BRIDGE;
if (directory) {
  let busy = false, handler;
  const timer = setInterval(async () => {
    if (busy || !globalThis.Bot?.bots || globalThis.Bot.stat?.stage) return;
    busy = true;
    try {
      handler ||= createBridge(process.cwd(), () => globalThis.Bot, async () => (await import(pathToFileURL(path.join(process.cwd(), 'lib/plugins/loader.js')).href)).default);
      const requests = (await fs.readdir(directory)).filter(name => /^[a-f0-9-]{36}\.request$/.test(name)).slice(0, 8);
      for (const name of requests) {
        const file = path.join(directory, name), stat = await fs.lstat(file);
        if (!stat.isFile() || stat.size > 1024 * 1024) continue;
        const request = JSON.parse(await fs.readFile(file, 'utf8'));
        await fs.unlink(file);
        if (Date.now() - request.created > 25000) continue;
        let result;
        try { result = await handler(request.path, request.body); }
        catch (error) { result = { error: String(error.message || error).slice(0, 2000) }; }
        const output = path.join(directory, name.replace('.request', '.response'));
        let text = JSON.stringify(result, (_, value) => typeof value === 'bigint' ? String(value) : value);
        if (Buffer.byteLength(text) > 4 * 1024 * 1024) text = JSON.stringify({ error: '结果过大，请缩小范围' });
        await fs.writeFile(output + '.tmp', text, { mode: 0o600 }); await fs.rename(output + '.tmp', output);
      }
    } catch (error) { console.error('[AppBridge]', String(error.message).slice(0, 300)); }
    finally { busy = false; }
  }, 200);
  timer.unref();
}
