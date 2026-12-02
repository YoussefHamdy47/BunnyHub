import type { Metadata } from "next";
import { DashPage, DashPanel, Fact } from "@/components/dash/dash-page";
import { Restarting } from "@/components/site/restarting";
import { SubmitButton } from "@/components/ui/submit-button";
import { botApi } from "@/server/bot-api/client";
import { MeData } from "@/server/bot-api/schemas";
import { serverEnv } from "@/server/env";
import { csrfToken } from "@/server/login";
import { requireLogin } from "@/server/session";

export const metadata: Metadata = { title: "Account", robots: { index: false } };

export default async function Account() {
  const w = await requireLogin("/account");
  const r = w.kind === "in" ? await botApi().call({ path: "/me/data", session: w.token, schema: MeData }) : null;
  const login = serverEnv().login;
  return (
    <DashPage title="Account" note="What BunnyNexus stores about you.">
      {!r || !r.ok || w.kind !== "in" ? (
        <Restarting again />
      ) : (
        <>
          <DashPanel>
            <dl className="text-lg">
              <Fact term="Name">{r.data.user.name}</Fact>
              <Fact term="Discord ID">{r.data.user.id}</Fact>
              <Fact term="Free-game DMs">{r.data.dmAlerts?.subscribed ? "On" : "Off"}</Fact>
              <Fact term="Study timer">{r.data.studyTimer ? `Yes${r.data.pastSemesters > 0 ? `, ${r.data.pastSemesters} past semesters` : ""}` : "No"}</Fact>
              <Fact term="Logged in on">{r.data.sessions === 1 ? "1 browser" : `${r.data.sessions} browsers`}</Fact>
              <Fact term="Kept">{r.data.kept}</Fact>
            </dl>
          </DashPanel>
          {login && (
            <form method="post" action="/auth/logout-all" className="mt-8 text-center">
              <input type="hidden" name="csrf" value={csrfToken(login.cookieKey, w.token)} />
              <SubmitButton>Log out everywhere</SubmitButton>
            </form>
          )}
        </>
      )}
    </DashPage>
  );
}
