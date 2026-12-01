import { describe, expect, it } from "vitest";
import type { Result } from "@/server/bot-api/client";
import { followUp, RELOAD_AFTER_MS, withReauth } from "@/server/bot-api/follow-up";
import { ApiError } from "@/server/bot-api/schemas";
import { fixture } from "./helpers";

const err = (name: string, status: number): Result<string> => ({ ok: false, failure: { kind: "api", status, error: ApiError.parse(fixture(name)) } });
const saved: Result<string> = { ok: true, status: 200, data: "saved" };

describe("after a write (phase 4.1)", () => {
  it("reloads after a few seconds on still_saving, never resends", () => {
    expect(followUp(err("error-still-saving.json", 503))).toMatchObject({ kind: "reload", afterMs: RELOAD_AFTER_MS });
  });

  it("asks for a fresh login on reauth", () => {
    expect(followUp(err("error-reauth.json", 403)).kind).toBe("relogin");
  });

  it("shows the restarting banner when the bot is busy, paused or unreachable", () => {
    expect(followUp(err("error-writes-off.json", 503)).kind).toBe("restarting");
    expect(followUp(err("error-unavailable.json", 503)).kind).toBe("restarting");
    expect(followUp({ ok: false, failure: { kind: "unreachable", status: 0, reason: "x" } }).kind).toBe("restarting");
  });

  it("logs in again and retries once on reauth", async () => {
    const answers = [err("error-reauth.json", 403), saved];
    let logins = 0;
    const r = await withReauth(async () => answers.shift()!, async () => {
      logins++;
      return true;
    });
    expect(r).toMatchObject({ ok: true, data: "saved" });
    expect(logins).toBe(1);
  });

  it("retries at most once", async () => {
    let writes = 0;
    const r = await withReauth(async () => {
      writes++;
      return err("error-reauth.json", 403);
    }, async () => true);
    expect(writes).toBe(2);
    expect(followUp(r).kind).toBe("relogin");
  });

  it("doesn't retry when the login needs the visitor", async () => {
    let writes = 0;
    await withReauth(async () => {
      writes++;
      return err("error-reauth.json", 403);
    }, async () => false);
    expect(writes).toBe(1);
  });
});
