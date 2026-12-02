import type { Metadata } from "next";
import { PageHead } from "@/components/site/page-head";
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
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="Account">What BunnyNexus stores about you.</PageHead>
      {!r || !r.ok || w.kind !== "in" ? (
        <Restarting />
      ) : (
        <>
          <dl className="max-w-2xl border-b text-lg">
            <Row term="Name">{r.data.user.name}</Row>
            <Row term="Discord ID">{r.data.user.id}</Row>
            <Row term="Free-game DMs">{r.data.dmAlerts?.subscribed ? "On" : "Off"}</Row>
            <Row term="Study timer">{r.data.studyTimer ? `Yes${r.data.pastSemesters > 0 ? `, ${r.data.pastSemesters} past semesters` : ""}` : "No"}</Row>
            <Row term="Logged in on">{r.data.sessions === 1 ? "1 browser" : `${r.data.sessions} browsers`}</Row>
            <Row term="Kept">{r.data.kept}</Row>
          </dl>
          {login && (
            <form method="post" action="/auth/logout-all" className="mt-10">
              <input type="hidden" name="csrf" value={csrfToken(login.cookieKey, w.token)} />
              <SubmitButton>Log out everywhere</SubmitButton>
            </form>
          )}
        </>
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
