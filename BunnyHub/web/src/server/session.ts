import "server-only";
import { createHash } from "node:crypto";
import { cookies } from "next/headers";
import { redirect } from "next/navigation";
import { cache } from "react";
import { SESSION_COOKIE, SESSION_TOKEN } from "@/lib/session-cookie";
import { botApi, type Result } from "./bot-api/client";
import { Session, type Session as SessionT } from "./bot-api/schemas";

/**
 * Who is logged in on the dashboard host. The website only forwards the session token; the bot says whose it is.
 * Each token's answer is kept 30 s in memory (at most 5,000, by the token's hash; section 7.2).
 */
type Entry = { session: SessionT | null; at: number };
const KEPT_MS = 30_000;
const MAX = 5_000;
const g = globalThis as typeof globalThis & { __bunnySessions?: Map<string, Entry> };
const sessions: Map<string, Entry> = (g.__bunnySessions ??= new Map());

const hash = (token: string) => createHash("sha256").update(token).digest("base64url");

export async function sessionToken(): Promise<string | null> {
  const token = (await cookies()).get(SESSION_COOKIE)?.value;
  return token && SESSION_TOKEN.test(token) ? token : null;
}

export type Who = { kind: "in"; session: SessionT; token: string } | { kind: "out" } | { kind: "restarting" };

/** Once per request. "restarting": the bot didn't answer, so nobody is logged out because of it. */
export const who = cache(async (): Promise<Who> => {
  const token = await sessionToken();
  if (!token) return { kind: "out" };
  const key = hash(token);
  const kept = sessions.get(key);
  if (kept && Date.now() - kept.at < KEPT_MS) return kept.session ? { kind: "in", session: kept.session, token } : { kind: "out" };
  const r: Result<SessionT> = await botApi().call({ path: "/session", session: token, schema: Session });
  if (r.ok) return remember(key, r.data), { kind: "in", session: r.data, token };
  if (r.failure.kind === "api" && r.failure.error.error === "no_session") return remember(key, null), { kind: "out" };
  return { kind: "restarting" };
});

function remember(key: string, session: SessionT | null) {
  sessions.delete(key);
  sessions.set(key, { session, at: Date.now() });
  while (sessions.size > MAX) {
    const oldest = sessions.keys().next().value;
    if (oldest === undefined) break;
    sessions.delete(oldest);
  }
}

export function forget(token: string) {
  sessions.delete(hash(token));
}

/** For pages that need a login: the session, or a redirect to log in and come back. */
export async function requireLogin(next: string): Promise<Exclude<Who, { kind: "out" }>> {
  const w = await who();
  if (w.kind === "out") redirect(`/auth/login?next=${encodeURIComponent(next)}`);
  return w;
}
