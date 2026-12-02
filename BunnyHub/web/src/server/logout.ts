import "server-only";
import { NextResponse, type NextRequest } from "next/server";
import { hostConfig } from "@/lib/hosts";
import { SESSION_COOKIE, SESSION_TOKEN } from "@/lib/session-cookie";
import { botApi } from "./bot-api/client";
import { serverEnv } from "./env";
import { csrfOk } from "./login";
import { forget } from "./session";

/** POST only, with the CSRF checks of section 9.3; then back to the public site. */
export async function logout(request: NextRequest, path: "/session" | "/sessions"): Promise<NextResponse> {
  const { login } = serverEnv();
  const { dashboardUrl, publicUrl } = hostConfig();
  const token = request.cookies.get(SESSION_COOKIE)?.value;
  const home = NextResponse.redirect(`${publicUrl.origin}/#signed-out`, 303);
  home.headers.set("Cache-Control", "no-store");
  if (!token || !SESSION_TOKEN.test(token)) return home;
  const form = await request.formData().catch(() => null);
  if (!login || !csrfOk(login.cookieKey, token, form?.get("csrf"), request.headers, dashboardUrl.origin))
    return new NextResponse("This request didn't come from the site. Go back and try again.", { status: 403, headers: { "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" } });
  forget(token);
  const result = await botApi().call({ method: "DELETE", path, session: token, schema: null });
  // "Log out everywhere" must be told when the bot couldn't do it; logging out here always clears this browser.
  if (path === "/sessions" && !result.ok && !(result.failure.kind === "api" && result.failure.error.error === "no_session"))
    return NextResponse.redirect(`${dashboardUrl.origin}/auth/problem?why=restarting`, 303);
  home.cookies.set(SESSION_COOKIE, "", { path: "/", secure: true, httpOnly: true, sameSite: "lax", maxAge: 0 });
  return home;
}
