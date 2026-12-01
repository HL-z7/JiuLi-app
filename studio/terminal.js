import { Terminal } from "@xterm/xterm";
import { FitAddon } from "@xterm/addon-fit";
import "@xterm/xterm/css/xterm.css";

const initial = JSON.parse(JiuLi.initial());
const terminal = new Terminal({
  cursorBlink: true,
  scrollback: 3000,
  fontSize: initial.fontSize || 14,
  fontFamily: "monospace",
  allowProposedApi: false,
});
function setAppearance(background, dark) {
  const foreground = dark ? "#FFFFFF" : "#101014";
  terminal.options.theme = {
    background, foreground, cursor: dark ? "#C3D7FF" : "#3446A5",
    red: dark ? "#FF8994" : "#8D1220", green: dark ? "#98D8AD" : "#145330",
    blue: dark ? "#8FB8FF" : "#1A4587", yellow: dark ? "#F1D08A" : "#664409",
    magenta: dark ? "#D2AAFF" : "#552976",
  };
  for (const node of [document.documentElement, document.body]) {
    node.style.backgroundColor = background;
    node.style.color = foreground;
  }
}
setAppearance(initial.background || (initial.dark ? "#000000" : "#F8FAFC"), initial.dark);
terminal.options.scrollback = 10000;
const root = document.getElementById("root");
const fit = new FitAddon();
terminal.loadAddon(fit);
terminal.open(document.getElementById("root"));
terminal.onData((data) => JiuLi.input(data));
terminal.onResize(({ cols, rows }) => JiuLi.resize(cols, rows));
const resize = () => { try { fit.fit(); } catch (_) {} };
new ResizeObserver(resize).observe(document.getElementById("root"));
resize();
const style = document.createElement("style");
style.textContent = `
  #root {touch-action:none;padding:6px}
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
  e.preventDefault();
}, { passive: false });
root.addEventListener("touchend", () => { touchY = null; });
root.addEventListener("touchcancel", () => { touchY = null; });
const text = () => Array.from({ length: terminal.buffer.active.length }, (_, i) =>
  terminal.buffer.active.getLine(i)?.translateToString(true) || "").join("\n");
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
  focus: () => terminal.focus(),
  text,
  setFontSize: size => {
    terminal.options.fontSize = Math.max(8, Math.min(28, size));
    copyView.style.fontSize = `${terminal.options.fontSize}px`; requestAnimationFrame(resize);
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
let writing = false;
setInterval(() => {
  if (document.hidden || writing) return;
  const update = JSON.parse(JiuLi.output());
  if (update.reset) terminal.reset();
  if (update.data) {
    const data = update.data
      .replace(/(^|\r?\n)(fatal:|error:)([^\r\n]*)/g, "$1\x1b[31m$2$3\x1b[0m")
      .replace(/(^|\r?\n)(warning:)([^\r\n]*)/g, "$1\x1b[33m$2$3\x1b[0m");
    writing = true;
    terminal.write(data, () => { writing = false; });
  }
}, 80);
