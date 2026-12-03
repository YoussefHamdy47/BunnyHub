import "server-only";
import { createHash } from "node:crypto";
import { AlertsInput, OffInput, REASONS, type AlertsOutcome, type Reason } from "@/lib/alerts";
import { SESSION_TOKEN } from "@/lib/session-cookie";
import type { BotApiClient, Failure } from "./bot-api/client";
import { AlertsOff, AlertsWrite, Message } from "./bot-api/schemas";
import type { WriteState } from "./guild-writes";
import { csrfOk } from "./login";

/**
 * A person's own DMs, under the same rules as a settings change (guild-writes.ts): session, Origin, CSRF, limit, strict
 * input, no double submit, then exactly one signed call that names nobody: the bot goes by the session alone. Turn Off
 * waits for no save or test and has a limit of its own (proxy.ts).
 */
export type AlertsDeps = { token: string | null; headers: Headers; cookieKey: Buffer | null; dashboardOrigin: string; bot: Pick<BotApiClient, "call">; state: WriteState };

function checked(raw: unknown, d: AlertsDeps): { token: string; session: string } | AlertsOutcome {
  if (!d.token || !SESSION_TOKEN.test(d.token)) return { kind: "login" };
  const csrf = raw !== null && typeof raw === "object" ? (raw as { csrf?: unknown }).csrf : undefined;
  if (!d.cookieKey || !csrfOk(d.cookieKey, d.token, csrf, d.headers, d.dashboardOrigin)) return { kind: "blocked" };
  return { token: d.token, session: createHash("sha256").update(d.token).digest("base64url") };
}

function failed(f: Failure): AlertsOutcome {
  if (f.kind === "unreachable") return f.sent ? { kind: "unknown" } : { kind: "restarting" };
  if (f.kind === "unauthorized") return { kind: "restarting" };
  // It may have been done: the answer just couldn't be read (a bot of another version, too).
  if (f.kind === "bad_response") return { kind: "unknown" };
  const { error, alerts, reason, retryAfter, message } = f.error;
  switch (error) {
    case "conflict":
      return alerts ? { kind: "conflict", alerts } : { kind: "unknown" };
    case "refused":
      return REASONS.includes(reason as Reason) ? { kind: "refused", reason: reason as Reason } : { kind: "later" };
    case "still_saving":
      return { kind: "still_saving" };
    case "writes_off":
      return { kind: "paused", message };
    case "rate_limited":
      return { kind: "limited", retryAfter: Math.max(1, retryAfter ?? 30) };
    case "no_session":
      return { kind: "login" };
    case "server_error":
    case "unavailable":
      return { kind: "unknown" };
    default:
      // Nothing was done: busy, or a bot of another version that doesn't know this request.
      return { kind: "later" };
  }
}

export async function changeAlerts(raw: unknown, d: AlertsDeps): Promise<AlertsOutcome> {
  const who = checked(raw, d);
  if ("kind" in who) return who;
  const limit = d.state.take(who.session);
  if (!limit.allowed) return { kind: "limited", retryAfter: limit.retryAfter };
  const parsed = AlertsInput.safeParse(raw);
  if (!parsed.success) return { kind: "blocked" };
  const running = `${who.session}|alerts`;
  if (!d.state.firstTime(`${who.session}|${parsed.data.submit}`) || !d.state.begin(running)) return { kind: "duplicate" };
  try {
    if (parsed.data.kind === "test") {
      const r = await d.bot.call({ method: "POST", path: "/me/alerts/test", session: who.token, schema: Message });
      return r.ok ? { kind: "tested" } : noted(failed(r.failure), d.state);
    }
    const { v, sections } = parsed.data;
    const r = await d.bot.call({ method: "PUT", path: "/me/alerts", body: { v, sections }, session: who.token, schema: AlertsWrite });
    if (!r.ok) return noted(failed(r.failure), d.state);
    d.state.resume();
    return { kind: "saved", alerts: r.data.alerts };
  } finally {
    d.state.end(running);
  }
}

function noted(o: AlertsOutcome, state: WriteState): AlertsOutcome {
  if (o.kind === "paused") state.pause(o.message);
  return o;
}

export async function turnOffAlerts(raw: unknown, d: AlertsDeps): Promise<AlertsOutcome> {
  const who = checked(raw, d);
  if ("kind" in who) return who;
  const parsed = OffInput.safeParse(raw);
  if (!parsed.success) return { kind: "blocked" };
  const running = `${who.session}|alerts-off`;
  if (!d.state.firstTime(`${who.session}|${parsed.data.submit}`) || !d.state.begin(running)) return { kind: "duplicate" };
  try {
    const r = await d.bot.call({ method: "DELETE", path: "/me/alerts", session: who.token, schema: AlertsOff });
    return r.ok ? { kind: "off", alerts: r.data.alerts, stillSending: r.data.stillSending } : failed(r.failure);
  } finally {
    d.state.end(running);
  }
}

const MAX_BODY = 4096;
/** The JSON a page sent; anything else is undefined. */
export async function jsonBody(request: Request): Promise<unknown> {
  if (!request.headers.get("content-type")?.startsWith("application/json")) return undefined;
  if (Number(request.headers.get("content-length") ?? 0) > MAX_BODY) return undefined;
  try {
    const text = await request.text();
    return text.length > MAX_BODY ? undefined : JSON.parse(text);
  } catch {
    return undefined;
  }
}
