import type { Metadata } from "next";
import { PageHead } from "@/components/site/page-head";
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
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="My Alerts">Free games BunnyNexus sends you in a DM.</PageHead>
      {!r || !r.ok ? (
        <Restarting />
      ) : (
        <dl className="max-w-2xl border-b text-lg">
          <Row term="DMs">{!r.data.enabled ? "Off for everyone right now" : r.data.subscribed ? "On" : "Off"}</Row>
          {r.data.subscribed && <Row term="Games">{r.data.sections.map((s) => SECTIONS[s] ?? s).join(", ") || "None"}</Row>}
          <Row term="Change">
            Use <code className="rounded-sm bg-surface-2 px-1.5 py-0.5 text-[0.9em]">/free-games dms</code> in Discord.
          </Row>
        </dl>
      )}
    </div>
  );
}

function Row({ term, children }: { term: string; children: React.ReactNode }) {
  return (
    <div className="grid gap-1 border-t py-4 sm:grid-cols-[10rem_1fr]">
      <dt className="text-muted-foreground">{term}</dt>
      <dd>{children}</dd>
    </div>
  );
}
