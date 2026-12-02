import "server-only";
import { createHash } from "node:crypto";
import { RateLimiter } from "@/lib/rate-limit";
import { SESSION_TOKEN } from "@/lib/session-cookie";
import { WriteInput, type Change, type Outcome } from "@/lib/write-input";
import type { BotApiClient, CallOptions } from "./bot-api/client";
import { outcomeOf } from "./bot-api/follow-up";
import { WriteResult } from "./bot-api/schemas";
import { csrfOk } from "./login";

/**
 * The one way a settings page changes a server (sections 8.5, 9.3). In order: a session cookie, our Origin and CSRF
 * checks, the website's write limit, strict input, no double submit, then exactly one signed call. Who may change the
 * server is the bot's decision, made on that call.
 */
const SUBMIT_KEPT_MS = 10 * 60_000;
const SUBMITS_MAX = 20_000;
/** The bot says writes are paused only when one is refused, so the page stays read-only for this long after. */
export const PAUSE_SHOWN_MS = 60_000;

export class WriteState {
  private readonly limiter: RateLimiter;
  private readonly submits = new Map<string, number>();
  private readonly running = new Set<string>();
  private pausedNotice: { message: string; until: number } | null = null;

  constructor(private readonly now: () => number = Date.now) {
    this.limiter = new RateLimiter(now);
  }

  take(session: string) {
    return this.limiter.take("dash-write", session);
  }

  /** False for a submit already seen: a replay or a second click. */
  firstTime(id: string): boolean {
    const now = this.now();
    for (const [k, at] of this.submits) {
      if (now - at <= SUBMIT_KEPT_MS && this.submits.size < SUBMITS_MAX) break;
      this.submits.delete(k);
    }
    if (this.submits.has(id)) return false;
    this.submits.set(id, now);
    return true;
  }

  /** One write at a time for a session and server. */
  begin(key: string): boolean {
    if (this.running.has(key)) return false;
    this.running.add(key);
    return true;
  }

  end(key: string) {
    this.running.delete(key);
  }

  pause(message: string) {
    this.pausedNotice = { message, until: this.now() + PAUSE_SHOWN_MS };
  }

  resume() {
    this.pausedNotice = null;
  }

  paused(): string | null {
    return this.pausedNotice && this.pausedNotice.until > this.now() ? this.pausedNotice.message : null;
  }
}

const g = globalThis as typeof globalThis & { __bunnyWrites?: WriteState };
export function writeState(): WriteState {
  return (g.__bunnyWrites ??= new WriteState());
}

export type WriteDeps = {
  token: string | null;
  headers: Headers;
  cookieKey: Buffer | null;
  dashboardOrigin: string;
  bot: Pick<BotApiClient, "call">;
  state: WriteState;
};

/** The API call for one change; paths hold only validated ids. */
export function request(guildId: string, v: string, change: Change): Pick<CallOptions<unknown>, "method" | "path" | "body"> {
  const at = `/guilds/${guildId}`;
  switch (change.kind) {
    case "section.save": {
      const { channelId, roleId, launchers, reminderHours, reminderPing, keepLauncherPings, postCurrent } = change;
      return { method: "PUT", path: `${at}/free-games/${change.section}`, body: { v, channelId, roleId, launchers, reminderHours, reminderPing, keepLauncherPings, postCurrent } };
    }
    case "section.off":
      return { method: "DELETE", path: `${at}/free-games/${change.section}`, body: { v } };
    case "launcher.ping":
      return { method: "PUT", path: `${at}/channel-pings`, body: { v, launcher: change.launcher, roleId: change.roleId } };
    case "deals.save": {
      const { channelId, style, roleId, pingStores, pingEveryHours } = change;
      return { method: "PUT", path: `${at}/deals-board`, body: { v, channelId, style, roleId, pingStores, pingEveryHours } };
    }
    case "deals.off":
      return { method: "DELETE", path: `${at}/deals-board`, body: { v } };
    case "deals.auto":
      return { method: "POST", path: `${at}/deals-board/auto-setup`, body: { v } };
    case "picker.post":
      return { method: "PUT", path: `${at}/role-picker`, body: { v, channelId: change.channelId } };
    case "setup":
      return { method: "POST", path: `${at}/setup-everything`, body: { v, reuseExisting: change.reuseExisting } };
  }
}

const BLOCKED: Outcome = { kind: "blocked", message: "This request didn’t come from the settings page. Reload the page and try again." };

export async function runWrite(raw: unknown, deps: WriteDeps): Promise<Outcome> {
  const { token, state } = deps;
  if (!token || !SESSION_TOKEN.test(token)) return { kind: "login" };
  const csrf = raw !== null && typeof raw === "object" ? (raw as { csrf?: unknown }).csrf : undefined;
  if (!deps.cookieKey || !csrfOk(deps.cookieKey, token, csrf, deps.headers, deps.dashboardOrigin)) return BLOCKED;
  const session = createHash("sha256").update(token).digest("base64url");
  const limit = state.take(session);
  if (!limit.allowed) return { kind: "limited", retryAfter: limit.retryAfter };
  const parsed = WriteInput.safeParse(raw);
  if (!parsed.success) return { kind: "blocked", message: "That form wasn’t filled in correctly. Reload the page and try again." };
  const { guildId, v, submit, change } = parsed.data;
  const running = `${session}|${guildId}`;
  if (!state.firstTime(`${session}|${submit}`) || !state.begin(running)) return { kind: "duplicate" };
  try {
    const result = await deps.bot.call({ ...request(guildId, v, change), session: token, schema: WriteResult });
    const outcome = outcomeOf(result);
    if (outcome.kind === "paused") state.pause(outcome.message);
    if (outcome.kind === "saved") state.resume();
    // Never show another server's settings, whatever the answer says.
    if ("guild" in outcome && outcome.guild && outcome.guild.id !== guildId) return { kind: "unknown" };
    return outcome;
  } finally {
    state.end(running);
  }
}
