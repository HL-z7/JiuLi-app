import { basicSetup } from "codemirror";
import { indentUnit } from "@codemirror/language";
import { EditorState, Compartment } from "@codemirror/state";
import { EditorView, keymap } from "@codemirror/view";
import { undo, redo, selectAll, indentWithTab } from "@codemirror/commands";
import { openSearchPanel, search } from "@codemirror/search";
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

const initial = JSON.parse(JiuLi.initial());
const extension = initial.name.split(".").pop().toLowerCase();
const theme = new Compartment();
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

let notifyTimer;
const view = new EditorView({
  state: EditorState.create({
    doc: initial.text,
    extensions: [
      basicSetup, language, keymap.of([indentWithTab]),
      search({ top: true }),
      theme.of(initial.dark ? oneDark : []),
      initial.wrap === false ? [] : EditorView.lineWrapping,
      EditorState.tabSize.of(initial.tabSize || 2),
      indentUnit.of(" ".repeat(initial.tabSize || 2)),
      EditorView.theme({
        "&": { height: "100%", fontSize: `${initial.fontSize || 14}px` },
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
  parent: document.getElementById("root"),
});
window.JiuLiEditor = {
  getText: () => view.state.doc.toString(),
  replaceText: (text) => view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: text } }),
  markSaved: () => JiuLi.saved(),
  setTheme: (dark) => {
    view.dispatch({ effects: theme.reconfigure(dark ? oneDark : []) });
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
JiuLi.ready(view.state.doc.lines, view.state.doc.length);

window.addEventListener("resize",()=>view.requestMeasure());
requestAnimationFrame(()=>view.requestMeasure());
