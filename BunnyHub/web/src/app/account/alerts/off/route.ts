import { hostConfig } from "@/lib/hosts";
import { botApi } from "@/server/bot-api/client";
import { serverEnv } from "@/server/env";
import { writeState } from "@/server/guild-writes";
import { jsonBody, turnOffAlerts } from "@/server/my-alerts";
import { sessionToken } from "@/server/session";

/** Turns the DMs off; beside whatever else is running. */
export async function POST(request: Request) {
  const out = await turnOffAlerts(await jsonBody(request), {
    token: await sessionToken(),
    headers: request.headers,
    cookieKey: serverEnv().login?.cookieKey ?? null,
    dashboardOrigin: hostConfig().dashboardUrl.origin,
    bot: botApi(),
    state: writeState(),
  });
  return Response.json(out, { headers: { "Cache-Control": "no-store" } });
}
