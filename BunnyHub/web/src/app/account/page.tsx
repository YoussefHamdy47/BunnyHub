import { Bell, ChevronRight, Download } from "lucide-react";
import type { Metadata } from "next";
import { redirect } from "next/navigation";
import type { ReactNode } from "react";
import { DashPage, DashPanel } from "@/components/dash/dash-page";
import { IconTile } from "@/components/settings/icons";
import { LegalNotice } from "@/components/site/legal-notice";
import { ReadAgainOnFocus } from "@/components/site/read-again-on-focus";
import { Restarting } from "@/components/site/restarting";
import { Button } from "@/components/ui/button";
import { LinkButton } from "@/components/ui/link-button";
import { SubmitButton } from "@/components/ui/submit-button";
import { typeNames } from "@/lib/alerts";
import { relative } from "@/lib/discord-text";
import { botApi } from "@/server/bot-api/client";
import { MeData } from "@/server/bot-api/schemas";
import { serverEnv } from "@/server/env";
import { csrfToken } from "@/server/login";
import { renderTime } from "@/server/public-data";
import { requireLogin } from "@/server/session";

export const metadata: Metadata = { title: "Account", robots: { index: false } };

type Dms = MeData["dmAlerts"];
const dmsText = (a: Dms) =>
  !a ? "Can’t be shown right now" : a.state === "pending" ? "Waiting for the confirmation DM" : a.state === "off" ? "Off" : `${a.enabled ? "On" : "Off for everyone right now"}: ${typeNames(a.sections)}`;

export default async function Account({ searchParams }: PageProps<"/account">) {
  const w = await requireLogin("/account");
  const r = w.kind === "in" ? await botApi().call({ path: "/me/data", session: w.token, schema: MeData }) : null;
  if (r && !r.ok && r.failure.kind === "api" && r.failure.error.error === "no_session") redirect("/auth/login?next=/account");
  const login = serverEnv().login;
  const failed = (await searchParams).download === "failed";
  const now = renderTime();
  return (
    <DashPage title="Account" note={r?.ok ? r.data.user.name : undefined}>
      {!r || !r.ok || w.kind !== "in" || !login ? (
        <Restarting again />
      ) : (
        <div className="mx-auto max-w-2xl space-y-6">
          <ReadAgainOnFocus />
          {failed && (
            <p role="alert" className="notice rounded-lg px-4 py-3 text-lg font-semibold" data-tone="bad">
              The download didn’t work. Try again in a moment.
            </p>
          )}

          <DashPanel className="relative transition-colors hover:border-border-strong">
            <div className="flex items-center gap-4 py-5">
              <IconTile icon={Bell} on={r.data.dmAlerts?.state === "on" && r.data.dmAlerts.enabled} className="size-13 [&_svg]:size-7" />
              <div className="min-w-0 flex-1">
                <h2 className="heading text-2xl">
                  <a href="/account/alerts" className="row-open">
                    My Alerts
                  </a>
                </h2>
                <p className="wrap-anywhere text-muted-foreground">{dmsText(r.data.dmAlerts)}</p>
              </div>
              <ChevronRight className="size-5 shrink-0 text-muted-foreground" aria-hidden />
            </div>
          </DashPanel>

          <Part title="Where you’re logged in">
            <ul className="divide-y">
              {r.data.logins.map((l) => (
                <li key={l.loggedInAt + l.lastSeen} className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-0.5 py-3">
                  <span className="font-semibold">{l.current ? "This browser" : "Another login"}</span>
                  <span className="text-muted-foreground">
                    Logged in <time dateTime={l.loggedInAt}>{relative(l.loggedInAt, now)}</time>, {l.current ? "active now" : <>last used <time dateTime={l.lastSeen}>{relative(l.lastSeen, now)}</time></>}
                  </span>
                </li>
              ))}
            </ul>
            {r.data.sessions > r.data.logins.length && <p className="pb-3 text-muted-foreground">And {r.data.sessions - r.data.logins.length} more.</p>}
            <form method="post" action="/auth/logout-all" className="pt-2 pb-5">
              <input type="hidden" name="csrf" value={csrfToken(login.cookieKey, w.token)} />
              <SubmitButton>Log Out Everywhere</SubmitButton>
            </form>
          </Part>

          <Part title="Your data">
            <dl className="divide-y">
              <Line term="Discord ID">{r.data.user.id}</Line>
              {(r.data.studyTimer || r.data.pastSemesters > 0) && <Line term="Old study data">{`Yes${r.data.pastSemesters > 0 ? `, ${r.data.pastSemesters} past semesters` : ""}`}</Line>}
            </dl>
            <form method="post" action="/auth/export-data" className="pt-2 pb-5">
              <input type="hidden" name="csrf" value={csrfToken(login.cookieKey, w.token)} />
              <Button type="submit" variant="secondary">
                <Download className="size-4" aria-hidden /> Download My Data
              </Button>
            </form>
          </Part>

          <LegalNotice className="text-center" />
          <p className="text-center">
            <LinkButton href="/account/delete" variant="ghost" size="sm" className="h-11 text-muted-foreground">
              Delete My Data
            </LinkButton>
          </p>
        </div>
      )}
    </DashPage>
  );
}

function Part({ title, children }: { title: string; children: ReactNode }) {
  return (
    <DashPanel>
      <h2 className="heading pt-5 text-2xl">{title}</h2>
      <div className="mt-1">{children}</div>
    </DashPanel>
  );
}

function Line({ term, children }: { term: string; children: ReactNode }) {
  return (
    <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-0.5 py-3">
      <dt className="text-muted-foreground">{term}</dt>
      <dd className="wrap-anywhere">{children}</dd>
    </div>
  );
}
