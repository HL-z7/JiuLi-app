import { bracketMatching, defaultHighlightStyle, foldGutter, foldKeymap, indentOnInput, indentUnit, syntaxHighlighting } from "@codemirror/language";
import { EditorState, Compartment } from "@codemirror/state";
import { EditorView, GutterMarker, crosshairCursor, drawSelection, dropCursor, gutter, highlightActiveLine,
  highlightActiveLineGutter, highlightSpecialChars, keymap, rectangularSelection } from "@codemirror/view";
import { defaultKeymap, history, historyKeymap, undo, redo, selectAll, indentWithTab } from "@codemirror/commands";
import { highlightSelectionMatches, openSearchPanel, search, searchKeymap } from "@codemirror/search";
import { autocompletion, closeBrackets, closeBracketsKeymap, completionKeymap } from "@codemirror/autocomplete";
import { lintKeymap } from "@codemirror/lint";
import { javascript } from "@codemirror/lang-javascript";
import { json } from "@codemirror/lang-json";
import { yaml } from "@codemirror/lang-yaml";
import { html } from "@codemirror/lang-html";
import { css } from "@codemirror/lang-css";
import { markdown } from "@codemirror/lang-markdown";
import { sql } from "@codemirror/lang-sql";
import { python } from "@codemirror/lang-python";
import { oneDark } from "@codemirror/theme-one-dark";
import * as prettier from "prettier/standalone";
import * as babelPlugin from "prettier/plugins/babel";
import * as estreePlugin from "prettier/plugins/estree";
import * as typescriptPlugin from "prettier/plugins/typescript";
import * as yamlPlugin from "prettier/plugins/yaml";
import * as postcssPlugin from "prettier/plugins/postcss";
import * as htmlPlugin from "prettier/plugins/html";
import * as markdownPlugin from "prettier/plugins/markdown";
import { format as sqlFormat } from "sql-formatter";
import { chineseSearchPanel, installSearchStyles } from "./editor-search.js";
import { installEditorPinch } from "./editor-zoom.js";

const initial = JSON.parse(JiuLi.initial());
const extension = initial.name.split(".").pop().toLowerCase();
const theme = new Compartment();
const linePalette = new Compartment();
let fontSize = initial.fontSize || 14;
const root = document.getElementById("root");
root.style.setProperty("--jiuli-editor-font", `${fontSize}px`);
installSearchStyles(initial.dark, initial.accent);
const language =
  ["js", "mjs", "cjs", "jsx"].includes(extension) ? javascript({ jsx: true }) :
  ["ts", "tsx"].includes(extension) ? javascript({ typescript: true, jsx: true }) :
  ["json", "jsonc"].includes(extension) ? json() :
  ["yaml", "yml"].includes(extension) ? yaml() :
  ["htm", "html", "vue"].includes(extension) ? html() :
  ["css", "scss", "less"].includes(extension) ? css() :
  ["md", "markdown"].includes(extension) ? markdown() :
  extension === "sql" ? sql() :
  extension === "py" ? python() : [];

class LineNumber extends GutterMarker {
  constructor(number) { super(); this.number = number; }
  eq(other) { return this.number === other.number; }
  toDOM() {
    const label = document.createElement("span");
    label.className = `jiuli-line-${(this.number - 1) % 6}`;
    label.textContent = this.number;
    return label;
  }
}
const gutterSpacer = (view) => new LineNumber(Number("9".repeat(String(view.state.doc.lines).length)));
const numberGutter = gutter({
  class: "cm-lineNumbers",
  lineMarker: (view, line) => new LineNumber(view.state.doc.lineAt(line.from).number),
  initialSpacer: gutterSpacer,
  updateSpacer: (_, update) => gutterSpacer(update.view),
});
const lineColors = (palette) => EditorView.theme(Object.fromEntries(
  Array.from({ length: 6 }, (_, index) => {
    const color = palette.length ? palette[index % palette.length] : "";
    return [`.cm-lineNumbers .jiuli-line-${index}`, { color: /^#[\da-f]{6}$/i.test(color) ? color : "inherit" }];
  })
));
const editorSetup = [
  numberGutter, highlightActiveLineGutter(), highlightSpecialChars(), history(), foldGutter(), drawSelection(),
  dropCursor(), EditorState.allowMultipleSelections.of(true), indentOnInput(),
  syntaxHighlighting(defaultHighlightStyle, { fallback: true }), bracketMatching(), closeBrackets(), autocompletion(),
  rectangularSelection(), crosshairCursor(), highlightActiveLine(), highlightSelectionMatches(),
  keymap.of([...closeBracketsKeymap, ...defaultKeymap, ...searchKeymap, ...historyKeymap,
    ...foldKeymap, ...completionKeymap, ...lintKeymap, indentWithTab]),
];
let notifyTimer;
const view = new EditorView({
  state: EditorState.create({
    doc: initial.text,
    extensions: [
      editorSetup, language, linePalette.of(lineColors(initial.lineColors || [])),
      search({ top: true, createPanel: chineseSearchPanel }),
      EditorState.phrases.of({ "Find": "查找", "Replace": "替换", "next": "下一个", "previous": "上一个",
        "all": "全选匹配", "match case": "区分大小写", "regexp": "正则", "by word": "全词",
        "replace": "替换", "replace all": "全部替换", "Go to line": "跳转到行" }),
      theme.of(initial.dark ? oneDark : []),
      initial.wrap === false ? [] : EditorView.lineWrapping,
      EditorState.tabSize.of(initial.tabSize || 2),
      indentUnit.of(" ".repeat(initial.tabSize || 2)),
      EditorView.theme({
        "&": { height: "100%", fontSize: "var(--jiuli-editor-font)" },
        ".cm-scroller": { overflow: "auto", fontFamily: "monospace" },
        ".cm-content": { paddingBottom: "40px" },
        ".cm-search": { padding: "10px", fontSize: `${initial.fontSize || 14}px` },
      }),
      EditorView.updateListener.of((update) => {
        if (!update.docChanged) return;
        clearTimeout(notifyTimer);
        notifyTimer = setTimeout(() => JiuLi.changed(view.state.doc.toString(), view.state.doc.lines, view.state.doc.length), 60);
      }),
    ],
  }),
  parent: root,
});
function anchorAt(x, y) {
  const bounds = view.scrollDOM.getBoundingClientRect();
  const offset = Math.max(0, Math.min(bounds.height - 2, (y ?? bounds.top + 2) - bounds.top));
  const block = view.lineBlockAtHeight(bounds.top + offset - view.documentTop);
  const pos = x == null ? block.from : view.posAtCoords({ x, y: bounds.top + offset }) ?? block.from;
  return { pos, offset };
}
function setFontSize(size, anchor = anchorAt()) {
  const next = Math.max(8, Math.min(32, size));
  if (next === fontSize) return;
  fontSize = next;
  root.style.setProperty("--jiuli-editor-font", `${fontSize}px`);
  view.dispatch({ effects: EditorView.scrollIntoView(anchor.pos, { y: "start", yMargin: anchor.offset, x: "nearest" }) });
  if (typeof JiuLi.zoom === "function") JiuLi.zoom(fontSize);
}
installEditorPinch(view, () => fontSize, anchorAt, setFontSize);
window.JiuLiEditor = {
  setFontSize,
  fontSize: () => fontSize,
  getText: () => view.state.doc.toString(),
  replaceText: (text) => view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: text } }),
  markSaved: () => JiuLi.saved(),
  setLineColors: (palette) => view.dispatch({ effects: linePalette.reconfigure(lineColors(palette)) }),
  setTheme: (dark) => {
    view.dispatch({ effects: theme.reconfigure(dark ? oneDark : []) });
    installSearchStyles(dark, initial.accent);
    for (const element of [document.documentElement, document.body, document.getElementById("root")])
      element.style.background = dark ? "#282c34" : "#ffffff";
  },
  paste: (text) => view.dispatch(view.state.replaceSelection(text)),
  command: async (action) => {
    try {
      if (action === "undo") undo(view);
      else if (action === "redo") redo(view);
      else if (action === "search") openSearchPanel(view);
      else if (action === "selectAll") { selectAll(view); view.focus(); }
      else if (action === "copy") {
        const range = view.state.selection.main;
        JiuLi.copy(view.state.sliceDoc(range.from, range.to));
      } else if (action === "save") JiuLi.save(view.state.doc.toString());
      else if (action === "format") {
        const value = view.state.doc.toString();
        let formatted;
        if (extension === "sql") formatted = sqlFormat(value);
        else {
          const parser =
            ["js", "cjs", "mjs", "jsx"].includes(extension) ? "babel" :
            ["ts", "tsx"].includes(extension) ? "typescript" :
            ["json", "jsonc"].includes(extension) ? "json" :
            ["yaml", "yml"].includes(extension) ? "yaml" :
            ["css", "scss", "less"].includes(extension) ? extension :
            ["html", "htm", "vue"].includes(extension) ? (extension === "vue" ? "vue" : "html") :
            ["md", "markdown"].includes(extension) ? "markdown" : "";
          if (!parser) throw new Error("该文件类型支持编辑与高亮，格式化请使用外部编辑器。");
          formatted = await prettier.format(value, {
            parser, tabWidth: initial.tabSize || 2,
            plugins: [babelPlugin, estreePlugin, typescriptPlugin, yamlPlugin, postcssPlugin, htmlPlugin, markdownPlugin],
          });
        }
        view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: formatted } });
        JiuLi.message("格式化完成，可撤回");
      }
    } catch (error) { JiuLi.message(error.message || String(error)); }
  },
};
requestAnimationFrame(() => {
  view.requestMeasure();
  JiuLi.ready(view.state.doc.lines, view.state.doc.length);
});
