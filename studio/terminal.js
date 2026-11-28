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
  theme: initial.dark
    ? { background: "#111827", foreground: "#E5E7EB", cursor: "#93C5FD" }
    : { background: "#F8FAFC", foreground: "#1F2937", cursor: "#5261C9" },
});
const fit = new FitAddon();
terminal.loadAddon(fit);
terminal.open(document.getElementById("root"));
terminal.onData((data) => JiuLi.input(data));
terminal.onResize(({ cols, rows }) => JiuLi.resize(cols, rows));
const resize = () => { try { fit.fit(); } catch (_) {} };
new ResizeObserver(resize).observe(document.getElementById("root"));
resize();
window.JiuLiTerminal = {
  clear: () => terminal.clear(),
  focus: () => terminal.focus(),
  text: () => Array.from({length:terminal.buffer.active.length},(_,i)=>terminal.buffer.active.getLine(i)?.translateToString()||"").join("\n"),
};
setInterval(() => {
  if (document.hidden) return;
  const update = JSON.parse(JiuLi.output());
  if (update.reset) terminal.reset();
  if (update.data) terminal.write(update.data);
}, 80);
