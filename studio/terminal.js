import { Terminal } from "@xterm/xterm";
import { FitAddon } from "@xterm/addon-fit";
import "@xterm/xterm/css/xterm.css";

const initial = JSON.parse(JiuLi.initial());
const terminal = new Terminal({
  cursorBlink: true,
  scrollback: 6000,
  fontSize: initial.fontSize || 14,
  fontFamily: "monospace",
  disableStdin: true, // The native command field is the sole keyboard target.
  allowProposedApi: false,
});
function setAppearance(background, dark) {
  const foreground = dark ? "#FFFFFF" : "#101014";
  terminal.options.theme = {
    background, foreground, cursor: dark ? "#C3D7FF" : "#3446A5",
    red: dark ? "#FF8994" : "#8D1220", green: dark ? "#98D8AD" : "#145330",
    blue: dark ? "#8FB8FF" : "#1A4587", yellow: dark ? "#F1D08A" : "#664409",
    magenta: dark ? "#D2AAFF" : "#552976", cyan: dark ? "#8CDCE2" : "#125B65",
  };
  for (const node of [document.documentElement, document.body]) {
    node.style.backgroundColor = background;
    node.style.color = foreground;
  }
}
setAppearance(initial.background || (initial.dark ? "#000000" : "#F8FAFC"), initial.dark);
const root = document.getElementById("root");
root.style.padding = "6px"; // FitAddon must see the same padding on its first measurement.
const fit = new FitAddon();
terminal.loadAddon(fit);
terminal.open(document.getElementById("root"));
let ptySizeTimer = 0, sentPtySize = false;
terminal.onResize(({ cols, rows }) => {
  clearTimeout(ptySizeTimer);
  if (!sentPtySize) {
    sentPtySize = true;
    JiuLi.resize(cols, rows);
  } else {
    // Animate the viewport locally. Avoid waking the shell for every intermediate IME height.
    ptySizeTimer = setTimeout(() => JiuLi.resize(cols, rows), 75);
  }
});
let fitFrame = 0, fitTimer = 0, lastFit = -Infinity;
function resize() {
  if (fitFrame || fitTimer) return;
  const measure = () => {
    fitTimer = 0;
    fitFrame = requestAnimationFrame(() => {
      fitFrame = 0;
      if (root.clientWidth <= 12 || root.clientHeight <= 12) return;
      lastFit = performance.now();
      fit.fit();
    });
  };
  const delay = 45 - (performance.now() - lastFit);
  if (delay > 0) fitTimer = setTimeout(measure, delay);
  else measure();
}
new ResizeObserver(resize).observe(root);
resize();
const style = document.createElement("style");
style.textContent = `
  #root {touch-action:none}
  #terminal-copy {position:absolute;inset:0;margin:0;padding:12px;overflow:auto;white-space:pre-wrap;
    overflow-wrap:anywhere;font-family:monospace;line-height:1.45;touch-action:pan-y;user-select:text;
    -webkit-user-select:text;background:inherit;color:inherit}
`;
document.head.appendChild(style);
const copyView = document.createElement("pre");
copyView.id = "terminal-copy"; copyView.hidden = true;
document.body.appendChild(copyView);
let copying = false, touchY = null, remainder = 0, pendingLines = 0, frame = 0;
// Android touch gestures must scroll xterm's buffer, not the WebView document.
root.addEventListener("touchstart", e => {
  if (e.touches.length === 1) { touchY = e.touches[0].clientY; remainder = 0; }
}, { passive: true });
root.addEventListener("touchmove", e => {
  if (copying || touchY === null || e.touches.length !== 1) return;
  const y = e.touches[0].clientY, pixels = y - touchY + remainder;
  const height = Math.max(8, root.clientHeight / Math.max(1, terminal.rows));
  const lines = Math.trunc(pixels / height);
  remainder = pixels - lines * height; touchY = y; pendingLines -= lines;
  if (!frame) frame = requestAnimationFrame(() => {
    terminal.scrollLines(pendingLines); pendingLines = 0; frame = 0;
  });
  if (e.cancelable) e.preventDefault();
}, { passive: false });
root.addEventListener("touchend", () => { touchY = null; });
root.addEventListener("touchcancel", () => { touchY = null; });
const text = () => {
  const buffer = terminal.buffer.active, lines = [];
  const maxSelection = 512000;
  let length = 0;
  for (let i = buffer.length - 1; i >= 0 && length < maxSelection; i--) {
    const line = buffer.getLine(i)?.translateToString(true) || "";
    lines.push(line); length += line.length + 1;
  }
  return lines.reverse().join("\n").slice(-maxSelection);
};
function selectionMode(enabled) {
  copying = enabled; copyView.hidden = !enabled; root.style.visibility = enabled ? "hidden" : "";
  if (enabled) {
    copyView.textContent = text(); copyView.style.fontSize = `${terminal.options.fontSize}px`;
    JiuLi.notice("长按文字拖动选择，可用系统复制菜单，或点「复制选中」。");
  } else { window.getSelection()?.removeAllRanges(); resize(); }
}
window.JiuLiTerminal = {
  setAppearance,
  clear: () => terminal.clear(),
  text,
  setFontSize: size => {
    const next = Math.max(8, Math.min(64, size));
    if (next === terminal.options.fontSize) return;
    terminal.options.fontSize = next;
    copyView.style.fontSize = `${next}px`;
    resize();
  },
  selectionMode,
  copySelection: () => {
    const value = copying ? window.getSelection()?.toString() : terminal.getSelection();
    if (value) JiuLi.copy(value); else JiuLi.notice("请先进入选择复制模式，再长按选择需要的文字。");
  },
  selectAll: () => {
    if (!copying) selectionMode(true);
    const range = document.createRange(); range.selectNodeContents(copyView);
    const selection = window.getSelection(); selection.removeAllRanges(); selection.addRange(range);
  },
  bottom: () => { terminal.scrollToBottom(); if (copying) copyView.scrollTop = copyView.scrollHeight; },
  viewport: () => ({ top: terminal.buffer.active.viewportY, bottom: terminal.buffer.active.baseY }),
};
// Color plain logs while preserving terminal control sequences, prompts and progress rewrites.
const logColors = [
  [31, /(?:^\s*(?:(?:fatal|error|err|npm error)\b|失败|错误|安装失败)|\[(?:error|fatal|err)\]|^E:|^Err:\d|(?:^|\s)(?:ERR_[A-Z_]+|Traceback \(most recent call last\)))/i],
  [33, /(?:^\s*(?:warning|warn|npm warn)\b|\[(?:warn|warning)\]|^W:|^Ign:\d)/i],
  [32, /(?:^\s*(?:done\b|success\b|已完成|安装完成|SHA-256 校验通过)|\[(?:success|mark)\]|^Setting up )/i],
  [36, /(?:^\s*(?:Get:\d|Hit:\d|Receiving objects:|Resolving deltas:|Cloning into |Progress:|Unpacking )|\[(?:info|debug)\])/i],
];
let remainderLine = "", continued = false, nativeStyle = false;
function highlightLine(line) {
  const body = line.replace(/\r$/, "");
  if (/[\x00-\x08\x0b-\x1f\x7f-\x9f]/.test(body)) {
    for (const sgr of body.matchAll(/\x1b\[([\d;:]*)m/g)) {
      const code = Number(sgr[1].split(/[;:]/, 1)[0]);
      if (code === 0 || code === 39) nativeStyle = false;
      else if ((code >= 30 && code <= 38) || (code >= 90 && code <= 97)) nativeStyle = true;
    }
    return line;
  }
  if (nativeStyle) return line;
  const match = logColors.find(([, pattern]) => pattern.test(body));
  return match ? "\x1b[" + match[0] + "m" + body + "\x1b[39m" + line.slice(body.length) : line;
}
function poll() {
  if (document.hidden) { setTimeout(poll, 300); return; }
  const update = JSON.parse(JiuLi.output());
  const delay = update.more ? 16 : update.data ? 45 : 100;
  if (update.reset) {
    terminal.reset(); remainderLine = ""; continued = false; nativeStyle = false;
  }
  const packet = remainderLine + (update.data || "");
  remainderLine = "";
  if (!packet) { setTimeout(poll, delay); return; }
  const lines = packet.split("\n");
  const tail = lines.pop();
  let output = "";
  const plain = terminal.buffer.active.type !== "alternate";
  for (const line of lines) {
    output += (plain && !continued ? highlightLine(line) : line) + "\n";
    continued = false;
  }
  if (tail) {
    if (update.data && tail.length <= 4096 && !continued && plain && !/[\x00-\x1f\x7f-\x9f]/.test(tail)) {
      remainderLine = tail;
    } else {
      continued = true;
      output += tail;
    }
  }
  if (output) terminal.write(output, () => setTimeout(poll, delay));
  else setTimeout(poll, delay);
}
setTimeout(poll, 0);
