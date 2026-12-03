import "server-only";
import { SESSION_TOKEN } from "@/lib/session-cookie";
import type { BotApiClient, Failure } from "./bot-api/client";
import { MeDataDeleted, MeExport } from "./bot-api/schemas";
import type { WriteState } from "./guild-writes";
import { csrfOk } from "./login";

/** Typed by the person to confirm. */
export const CONFIRM_WORD = "DELETE";

export type DeleteOutcome =
  | "deleted"
  /** The request didn't come from our page. */
  | "refused"
  /** Not logged in, or the login ended. */
  | "out"
  | "typed"
  | "running"
  | "reauth"
  /** Some is deleted, some not yet. */
  | "incomplete"
  | "paused"
  | "limited"
  | "restarting"
  /** No answer: it may or may not have finished. Never shown as done. */
  | "unknown";

export type MyDataDeps = {
  token: string | undefined;
  headers: Headers;
  cookieKey: Buffer | null;
  dashboardOrigin: string;
  bot: Pick<BotApiClient, "call">;
  state: WriteState;
};

type Fields = { csrf: unknown; confirm?: unknown };

function allowed(f: Fields, d: MyDataDeps): string | "refused" | "out" {
  if (!d.token || !SESSION_TOKEN.test(d.token)) return "out";
  if (!d.cookieKey || !csrfOk(d.cookieKey, d.token, f.csrf, d.headers, d.dashboardOrigin)) return "refused";
  return d.token;
}

function failed(f: Failure): DeleteOutcome {
  if (f.kind === "unreachable") return f.sent ? "unknown" : "restarting";
  if (f.kind === "bad_response") return "unknown";
  if (f.kind === "unauthorized") return "restarting";
  switch (f.error.error) {
    case "no_session":
      return "out";
    case "reauth":
      return "reauth";
    case "busy":
      return "incomplete";
    case "writes_off":
      return "paused";
    case "rate_limited":
      return "limited";
    case "still_saving":
      return "unknown";
    default:
      return "restarting";
  }
}

/** Deletes the logged-in person's data: their own session only, one at a time. Only the bot's plain yes is "deleted". */
export async function deleteMyData(f: Fields, d: MyDataDeps): Promise<DeleteOutcome> {
  const token = allowed(f, d);
  if (token === "out" || token === "refused") return token;
  if (typeof f.confirm !== "string" || f.confirm.trim() !== CONFIRM_WORD) return "typed";
  const key = `me|${token}`;
  if (!d.state.begin(key)) return "running";
  try {
    const r = await d.bot.call({ method: "DELETE", path: "/me/data", session: token, schema: MeDataDeleted, timeoutMs: 60_000 });
    return r.ok ? "deleted" : failed(r.failure);
  } finally {
    d.state.end(key);
  }
}

export type ExportOutcome = { kind: "file"; json: string } | { kind: "refused" | "out" | "failed" };

/** The logged-in person's data as a file. */
export async function exportMyData(f: Fields, d: MyDataDeps): Promise<ExportOutcome> {
  const token = allowed(f, d);
  if (token === "out" || token === "refused") return { kind: token };
  const r = await d.bot.call({ path: "/me/export", session: token, schema: MeExport, timeoutMs: 60_000 });
  if (!r.ok) return { kind: r.failure.kind === "api" && r.failure.error.error === "no_session" ? "out" : "failed" };
  return { kind: "file", json: JSON.stringify(r.data, null, 2) + "\n" };
}

export const REFUSED_TEXT = "This request didn't come from the site. Go back and try again.";
