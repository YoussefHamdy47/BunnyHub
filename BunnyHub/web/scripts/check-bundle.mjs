// Fails the build if a secret could reach the browser (sections 8.1, 9.2). Run after `next build`:
// 1. No NEXT_PUBLIC_ variable is set (in the environment or any .env file): those are inlined into browser code.
// 2. No browser file (.next/static) holds the Bot API key or the cookie key (as base64, base64url or hex), the
//    names of the server-only env vars, or the signing code's header names.
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const web = path.dirname(path.dirname(fileURLToPath(import.meta.url)));
const problems = [];

function envFile(name) {
  const file = path.join(web, name);
  if (!existsSync(file)) return {};
  const out = {};
  for (const line of readFileSync(file, "utf8").split(/\r?\n/)) {
    const m = /^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)\s*$/.exec(line);
    if (m) out[m[1]] = m[2].replace(/^["']|["']$/g, "");
  }
  return out;
}

const files = [".env", ".env.local", ".env.production", ".env.production.local"];
const env = Object.assign({}, ...files.map(envFile), process.env);

for (const name of Object.keys(env)) if (name.startsWith("NEXT_PUBLIC_")) problems.push(`${name} is set: NEXT_PUBLIC_ variables are inlined into browser code`);

const needles = [];
for (const name of ["BOT_API_KEY", "WEB_COOKIE_KEY"]) {
  const value = env[name];
  if (!value) continue;
  const bytes = Buffer.from(value, "base64");
  for (const form of new Set([value, bytes.toString("base64"), bytes.toString("base64url"), bytes.toString("hex")])) {
    if (form.length >= 16) needles.push({ text: form, label: `the value of ${name}` });
  }
}
for (const name of ["BOT_API_KEY", "BOT_API_KEY_ID", "BOT_API_URL", "WEB_COOKIE_KEY", "X-Bunny-Signature", "X-Bunny-Session"]) {
  needles.push({ text: name, label: `"${name}"` });
}

const staticDir = path.join(web, ".next", "static");
if (!existsSync(staticDir)) {
  problems.push(".next/static is missing: run next build first");
} else {
  const stack = [staticDir];
  let scanned = 0;
  while (stack.length) {
    const dir = stack.pop();
    for (const entry of readdirSync(dir)) {
      const file = path.join(dir, entry);
      if (statSync(file).isDirectory()) {
        stack.push(file);
        continue;
      }
      const text = readFileSync(file, "latin1");
      scanned++;
      for (const n of needles) if (text.includes(n.text)) problems.push(`${path.relative(web, file)} contains ${n.label}`);
    }
  }
  console.log(`check-bundle: scanned ${scanned} browser files for ${needles.length} secret markers`);
}

if (problems.length) {
  console.error("check-bundle: FAILED, a secret could reach the browser:");
  for (const p of problems) console.error(`  - ${p}`);
  process.exit(1);
}
console.log("check-bundle: ok, no secret in browser code");
