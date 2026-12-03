import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { AlertsPage } from "@/components/alerts/alerts-page";
import { DashPage } from "@/components/dash/dash-page";
import { Restarting } from "@/components/site/restarting";
import { botApi } from "@/server/bot-api/client";
import { Alerts } from "@/server/bot-api/schemas";
import { serverEnv } from "@/server/env";
import { writeState } from "@/server/guild-writes";
import { csrfToken } from "@/server/login";
import { renderTime } from "@/server/public-data";
import { typeSamples } from "@/server/samples";
import { requireLogin } from "@/server/session";

export const metadata: Metadata = { title: "My Alerts", robots: { index: false } };

const PATH = "/account/alerts";

export default async function MyAlerts() {
  const w = await requireLogin(PATH);
  const env = serverEnv();
  const now = renderTime();
  const r = w.kind === "in" ? await botApi().call({ path: "/me/alerts", session: w.token, schema: Alerts }) : null;
  if (r && !r.ok && r.failure.kind === "api" && r.failure.error.error === "no_session") redirect(`/auth/login?next=${encodeURIComponent(PATH)}`);
  return (
    <DashPage title="My Alerts" note="BunnyNexus sends you a Discord DM when a game you picked becomes free." edges>
      {w.kind !== "in" || !r || !r.ok || !env.login ? (
        <Restarting again />
      ) : (
        <AlertsPage
          initial={r.data}
          userId={w.session.user.id}
          csrf={csrfToken(env.login.cookieKey, w.token)}
          paused={writeState().paused()}
          samples={await typeSamples(now)}
          now={now}
          inviteUrl={env.inviteUrl}
          supportUrl={env.supportUrl}
        />
      )}
    </DashPage>
  );
}
