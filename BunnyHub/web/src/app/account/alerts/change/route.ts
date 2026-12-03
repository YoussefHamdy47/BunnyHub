import { hostConfig } from "@/lib/hosts";
import { botApi } from "@/server/bot-api/client";
import { serverEnv } from "@/server/env";
import { writeState } from "@/server/guild-writes";
import { changeAlerts, jsonBody } from "@/server/my-alerts";
import { sessionToken } from "@/server/session";

/** Saves the game types, or sends a test DM. Not a Server Action: those queue, and Turn Off must not wait behind one. */
export async function POST(request: Request) {
  const out = await changeAlerts(await jsonBody(request), {
    token: await sessionToken(),
    headers: request.headers,
    cookieKey: serverEnv().login?.cookieKey ?? null,
    dashboardOrigin: hostConfig().dashboardUrl.origin,
    bot: botApi(),
    state: writeState(),
  });
  return Response.json(out, { headers: { "Cache-Control": "no-store" } });
}
