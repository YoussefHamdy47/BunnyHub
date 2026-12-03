import type { NextRequest } from "next/server";
import type { AlertsState } from "@/lib/alerts";
import { hostConfig } from "@/lib/hosts";
import { botApi } from "@/server/bot-api/client";
import { Alerts } from "@/server/bot-api/schemas";
import { sameOrigin } from "@/server/login";
import { who } from "@/server/session";

const answer = (status: number, body: AlertsState | null = null) => Response.json(body, { status, headers: { "Cache-Control": "no-store" } });

/** The logged-in person's DMs as the bot has them now. Reads only. */
export async function GET(request: NextRequest) {
  if (!sameOrigin(request.headers, hostConfig().dashboardUrl.origin)) return answer(403);
  const w = await who();
  if (w.kind === "out") return answer(401);
  if (w.kind !== "in") return answer(503);
  const r = await botApi().call({ path: "/me/alerts", session: w.token, schema: Alerts });
  if (r.ok) return answer(200, { userId: w.session.user.id, alerts: r.data });
  return answer(r.failure.kind === "api" && r.failure.error.error === "no_session" ? 401 : 503);
}
