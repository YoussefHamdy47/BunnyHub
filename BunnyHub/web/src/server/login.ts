import "server-only";
import { createCipheriv, createDecipheriv, createHash, createHmac, randomBytes, timingSafeEqual } from "node:crypto";
import { safeNext } from "@/lib/session-cookie";

/**
 * The website's half of the Discord login (section 7.1). The pending login (state, PKCE verifier, where to go next)
 * lives only in an encrypted cookie bound to this browser; nothing is kept on the server.
 */
export type Pending = { state: string; verifier: string; next: string; at: number; quiet: boolean };
export const LOGIN_MAX_AGE_S = 600;
export const SESSION_MAX_AGE_S = 604_800;

const token32 = () => randomBytes(32).toString("base64url");

/** One 32-byte key per purpose, so the login cookie and the CSRF tokens never share a key. */
function derive(key: Buffer, purpose: string): Buffer {
  return createHmac("sha256", key).update(`bunnynexus:${purpose}`).digest();
}

/** `quiet`: asked Discord not to show its page; when Discord wants a click after all, a normal login follows once. */
export function newPending(next: string | null | undefined, now = Date.now(), quiet = false): Pending {
  return { state: token32(), verifier: token32(), next: safeNext(next), at: Math.floor(now / 1000), quiet };
}

/** AES-256-GCM: v1.<iv>.<tag>.<ciphertext>. */
export function seal(key: Buffer, pending: Pending): string {
  const iv = randomBytes(12);
  const cipher = createCipheriv("aes-256-gcm", derive(key, "login-cookie"), iv);
  const body = Buffer.concat([cipher.update(JSON.stringify(pending), "utf8"), cipher.final()]);
  return ["v1", iv.toString("base64url"), cipher.getAuthTag().toString("base64url"), body.toString("base64url")].join(".");
}

/** The pending login, or null when the cookie is missing, altered, from another key, or older than 10 minutes. */
export function unseal(key: Buffer, sealed: string | undefined, now = Date.now()): Pending | null {
  if (!sealed || sealed.length > 2_000) return null;
  const parts = sealed.split(".");
  if (parts.length !== 4 || parts[0] !== "v1") return null;
  try {
    const iv = Buffer.from(parts[1]!, "base64url");
    const tag = Buffer.from(parts[2]!, "base64url");
    if (iv.length !== 12 || tag.length !== 16) return null;
    const decipher = createDecipheriv("aes-256-gcm", derive(key, "login-cookie"), iv);
    decipher.setAuthTag(tag);
    const p = JSON.parse(Buffer.concat([decipher.update(Buffer.from(parts[3]!, "base64url")), decipher.final()]).toString("utf8")) as Partial<Pending>;
    if (typeof p.state !== "string" || typeof p.verifier !== "string" || typeof p.next !== "string" || typeof p.at !== "number") return null;
    const age = Math.floor(now / 1000) - p.at;
    return age < -30 || age > LOGIN_MAX_AGE_S ? null : { state: p.state, verifier: p.verifier, next: safeNext(p.next), at: p.at, quiet: p.quiet === true };
  } catch {
    return null;
  }
}

export function sameText(a: string, b: string): boolean {
  const x = createHash("sha256").update(a).digest();
  const y = createHash("sha256").update(b).digest();
  return timingSafeEqual(x, y);
}

/** Discord's authorize page for this login. */
export function authorizeUrl(clientId: string, redirectUri: string, pending: Pending): string {
  const url = new URL("https://discord.com/oauth2/authorize");
  url.searchParams.set("response_type", "code");
  url.searchParams.set("client_id", clientId);
  url.searchParams.set("scope", "identify guilds");
  url.searchParams.set("redirect_uri", redirectUri);
  url.searchParams.set("state", pending.state);
  url.searchParams.set("code_challenge", createHash("sha256").update(pending.verifier).digest("base64url"));
  url.searchParams.set("code_challenge_method", "S256");
  if (pending.quiet) url.searchParams.set("prompt", "none");
  return url.toString();
}

export function redirectUri(dashboardOrigin: string): string {
  return `${dashboardOrigin}/auth/callback`;
}

// ---- CSRF (section 9.3) ----

export function csrfToken(key: Buffer, session: string): string {
  return createHmac("sha256", derive(key, "csrf")).update(`csrf:${createHash("sha256").update(session).digest("hex")}`).digest("base64url");
}

/** Origin must be the dashboard's; without one, Sec-Fetch-Site must be same-origin; with neither, refused. */
export function sameOrigin(headers: Headers, dashboardOrigin: string): boolean {
  const origin = headers.get("origin");
  if (origin !== null) return origin === dashboardOrigin;
  return headers.get("sec-fetch-site") === "same-origin";
}

export function csrfOk(key: Buffer, session: string, given: unknown, headers: Headers, dashboardOrigin: string): boolean {
  return sameOrigin(headers, dashboardOrigin) && typeof given === "string" && sameText(given, csrfToken(key, session));
}
