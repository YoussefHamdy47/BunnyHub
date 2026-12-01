import { describe, expect, it } from "vitest";
import { canonical, sha256Hex, signature, signedHeaders } from "@/server/bot-api/sign";
import { fixture } from "./helpers";

type Vector = {
  keyId: number; keyBase64: string; time: number; nonce: string; method: string; target: string; body: string; session: string;
  bodySha256: string; sessionSha256: string; canonical: string; signature: string; emptyBodySha256: string;
};
const v = fixture("signing-vector.json") as Vector;

describe("section 5.2 signing, against contract/signing-vector.json", () => {
  it("hashes the body and the session as the bot does", () => {
    expect(sha256Hex(v.body)).toBe(v.bodySha256);
    expect(sha256Hex(v.session)).toBe(v.sessionSha256);
    expect(sha256Hex("")).toBe(v.emptyBodySha256);
  });

  it("builds the same canonical string and signature", () => {
    const text = canonical(v.time, v.nonce, v.method, v.target, v.body, v.session);
    expect(text).toBe(v.canonical);
    expect(signature(Buffer.from(v.keyBase64, "base64"), text)).toBe(v.signature);
  });

  it("puts them in the X-Bunny-* headers", () => {
    const h = signedHeaders({ keyId: String(v.keyId), key: Buffer.from(v.keyBase64, "base64"), method: v.method, target: v.target, body: v.body, session: v.session, time: v.time, nonce: v.nonce });
    expect(h).toEqual({
      "X-Bunny-Key": "1",
      "X-Bunny-Time": String(v.time),
      "X-Bunny-Nonce": v.nonce,
      "X-Bunny-Session": v.session,
      "X-Bunny-Signature": v.signature,
    });
  });

  it("leaves the session line empty and sends no session header without one", () => {
    expect(canonical(1, "n", "GET", "/x", "", null).split("\n")).toEqual(["1", "n", "GET", "/x", v.emptyBodySha256, ""]);
    const h = signedHeaders({ keyId: "1", key: Buffer.alloc(32), method: "GET", target: "/x", body: "" });
    expect(h["X-Bunny-Session"]).toBeUndefined();
  });

  it("uses a fresh 22-character nonce and the current time on every call", () => {
    const a = signedHeaders({ keyId: "1", key: Buffer.alloc(32), method: "GET", target: "/x", body: "" });
    const b = signedHeaders({ keyId: "1", key: Buffer.alloc(32), method: "GET", target: "/x", body: "" });
    expect(a["X-Bunny-Nonce"]).toMatch(/^[A-Za-z0-9_-]{22}$/);
    expect(a["X-Bunny-Nonce"]).not.toBe(b["X-Bunny-Nonce"]);
    expect(Math.abs(Number(a["X-Bunny-Time"]) - Date.now() / 1000)).toBeLessThan(5);
  });
});
