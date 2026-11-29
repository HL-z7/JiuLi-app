import { SearchQuery, getSearchQuery, setSearchQuery, findNext, findPrevious, selectMatches, replaceNext, replaceAll, closeSearchPanel } from "@codemirror/search";

/** CodeMirror's real search state with a Chinese touch layout, styled from the editor theme. */
export function chineseSearchPanel(view) {
  const dom = document.createElement("div");
  dom.className = "cm-search jl-search"; dom.setAttribute("aria-label", "查找与替换");
  const makeInput = (name, placeholder) => {
    const field = document.createElement("input");
    field.name = name; field.placeholder = placeholder; field.setAttribute("aria-label", placeholder);
    field.type = "text"; field.autocomplete = "off"; field.spellcheck = false; return field;
  };
  const search = makeInput("search", "查找内容");
  search.setAttribute("main-field", "true");
  const replace = makeInput("replace", "替换为");
  const status = document.createElement("span"); status.className = "jl-search-status";
  const button = (name, action, label = name) => {
    const b = document.createElement("button"); b.type = "button"; b.textContent = name; b.setAttribute("aria-label", label);
    b.onclick = () => action(view); return b;
  };
  const row = (...nodes) => {
    const r = document.createElement("div"); r.className = "jl-search-row"; r.append(...nodes); dom.append(r);
  };
  row(search, button("↑", findPrevious, "上一个匹配"), button("↓", findNext, "下一个匹配"), button("关闭", closeSearchPanel));
  row(replace, button("替换", replaceNext), button("全部替换", replaceAll));
  const choices = {};
  const options = document.createElement("div"); options.className = "jl-search-options";
  for (const [name, title] of [["caseSensitive", "区分大小写"], ["regexp", "正则"], ["wholeWord", "全词"]]) {
    const label = document.createElement("label"), input = document.createElement("input");
    input.type = "checkbox"; input.name = name; choices[name] = input;
    label.append(input, document.createTextNode(title)); options.append(label);
  }
  options.append(button("全选匹配", selectMatches), status); dom.append(options);
  function writeQuery() {
    view.dispatch({ effects: setSearchQuery.of(new SearchQuery({
      search: search.value, replace: replace.value, caseSensitive: choices.caseSensitive.checked,
      regexp: choices.regexp.checked, wholeWord: choices.wholeWord.checked,
    })) });
  }
  function readQuery() {
    const query = getSearchQuery(view.state);
    if (search.value !== query.search) search.value = query.search;
    if (replace.value !== query.replace) replace.value = query.replace;
    for (const name of Object.keys(choices)) choices[name].checked = query[name];
    status.textContent = query.search && !query.valid ? "正则无效" : "";
    search.setAttribute("aria-invalid", query.search && !query.valid ? "true" : "false");
  }
  dom.addEventListener("input", writeQuery);
  dom.addEventListener("keydown", event => {
    if (event.key === "Enter") { event.preventDefault(); (event.shiftKey ? findPrevious : findNext)(view); }
    if (event.key === "Escape") { event.preventDefault(); closeSearchPanel(view); }
  });
  readQuery();
  return { dom, top: true, update: () => readQuery() };
}

export function installSearchStyles(dark, accent = "#5261c9") {
  let style = document.getElementById("jiuli-search-theme");
  if (!style) { style = document.createElement("style"); style.id = "jiuli-search-theme"; document.head.append(style); }
  style.textContent = `
    .cm-panels{background:${dark ? "#1b2233" : "#f3f5fc"}!important;color:${dark ? "#e5e7eb" : "#20283f"}!important;border-color:${dark ? "#414b63" : "#ccd2e3"}!important}
    .jl-search{padding:8px;display:flex;flex-direction:column;gap:6px;font:13px system-ui,sans-serif}
    .jl-search-row{display:flex;gap:6px;align-items:center;min-width:0}
    .jl-search input[type=text]{min-width:0;flex:1;width:0;height:36px;border:1px solid ${dark ? "#58617a" : "#b9c1d8"};
      border-radius:10px;padding:6px 10px;background:${dark ? "#111827" : "#fff"};color:inherit;outline:none;font:inherit}
    .jl-search input[type=text]:focus{border-color:${accent};box-shadow:0 0 0 1px ${accent}}
    .jl-search button{height:34px;border:0;border-radius:10px;padding:4px 9px;background:${dark ? "#303c59" : "#dfe6fa"};color:inherit;font:inherit;white-space:nowrap}
    .jl-search-options{display:flex;gap:8px;align-items:center;flex-wrap:wrap}
    .jl-search label{display:flex;gap:3px;align-items:center;white-space:nowrap}
    .jl-search input[type=checkbox]{accent-color:${accent};width:16px;height:16px}
    .jl-search-status{color:${dark ? "#ffb4a8" : "#b42332"}}
  `;
}
