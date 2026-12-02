// Copies the few third-party pictures the site ships: Twemoji flags and symbols (the ones Discord draws; CC-BY 4.0,
// credited on /about) and the Discord and Top.gg marks (Simple Icons, CC0). Run by hand with unpacked packages:
//   node scripts/make-art.mjs <dir of @twemoji/svg> <dir of simple-icons>
import { copyFileSync, mkdirSync, readFileSync, writeFileSync, existsSync, readdirSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const web = path.dirname(path.dirname(fileURLToPath(import.meta.url)));
const [twemoji, icons] = process.argv.slice(2);
const flags = path.join(web, "public", "flags");
mkdirSync(flags, { recursive: true });
let n = 0;
for (const file of readdirSync(twemoji)) {
  const m = /^1f1([0-9a-f]{2})-1f1([0-9a-f]{2})\.svg$/.exec(file);
  if (!m) continue;
  const letter = (hex) => String.fromCharCode(parseInt(hex, 16) - 0xe6 + 65);
  copyFileSync(path.join(twemoji, file), path.join(flags, `${(letter(m[1]) + letter(m[2])).toLowerCase()}.svg`));
  n++;
}
for (const [code, name] of [["1f6ab", "no-entry"], ["2705", "check"], ["1f4f1", "phone"]]) copyFileSync(path.join(twemoji, `${code}.svg`), path.join(flags, `_${name}.svg`));
const read = (slug) => {
  const svg = readFileSync(path.join(icons, "icons", `${slug}.svg`), "utf8");
  return /<path d="([^"]+)"/.exec(svg)[1];
};
writeFileSync(
  path.join(web, "src", "components", "site", "brand-paths.ts"),
  `/** Marks from Simple Icons (CC0), 24x24. Written by scripts/make-art.mjs. */\nexport const DISCORD_PATH =\n  "${read("discord")}";\nexport const TOPGG_PATH =\n  "${existsSync(path.join(icons, "icons", "topdotgg.svg")) ? read("topdotgg") : ""}";\n`,
);
console.log(`${n} flags`);
