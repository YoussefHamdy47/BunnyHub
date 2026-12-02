// Prints public Bot API answers (read-only), signed with web/.env.local's key. Local checks only:
//   node scripts/peek.mjs /public/free
import { createHash, createHmac, randomBytes } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const web = path.dirname(path.dirname(fileURLToPath(import.meta.url)));
const env = Object.fromEntries(readFileSync(path.join(web, ".env.local"), "utf8").split(/\r?\n/).filter((l) => /^[A-Z_]+=/.test(l)).map((l) => [l.slice(0, l.indexOf("=")), l.slice(l.indexOf("=") + 1)]));
const sha = (s) => createHash("sha256").update(s).digest("hex");
for (const p of process.argv.slice(2).filter((a) => a.startsWith("/public/") || a === "/health")) {
  const target = `/internal/v1${p}`;
  const time = String(Math.floor(Date.now() / 1000));
  const nonce = randomBytes(16).toString("base64url");
  const sig = createHmac("sha256", Buffer.from(env.BOT_API_KEY, "base64")).update([time, nonce, "GET", target, sha(""), ""].join("\n")).digest("base64url");
  const r = await fetch(env.BOT_API_URL + target, { headers: { "X-Bunny-Key": env.BOT_API_KEY_ID, "X-Bunny-Time": time, "X-Bunny-Nonce": nonce, "X-Bunny-Signature": sig } });
  const text = await r.text();
  const out = process.env.PEEK_DIR ? path.join(process.env.PEEK_DIR, `${p.slice(1).replace(/[^a-z0-9]+/gi, "-")}.json`) : null;
  if (out) writeFileSync(out, text);
  console.log(p, r.status, out ? `${text.length} bytes` : text);
}
