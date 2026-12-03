import { NextResponse, type NextRequest } from "next/server";
import { hostConfig } from "@/lib/hosts";
import { SESSION_COOKIE } from "@/lib/session-cookie";
import { botApi } from "@/server/bot-api/client";
import { serverEnv } from "@/server/env";
import { writeState } from "@/server/guild-writes";
import { deleteMyData, REFUSED_TEXT } from "@/server/my-data";
import { forget } from "@/server/session";

/** POST only, from the Account page's form. Deleted: logged out everywhere and told so; anything else: back to the form. */
export async function POST(request: NextRequest) {
  const origin = hostConfig().dashboardUrl.origin;
  const token = request.cookies.get(SESSION_COOKIE)?.value;
  const form = await request.formData().catch(() => null);
  const outcome = await deleteMyData(
    { csrf: form?.get("csrf"), confirm: form?.get("confirm") },
    { token, headers: request.headers, cookieKey: serverEnv().login?.cookieKey ?? null, dashboardOrigin: origin, bot: botApi(), state: writeState() },
  );
  if (token) forget(token);
  if (outcome === "refused") return new NextResponse(REFUSED_TEXT, { status: 403, headers: { "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" } });
  const path = outcome === "deleted" ? "/auth/problem?why=deleted" : outcome === "out" ? "/auth/problem?why=ended" : `/account/delete?why=${outcome}`;
  const r = NextResponse.redirect(`${origin}${path}`, 303);
  r.headers.set("Cache-Control", "no-store");
  if (outcome === "deleted") {
    r.cookies.set(SESSION_COOKIE, "", { path: "/", secure: true, httpOnly: true, sameSite: "lax", maxAge: 0 });
    // Unsaved settings and the like in this browser, on this host.
    r.headers.set("Clear-Site-Data", '"storage"');
  }
  return r;
}
