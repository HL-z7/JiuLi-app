import { Terminal } from "@xterm/xterm";
import { FitAddon } from "@xterm/addon-fit";
import "@xterm/xterm/css/xterm.css";

const initial = JSON.parse(JiuLi.initial());
const terminal = new Terminal({
  cursorBlink: true,
  scrollback: 3000,
  fontSize: 14,
  fontFamily: "monospace",
  allowProposedApi: false,
  theme: initial.dark
    ? { background: "#131C18", foreground: "#DBE9DD", cursor: "#A2D6B7" }
    : { background: "#F6F8F4", foreground: "#243629", cursor: "#286B52" },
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
};
setInterval(() => {
  if (document.hidden) return;
  const update = JSON.parse(JiuLi.output());
  if (update.reset) terminal.reset();
  if (update.data) terminal.write(update.data);
}, 80);
