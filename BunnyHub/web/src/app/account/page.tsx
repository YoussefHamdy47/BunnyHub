import { Download } from "lucide-react";
import type { Metadata } from "next";
import { DashPage, DashPanel, Fact } from "@/components/dash/dash-page";
import { LegalNotice } from "@/components/site/legal-notice";
import { Restarting } from "@/components/site/restarting";
import { Button } from "@/components/ui/button";
import { LinkButton } from "@/components/ui/link-button";
import { SubmitButton } from "@/components/ui/submit-button";
import { botApi } from "@/server/bot-api/client";
import { MeData } from "@/server/bot-api/schemas";
import { serverEnv } from "@/server/env";
import { csrfToken } from "@/server/login";
import { requireLogin } from "@/server/session";

export const metadata: Metadata = { title: "Account", robots: { index: false } };

export default async function Account({ searchParams }: PageProps<"/account">) {
  const w = await requireLogin("/account");
  const r = w.kind === "in" ? await botApi().call({ path: "/me/data", session: w.token, schema: MeData }) : null;
  const login = serverEnv().login;
  const failed = (await searchParams).download === "failed";
  return (
    <DashPage title="Account" note="What BunnyNexus stores about you.">
      {!r || !r.ok || w.kind !== "in" ? (
        <Restarting again />
      ) : (
        <>
          {failed && (
            <p role="alert" className="mx-auto mb-6 max-w-2xl rounded-lg border border-border-strong bg-surface-2 p-4 text-lg font-semibold">
              The download didn’t work. Try again in a moment.
            </p>
          )}
          <DashPanel>
            <dl className="text-lg">
              <Fact term="Name">{r.data.user.name}</Fact>
              <Fact term="Discord ID">{r.data.user.id}</Fact>
              <Fact term="Free-game DMs">{r.data.dmAlerts?.subscribed ? "On" : "Off"}</Fact>
              {(r.data.studyTimer || r.data.pastSemesters > 0) && (
                <Fact term="Old study data">{`Yes${r.data.pastSemesters > 0 ? `, ${r.data.pastSemesters} past semesters` : ""}`}</Fact>
              )}
              <Fact term="Logged in on">{r.data.sessions === 1 ? "1 browser" : `${r.data.sessions} browsers`}</Fact>
            </dl>
          </DashPanel>
          {login && (
            <div className="mx-auto mt-8 flex max-w-2xl flex-wrap items-center justify-center gap-4">
              <form method="post" action="/auth/export-data">
                <input type="hidden" name="csrf" value={csrfToken(login.cookieKey, w.token)} />
                <Button type="submit" variant="secondary">
                  <Download className="size-4" aria-hidden /> Download my data
                </Button>
              </form>
              <LinkButton href="/account/delete" variant="secondary">
                Delete my data
              </LinkButton>
              <form method="post" action="/auth/logout-all">
                <input type="hidden" name="csrf" value={csrfToken(login.cookieKey, w.token)} />
                <SubmitButton>Log out everywhere</SubmitButton>
              </form>
            </div>
          )}
          <LegalNotice className="mt-8 text-center" />
        </>
      )}
    </DashPage>
  );
}
