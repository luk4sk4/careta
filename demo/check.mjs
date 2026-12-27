// node demo/check.mjs: every button of the walkthrough leads somewhere, every screen can be reached, and nothing the page names is missing.
import { existsSync, readFileSync } from "node:fs";
import { SCREENS, TIME } from "./screens.js";
import { WORDS } from "./words.js";

const here = (p) => new URL(p, import.meta.url), bad = [], app = readFileSync(here("app.js"), "utf8");
const starts = JSON.parse(app.match(/const STARTS = (\[.*?\]);/)[1]), same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const shape = (o) => (Array.isArray(o) ? o.map(shape) : o && typeof o === "object" ? Object.fromEntries(Object.entries(o).sort().map(([k, v]) => [k, shape(v)])) : typeof o);
if (!same(shape(WORDS.es), shape(WORDS.en))) bad.push("the two languages don't have the same texts");
if (!same(Object.keys(SCREENS.es), Object.keys(SCREENS.en))) bad.push("the two languages don't have the same screens");
for (const [lang, screens] of Object.entries(SCREENS)) {
  if (!TIME[lang]) bad.push(`${lang}: no time for the bubble`);
  if (starts.length !== WORDS[lang].chapters.length) bad.push(`${lang}: ${starts.length} starts for ${WORDS[lang].chapters.length} chapters`);
  const seen = new Set(starts), queue = [...starts];
  for (let s; (s = queue.shift()); ) for (const [label, x, y, w, h, to] of screens[s] ?? []) {
    if (!screens[to]) bad.push(`${lang} ${s}: "${label}" leads to ${to}, which doesn't exist`);
    if (!label || x < 0 || y < 0 || x + w > 100.5 || y + h > 100.5) bad.push(`${lang} ${s}: "${label}" is off the screen`);
    if (!seen.has(to)) { seen.add(to); queue.push(to); }
  }
  for (const s of Object.keys(screens)) {
    if (!seen.has(s)) bad.push(`${lang} ${s}: nothing leads here`);
    if (!WORDS[lang].says[s]) bad.push(`${lang} ${s}: no text`);
    if (!existsSync(here(`${lang}/${s}.webp`))) bad.push(`${lang} ${s}: no picture`);
  }
  for (const k of ["vertical", "wide"]) for (const f of [`video/careta-${lang}-${k}.mp4`, `video/poster-${lang}-${k}.jpg`]) if (!existsSync(here(f))) bad.push(`no ${f}`);
}
for (const [, f] of readFileSync(here("index.html"), "utf8").matchAll(/(?:src|href)="(?!https?:|#)([^"]+)"/g)) if (!existsSync(here(f))) bad.push(`index.html: no ${f}`);
console.log(bad.length ? bad.join("\n") : `${Object.keys(SCREENS.es).length} screens in 2 languages, all of them reachable`);
process.exit(bad.length ? 1 : 0);
