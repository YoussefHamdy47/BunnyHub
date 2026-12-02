import type { NextRequest } from "next/server";
import { oldPanel } from "@/lib/settings";
import { requireLogin } from "@/server/session";

/**
 * The server pages of before, now panels on Home. Logging in comes first, so the panel isn't lost on the way.
 * /free-games keeps the section after #: the browser carries it over.
 */
export async function GET(_: NextRequest, { params }: { params: Promise<{ guildId: string; panel: string }> }) {
  const { guildId, panel } = await params;
  const hash = oldPanel(panel);
  if (!/^[0-9]{17,20}$/.test(guildId) || hash === null) return new Response(null, { status: 404 });
  await requireLogin(`/dashboard/${guildId}/${panel}`);
  return new Response(null, { status: 307, headers: { Location: `/dashboard/${guildId}${hash}`, "Cache-Control": "no-store" } });
}
