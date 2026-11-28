import { build } from "esbuild";
import { readFile, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";

const result = await build({
  entryPoints: { editor: "editor.js", terminal: "terminal.js" },
  bundle: true,
  minify: true,
  format: "iife",
  target: "chrome80",
  outdir: "../app/src/main/assets/studio",
  legalComments: "linked",
  metafile: true,
});
const roots = new Set(Object.keys(result.metafile.inputs).filter((p) => p.startsWith("node_modules/")).map((p) => {
  const pieces = p.split("/");
  return pieces[1].startsWith("@") ? pieces.slice(0, 3).join("/") : pieces.slice(0, 2).join("/");
}));
const notices = [];
for (const root of [...roots].sort()) {
  const pkg = JSON.parse(await readFile(join(root, "package.json"), "utf8"));
  let license = "";
  for (const filename of ["LICENSE", "LICENSE.md", "LICENSE.txt", "license", "license.md"]) {
    try { license = await readFile(join(root, filename), "utf8"); break; } catch {}
  }
  if (!license) throw new Error(`Missing bundled package license: ${pkg.name}`);
  notices.push(`${pkg.name} ${pkg.version} (${pkg.license})\n${license.trim()}\n`);
}
await writeFile("../app/src/main/assets/studio/THIRD_PARTY_LICENSES.txt", notices.join("\n====================\n\n"));
