import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createBridge } from '../../app/src/main/assets/runtime/app-bridge.mjs';
import { spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { fileURLToPath } from 'node:url';

test('native Guoba support contract, nested config and rejected setters', async () => {
  const root = await fs.mkdtemp(path.join(os.tmpdir(), 'jiuli-bridge-'));
  await fs.mkdir(path.join(root, 'plugins', 'fixture'), { recursive: true });
  await fs.writeFile(path.join(root, 'package.json'), JSON.stringify({ type: 'module', version: 'test' }));
  await fs.writeFile(path.join(root, 'plugins', 'fixture', 'guoba.support.js'), `
    let data = { enabled: true, nested: { count: 3 } };
    export const supportGuoba = () => ({ pluginInfo: { title: 'Fixture' }, configInfo: {
      schemas: [{ field: 'enabled', component: 'Switch' }],
      getConfigData: () => structuredClone(data),
      setConfigData: (flat, { Result }) => { if (flat.reject) return Result.error('rejected'); data.nested.count = flat['nested.count']; return Result.ok({}, 'saved'); }
    }});
  `);
  const call = createBridge(root, () => ({ bots: {} }), async () => ({}));
  const plugins = await call('/api/plugins-config/list');
  assert.equal(plugins.plugins[0].hasConfig, true);
  assert.equal(plugins.plugins[0].config, undefined);
  assert.equal((await call('/api/plugins-config/fixture')).data.nested.count, 3);
  assert.equal((await call('/api/plugins-config/fixture', { 'nested.count': 9 })).ok, true);
  assert.equal((await call('/api/plugins-config/fixture')).data.nested.count, 9);
  await assert.rejects(call('/api/plugins-config/fixture', { reject: true }), /rejected/);
  await assert.rejects(call('/api/plugins-config/%2e%2e%2fsecret'), /路径/);
});

test('sandbox dispatch awaits framework loader and captures fake-account replies', async () => {
  const bot = { bots: { existing: { nickname: 'real' } }, prepareEvent: event => { event.prepared = true; } };
  let saw;
  const loader = { priority: [{ key: 'fixture', plugin: { name: 'Test', rule: [{ reg: '^#test', fnc: 'echo' }] } }],
    deal: async event => { saw = event; await event.group.sendMsg('captured: ' + event.raw_message); } };
  const call = createBridge('.', () => bot, async () => loader);
  assert.equal((await call('/api/sandbox/match', { text: '#test hello' })).matches.length, 1);
  const result = await call('/api/sandbox/run', { message: '#test hello', groupId: '10000', userId: '80000', chatType: 'group', atBot: true });
  assert.equal(saw.prepared, true);
  assert.equal(saw.bot.adapter.name, 'AppSandbox');
  assert.equal(result.captured[0].text, 'captured: #test hello');
  assert.deepEqual(Object.keys(bot.bots), ['existing']);
});

test('sandbox failures release fake identity and reject unsupported bridge methods', async () => {
  const bot = { bots: {} };
  const call = createBridge('.', () => bot, async () => ({ deal: async () => { throw Error('plugin failed'); } }));
  await assert.rejects(call('/api/sandbox/run', { message: 'test' }), /plugin failed/);
  assert.deepEqual(bot.bots, {});
  await assert.rejects(call('/api/arbitrary-command', {}), /不支持/);
});

test('Redis update validates before atomic replacement', async () => {
  const commands = [];
  globalThis.redis = { multi: () => ({ addCommand: command => commands.push(command), exec: async () => ['OK'] }) };
  const call = createBridge('.', () => ({}), async () => ({}));
  await assert.rejects(call('/api/db/redis/set', { key: 'test', type: 'list', value: 'bad JSON', ttl: -1 }));
  assert.equal(commands.length, 0);
  await call('/api/db/redis/set', { key: 'test', type: 'list', value: '["a","b"]', ttl: 30 });
  assert.deepEqual(commands, [['DEL', 'test'], ['RPUSH', 'test', 'a', 'b'], ['EXPIRE', 'test', '30']]);
  delete globalThis.redis;
});

test('preloaded bridge exchanges requests over private files in framework child', async () => {
  const root = await fs.mkdtemp(path.join(os.tmpdir(), 'jiuli-ipc-'));
  const ipc = path.join(root, 'ipc'); await fs.mkdir(ipc);
  await fs.mkdir(path.join(root, 'lib', 'plugins'), { recursive: true });
  await fs.writeFile(path.join(root, 'package.json'), '{"type":"module","version":"fixture"}');
  await fs.writeFile(path.join(root, 'lib', 'plugins', 'loader.js'), 'export default { priority: [] };');
  const bootstrap = path.join(root, 'bootstrap.mjs');
  await fs.writeFile(bootstrap, 'globalThis.Bot = { bots: {}, stat: { stage: "" } }; setInterval(()=>{},1000);');
  const bridge = new URL('../../app/src/main/assets/runtime/app-bridge.mjs', import.meta.url).href;
  const child = spawn(process.execPath, ['--import', bridge, bootstrap], { cwd: root, env: { ...process.env, JIULI_APP_BRIDGE: ipc }, stdio: 'pipe' });
  try {
    const id = randomUUID();
    await fs.writeFile(path.join(ipc, id + '.request'), JSON.stringify({ path: '/api/system-info', created: Date.now() }));
    const result = path.join(ipc, id + '.response');
    let text;
    for (let attempt = 0; attempt < 50; attempt++) {
      try { text = await fs.readFile(result, 'utf8'); break; } catch { await new Promise(resolve => setTimeout(resolve, 100)); }
    }
    assert.equal(JSON.parse(text).version, 'fixture');
    assert.deepEqual(JSON.parse(text).bots, []);
  } finally { if (child.exitCode === null) { const exited = new Promise(resolve => child.once('exit', resolve)); child.kill(); await exited; } }
});
