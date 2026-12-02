import type { NextRequest } from "next/server";
import { hostConfig } from "@/lib/hosts";
import { botApi } from "@/server/bot-api/client";
import { Guild } from "@/server/bot-api/schemas";
import { sameOrigin } from "@/server/login";
import { sessionToken } from "@/server/session";

const answer = (status: number, body?: unknown) => Response.json(body ?? null, { status, headers: { "Cache-Control": "no-store" } });

/** The settings as the bot has them now, for a page that just saved and didn't hear back. Reads only. */
export async function GET(request: NextRequest, { params }: { params: Promise<{ guildId: string }> }) {
  const { guildId } = await params;
  if (!/^[0-9]{17,20}$/.test(guildId)) return answer(404);
  if (!sameOrigin(request.headers, hostConfig().dashboardUrl.origin)) return answer(403);
  const token = await sessionToken();
  if (!token) return answer(401);
  const r = await botApi().call({ path: `/guilds/${guildId}`, session: token, schema: Guild });
  if (r.ok) return r.data.id === guildId ? answer(200, r.data) : answer(502);
  if (r.failure.kind === "api") {
    if (r.failure.error.error === "no_session") return answer(401);
    if (r.failure.status === 403 || r.failure.status === 404) return answer(404);
  }
  return answer(503);
}
