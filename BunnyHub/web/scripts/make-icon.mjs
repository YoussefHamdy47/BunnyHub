// Makes the header icon from ../BunnyNexusIcon.gif: an animated WebP that plays on hover and a still first frame
// for rest and for visitors who prefer reduced motion. Run by hand when the icon changes; the output is committed.
//   node scripts/make-icon.mjs
import path from "node:path";
import { statSync } from "node:fs";
import { fileURLToPath } from "node:url";
import sharp from "sharp";

const web = path.dirname(path.dirname(fileURLToPath(import.meta.url)));
const gif = path.join(web, "..", "BunnyNexusIcon.gif");
const out = path.join(web, "public", "brand");
const meta = await sharp(gif, { animated: true }).metadata();
console.log(`gif ${meta.width}x${meta.pageHeight ?? meta.height}, ${meta.pages} frames, delay ${meta.delay?.[0]} ms, loop ${meta.loop}`);
// Shown at up to 40 px: 120 px is sharp on 3x screens.
await sharp(gif, { animated: true }).resize(120, 120, { fit: "cover" }).webp({ quality: 80, effort: 6, minSize: true, loop: 0 }).toFile(path.join(out, "icon-animated.webp"));
await sharp(gif, { pages: 1 }).resize(120, 120, { fit: "cover" }).webp({ quality: 92 }).toFile(path.join(out, "icon-still.webp"));
for (const f of ["icon-animated.webp", "icon-still.webp"]) console.log(f, Math.round(statSync(path.join(out, f)).size / 1024), "KB");
