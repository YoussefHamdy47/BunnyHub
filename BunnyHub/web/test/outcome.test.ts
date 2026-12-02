import { describe, expect, it } from "vitest";
import type { z } from "zod";
import type { Result } from "@/server/bot-api/client";
import { outcomeOf } from "@/server/bot-api/follow-up";
import { ApiError, WriteResult } from "@/server/bot-api/schemas";
import { fixture } from "./helpers";

type R = Result<z.infer<typeof WriteResult>>;
const err = (name: string, status: number): R => ({ ok: false, failure: { kind: "api", status, error: ApiError.parse(fixture(name)) } });

describe("after a write (phase 4c-1)", () => {
  it("is saved only with the bot's answer", () => {
    const data = WriteResult.parse(fixture("write-result.json"));
    expect(outcomeOf({ ok: true, status: 200, data })).toEqual({ kind: "saved", message: data.message, guild: data.guild });
  });

  it("maps each refusal", () => {
    expect(outcomeOf(err("error-conflict.json", 409)).kind).toBe("conflict");
    expect(outcomeOf(err("error-refused.json", 422)).kind).toBe("refused");
    expect(outcomeOf(err("error-still-saving.json", 503))).toEqual({ kind: "still_saving" });
    expect(outcomeOf(err("error-discord-partial.json", 503))).toMatchObject({ kind: "partial" });
    expect(outcomeOf(err("error-writes-off.json", 503)).kind).toBe("paused");
    expect(outcomeOf(err("error-rate-limited.json", 429)).kind).toBe("limited");
    expect(outcomeOf(err("error-reauth.json", 403))).toEqual({ kind: "reauth" });
    expect(outcomeOf(err("error-no-session.json", 401))).toEqual({ kind: "login" });
    expect(outcomeOf(err("error-forbidden.json", 403)).kind).toBe("forbidden");
    expect(outcomeOf(err("error-unavailable.json", 503)).kind).toBe("later");
    expect(outcomeOf(err("error-bad-request.json", 400)).kind).toBe("blocked");
  });

  it("doesn't repeat the bot's guess that a conflict came from Discord", () => {
    expect(outcomeOf(err("error-conflict.json", 409))).not.toHaveProperty("message");
  });

  it("says restarting only when nothing was sent; otherwise the real state must be read", () => {
    expect(outcomeOf({ ok: false, failure: { kind: "unreachable", status: 0, reason: "x", sent: false } }).kind).toBe("restarting");
    expect(outcomeOf({ ok: false, failure: { kind: "unauthorized", status: 401 } }).kind).toBe("restarting");
    expect(outcomeOf({ ok: false, failure: { kind: "unreachable", status: 0, reason: "x", sent: true } }).kind).toBe("unknown");
    expect(outcomeOf({ ok: false, failure: { kind: "bad_response", status: 502, reason: "x" } }).kind).toBe("unknown");
  });
});
