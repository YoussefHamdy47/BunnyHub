import type { Metadata } from "next";
import { DashPage, DashPanel, Fact } from "@/components/dash/dash-page";
import { Restarting } from "@/components/site/restarting";
import { botApi } from "@/server/bot-api/client";
import { Alerts } from "@/server/bot-api/schemas";
import { requireLogin } from "@/server/session";

export const metadata: Metadata = { title: "My Alerts", robots: { index: false } };

const SECTIONS: Record<string, string> = { "major-pc": "Major PC launchers", "other-pc": "Indie & other PC", console: "Console", mobile: "Mobile" };

export default async function MyAlerts() {
  const w = await requireLogin("/account/alerts");
  const r = w.kind === "in" ? await botApi().call({ path: "/me/alerts", session: w.token, schema: Alerts }) : null;
  return (
    <DashPage title="My Alerts" note="Free games BunnyNexus sends you in a DM.">
      {!r || !r.ok ? (
        <Restarting again />
      ) : (
        <DashPanel>
          <dl className="text-lg">
            <Fact term="DMs">{!r.data.enabled ? "Off for everyone right now" : r.data.subscribed ? "On" : "Off"}</Fact>
            {r.data.subscribed && <Fact term="Games">{r.data.sections.map((s) => SECTIONS[s] ?? s).join(", ") || "None"}</Fact>}
            <Fact term="Change">
              Use <code className="rounded-sm bg-surface-2 px-1.5 py-0.5 text-[0.9em]">/free-games dms</code> in Discord.
            </Fact>
          </dl>
          </DashPanel>
      )}
    </DashPage>
  );
}
