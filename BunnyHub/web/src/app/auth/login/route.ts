import { NextResponse, type NextRequest } from "next/server";
import { hostConfig } from "@/lib/hosts";
import { LOGIN_COOKIE } from "@/lib/session-cookie";
import { serverEnv } from "@/server/env";
import { authorizeUrl, LOGIN_MAX_AGE_S, newPending, redirectUri, seal } from "@/server/login";

/** Section 7.1: starts a Discord login. The pending login lives only in an encrypted cookie. */
export function GET(request: NextRequest) {
  const { login } = serverEnv();
  const { dashboardUrl } = hostConfig();
  if (!login) return NextResponse.redirect(`${dashboardUrl.origin}/auth/problem?why=off`, 303);
  const q = request.nextUrl.searchParams;
  const pending = newPending(q.get("next"), Date.now(), q.get("quiet") === "1");
  const response = NextResponse.redirect(authorizeUrl(login.clientId, redirectUri(dashboardUrl.origin), pending), 302);
  response.cookies.set(LOGIN_COOKIE, seal(login.cookieKey, pending), { path: "/", secure: true, httpOnly: true, sameSite: "lax", maxAge: LOGIN_MAX_AGE_S });
  response.headers.set("Cache-Control", "no-store");
  return response;
}
