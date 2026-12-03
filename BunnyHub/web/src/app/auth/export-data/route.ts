import { NextResponse, type NextRequest } from "next/server";
import { hostConfig } from "@/lib/hosts";
import { SESSION_COOKIE } from "@/lib/session-cookie";
import { botApi } from "@/server/bot-api/client";
import { serverEnv } from "@/server/env";
import { writeState } from "@/server/guild-writes";
import { exportMyData, REFUSED_TEXT } from "@/server/my-data";

/** POST only, from the Account page's form: the person's own data as a JSON file. */
export async function POST(request: NextRequest) {
  const origin = hostConfig().dashboardUrl.origin;
  const form = await request.formData().catch(() => null);
  const out = await exportMyData(
    { csrf: form?.get("csrf") },
    { token: request.cookies.get(SESSION_COOKIE)?.value, headers: request.headers, cookieKey: serverEnv().login?.cookieKey ?? null, dashboardOrigin: origin, bot: botApi(), state: writeState() },
  );
  if (out.kind === "refused") return new NextResponse(REFUSED_TEXT, { status: 403, headers: { "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" } });
  if (out.kind !== "file") {
    const r = NextResponse.redirect(`${origin}${out.kind === "out" ? "/auth/login?next=/account" : "/account?download=failed"}`, 303);
    r.headers.set("Cache-Control", "no-store");
    return r;
  }
  return new NextResponse(out.json, {
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Content-Disposition": `attachment; filename="bunnynexus-data-${new Date().toISOString().slice(0, 10)}.json"`,
      "Cache-Control": "no-store",
    },
  });
}
