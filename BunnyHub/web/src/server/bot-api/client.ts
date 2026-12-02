import "server-only";
import { randomBytes } from "node:crypto";
import type { z } from "zod";
import { serverEnv } from "../env";
import { ApiError } from "./schemas";
import { signedHeaders } from "./sign";

/**
 * The only caller of the Bot API (sections 2.1, 5). Every call is signed (section 5.2) and parsed with its zod
 * schema; a response that doesn't match is an error, never rendered half-parsed.
 *
 * Retry rule (section 17, phase 4.1): when a call fails because the bot can't be reached or the connection drops,
 * with a bare 401 (for example a request signed just before the bot restarted), or with a 503 that means "nothing
 * ran" (busy, unavailable), it is retried once, signed afresh (new time, nonce and signature), never by resending
 * the same bytes. 503 still_saving is never retried: the write is still finishing and sending it again would
 * repeat it. writes_off and a write's discord_unavailable (it made part of the change) are not retried either.
 */
export type Method = "GET" | "PUT" | "POST" | "DELETE";

export type Failure =
  | { kind: "api"; status: number; error: ApiError }
  /** A bare 401: the signature, time or nonce was refused. */
  | { kind: "unauthorized"; status: 401 }
  /** Connection refused or dropped, or no answer in time. */
  | { kind: "unreachable"; status: 0; reason: string }
  /** The bot answered something that isn't contract v1. */
  | { kind: "bad_response"; status: number; reason: string };

export type Result<T> = { ok: true; status: number; data: T } | { ok: false; failure: Failure };

export type CallOptions<T> = {
  method?: Method;
  /** Path under /internal/v1 with its query, e.g. "/public/free?store=epic". */
  path: string;
  body?: unknown;
  session?: string | null;
  /** The response's schema; null for 204 answers. */
  schema: z.ZodType<T> | null;
  timeoutMs?: number;
  requestId?: string;
};

export type Transport = (url: string, init: RequestInit) => Promise<Response>;

export type ClientConfig = { baseUrl: string; key: Buffer; keyId: string; transport?: Transport; now?: () => number };

const PREFIX = "/internal/v1";

/** Client-side limits: the bot's budget (section 5.1) plus room for the network. */
export function defaultTimeout(method: Method, path: string): number {
  if (method === "GET") return path.startsWith("/public/") || path === "/health" ? 5_000 : 15_000;
  return 30_000;
}

export function shouldRetry(method: Method, failure: Failure): boolean {
  switch (failure.kind) {
    case "unreachable":
    case "unauthorized":
      return true;
    case "bad_response":
      return false;
    case "api": {
      if (failure.status !== 503) return false;
      const code = failure.error.error;
      if (code === "busy" || code === "unavailable") return true;
      return method === "GET" && code === "discord_unavailable";
    }
  }
}

export function requestId(): string {
  return randomBytes(12).toString("base64url");
}

export class BotApiClient {
  private readonly transport: Transport;
  private readonly now: () => number;

  constructor(private readonly cfg: ClientConfig) {
    this.transport = cfg.transport ?? ((url, init) => fetch(url, init));
    this.now = cfg.now ?? Date.now;
  }

  async call<T>(opts: CallOptions<T>): Promise<Result<T>> {
    const method = opts.method ?? "GET";
    const id = opts.requestId ?? requestId();
    const first = await this.once(method, opts, id);
    if (first.ok || !shouldRetry(method, first.failure)) return first;
    return this.once(method, opts, id);
  }

  private async once<T>(method: Method, opts: CallOptions<T>, id: string): Promise<Result<T>> {
    const target = PREFIX + opts.path;
    const body = opts.body === undefined ? "" : JSON.stringify(opts.body);
    const headers: Record<string, string> = {
      ...signedHeaders({ keyId: this.cfg.keyId, key: this.cfg.key, method, target, body, session: opts.session, time: Math.floor(this.now() / 1000) }),
      "X-Request-Id": id,
      Accept: "application/json",
    };
    if (body) headers["Content-Type"] = "application/json";
    let res: Response;
    try {
      res = await this.transport(this.cfg.baseUrl + target, {
        method,
        headers,
        body: body || undefined,
        cache: "no-store",
        redirect: "error",
        signal: AbortSignal.timeout(opts.timeoutMs ?? defaultTimeout(method, opts.path)),
      });
    } catch (e) {
      return { ok: false, failure: { kind: "unreachable", status: 0, reason: e instanceof Error ? e.name : "error" } };
    }
    let raw: string;
    try {
      raw = await res.text();
    } catch (e) {
      return { ok: false, failure: { kind: "unreachable", status: 0, reason: e instanceof Error ? e.name : "error" } };
    }
    if (res.status === 401 && raw.length === 0) return { ok: false, failure: { kind: "unauthorized", status: 401 } };
    if (res.ok) {
      if (opts.schema === null) {
        return res.status === 204 ? { ok: true, status: 204, data: undefined as T } : bad(res.status, "expected no body");
      }
      const parsed = opts.schema.safeParse(json(raw));
      return parsed.success ? { ok: true, status: res.status, data: parsed.data } : bad(res.status, "not contract v2");
    }
    const error = ApiError.safeParse(json(raw));
    return error.success ? { ok: false, failure: { kind: "api", status: res.status, error: error.data } } : bad(res.status, "error not contract v2");
  }
}

function json(raw: string): unknown {
  try {
    return JSON.parse(raw);
  } catch {
    return undefined;
  }
}

function bad(status: number, reason: string): { ok: false; failure: Failure } {
  return { ok: false, failure: { kind: "bad_response", status, reason } };
}

let shared: BotApiClient | null = null;

/** The website's one client, configured from server-only env vars. */
export function botApi(): BotApiClient {
  if (!shared) {
    const env = serverEnv();
    shared = new BotApiClient({ baseUrl: env.botApiUrl, key: env.botApiKey, keyId: env.botApiKeyId });
  }
  return shared;
}
