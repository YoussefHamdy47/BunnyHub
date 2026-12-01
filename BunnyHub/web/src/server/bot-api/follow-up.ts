import "server-only";
import type { Failure, Result } from "./client";

/**
 * What the dashboard does after a write (section 17, phase 4.1), decided here so every save follows the same rule:
 * - 503 still_saving: the change is still finishing in the bot. Reload the page after a few seconds to show what
 *   was saved; never send the change again.
 * - 403 reauth: Set Up Everything and deleting your data need a Discord login from the last 10 minutes. Run login
 *   again (prompt=none when Discord allows it) and retry once.
 * - 503 busy, writes_off, unavailable, or the bot unreachable: the restarting banner (section 2.4).
 */
export const RELOAD_AFTER_MS = 4_000;

export type FollowUp<T> =
  | { kind: "done"; data: T }
  | { kind: "reload"; afterMs: number; message: string }
  | { kind: "relogin"; message: string }
  | { kind: "restarting"; message: string }
  | { kind: "error"; failure: Failure };

export function followUp<T>(result: Result<T>): FollowUp<T> {
  if (result.ok) return { kind: "done", data: result.data };
  const f = result.failure;
  if (f.kind === "unreachable" || f.kind === "unauthorized") return { kind: "restarting", message: "BunnyNexus is restarting, try again in a moment." };
  if (f.kind === "api") {
    switch (f.error.error) {
      case "still_saving":
        return { kind: "reload", afterMs: RELOAD_AFTER_MS, message: f.error.message };
      case "reauth":
        return { kind: "relogin", message: f.error.message };
      case "busy":
      case "writes_off":
      case "unavailable":
        return { kind: "restarting", message: f.error.message };
    }
  }
  return { kind: "error", failure: f };
}

/**
 * Runs a write; on 403 reauth runs `relogin` (which returns false when the visitor must click through Discord
 * themselves) and, when it succeeded, retries the write once. A second reauth is returned as is.
 */
export async function withReauth<T>(write: () => Promise<Result<T>>, relogin: () => Promise<boolean>): Promise<Result<T>> {
  const first = await write();
  if (first.ok || first.failure.kind !== "api" || first.failure.error.error !== "reauth") return first;
  if (!(await relogin())) return first;
  return write();
}
