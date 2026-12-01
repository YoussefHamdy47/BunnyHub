import "server-only";
import { createHash, createHmac, randomBytes } from "node:crypto";

/**
 * Section 5.2 request signing. canonical = time, nonce, method, the path with its query exactly as sent, the hex
 * SHA-256 of the body (of "" for none) and the hex SHA-256 of the session token ("" when none), joined by "\n";
 * the signature is base64url(HMAC-SHA256(key, canonical)). contract/signing-vector.json pins it.
 */
export type SignInput = {
  keyId: string;
  key: Buffer;
  method: string;
  /** Path and query exactly as sent, e.g. /internal/v1/public/free?store=epic */
  target: string;
  body: string;
  session?: string | null;
  /** Unix seconds; now when left out. */
  time?: number;
  /** 16 random bytes, base64url; fresh when left out. */
  nonce?: string;
};

export function sha256Hex(text: string): string {
  return createHash("sha256").update(text, "utf8").digest("hex");
}

export function freshNonce(): string {
  return randomBytes(16).toString("base64url");
}

export function canonical(time: number, nonce: string, method: string, target: string, body: string, session: string | null | undefined): string {
  return [String(time), nonce, method, target, sha256Hex(body), session ? sha256Hex(session) : ""].join("\n");
}

export function signature(key: Buffer, canonicalText: string): string {
  return createHmac("sha256", key).update(canonicalText, "utf8").digest("base64url");
}

/** The X-Bunny-* headers for one request. Call it again for a retry: a retry never reuses a time or nonce. */
export function signedHeaders(input: SignInput): Record<string, string> {
  const time = input.time ?? Math.floor(Date.now() / 1000);
  const nonce = input.nonce ?? freshNonce();
  const text = canonical(time, nonce, input.method, input.target, input.body, input.session);
  const headers: Record<string, string> = {
    "X-Bunny-Key": input.keyId,
    "X-Bunny-Time": String(time),
    "X-Bunny-Nonce": nonce,
    "X-Bunny-Signature": signature(input.key, text),
  };
  if (input.session) headers["X-Bunny-Session"] = input.session;
  return headers;
}
