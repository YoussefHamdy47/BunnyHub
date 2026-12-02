import "server-only";
import type { Outcome } from "@/lib/write-input";
import type { Result } from "./client";
import type { WriteResult } from "./schemas";
import type { z } from "zod";

/**
 * What a settings page is told after a write (section 17, phase 4c-1). Nothing here sends anything again:
 * still_saving and unknown make the page reload the real settings; reauth makes it log in again and ask again.
 */
export function outcomeOf(result: Result<z.infer<typeof WriteResult>>): Outcome {
  if (result.ok) return { kind: "saved", message: result.data.message, guild: result.data.guild };
  const f = result.failure;
  switch (f.kind) {
    case "unreachable":
      return f.sent ? { kind: "unknown" } : { kind: "restarting" };
    case "unauthorized":
      return { kind: "restarting" };
    case "bad_response":
      // It may have been saved: the answer just couldn't be read.
      return { kind: "unknown" };
    case "api": {
      const { error, message, guild, retryAfter } = f.error;
      switch (error) {
        case "conflict":
          return guild ? { kind: "conflict", guild } : { kind: "unknown" };
        case "refused":
          return { kind: "refused", message };
        case "still_saving":
          return { kind: "still_saving" };
        case "discord_unavailable":
          return { kind: "partial", message, guild: guild ?? null };
        case "writes_off":
          return { kind: "paused", message };
        case "rate_limited":
          return { kind: "limited", retryAfter: Math.max(1, retryAfter ?? 30) };
        case "reauth":
          return { kind: "reauth" };
        case "no_session":
          return { kind: "login" };
        case "forbidden":
        case "not_found":
          return { kind: "forbidden", message };
        case "busy":
        case "unavailable":
          return { kind: "later", message };
        case "bad_request":
          return { kind: "blocked", message };
        default:
          return { kind: "unknown" };
      }
    }
  }
}
