import { NextResponse, type NextRequest } from "next/server";
import { hostConfig } from "@/lib/hosts";
import { LOGIN_COOKIE, SESSION_COOKIE, SESSION_TOKEN } from "@/lib/session-cookie";
import { botApi } from "@/server/bot-api/client";
import { Exchange } from "@/server/bot-api/schemas";
import { serverEnv } from "@/server/env";
import { redirectUri, sameText, SESSION_MAX_AGE_S, unseal } from "@/server/login";
import { forget } from "@/server/session";

/** Section 7.1: Discord sends the visitor back here. The bot exchanges the code; this only checks and forwards. */
export async function GET(request: NextRequest) {
  const { login } = serverEnv();
  const { dashboardUrl } = hostConfig();
  const origin = dashboardUrl.origin;
  const done = (path: string) => {
    const r = NextResponse.redirect(`${origin}${path}`, 303);
    r.cookies.set(LOGIN_COOKIE, "", { path: "/", secure: true, httpOnly: true, sameSite: "lax", maxAge: 0 });
    r.headers.set("Cache-Control", "no-store");
    return r;
  };
  if (!login) return done("/auth/problem?why=off");
  const q = request.nextUrl.searchParams;
  const pending = unseal(login.cookieKey, request.cookies.get(LOGIN_COOKIE)?.value);
  const state = q.get("state");
  if (!pending || !state || !sameText(state, pending.state)) return done("/auth/problem?why=expired");
  if (q.has("error")) return done(pending.quiet ? `/auth/login?next=${encodeURIComponent(pending.next)}` : "/auth/problem?why=cancelled");
  const code = q.get("code");
  if (!code || !/^[A-Za-z0-9_-]{10,128}$/.test(code)) return done("/auth/problem?why=expired");

  const result = await botApi().call({
    method: "POST",
    path: "/auth/exchange",
    body: { code, codeVerifier: pending.verifier, redirectUri: redirectUri(origin) },
    schema: Exchange,
  });
  if (!result.ok) {
    const f = result.failure;
    const why = f.kind === "api" && f.status === 400 ? "expired" : f.kind === "api" && f.error.error === "rate_limited" ? "busy" : "restarting";
    return done(`/auth/problem?why=${why}`);
  }
  // Log the old session out, so one browser never holds two.
  const old = request.cookies.get(SESSION_COOKIE)?.value;
  if (old && SESSION_TOKEN.test(old)) {
    forget(old);
    void botApi().call({ method: "DELETE", path: "/session", session: old, schema: null });
  }
  const response = done(pending.next);
  response.cookies.set(SESSION_COOKIE, result.data.sessionToken, { path: "/", secure: true, httpOnly: true, sameSite: "lax", maxAge: SESSION_MAX_AGE_S });
  return response;
}
