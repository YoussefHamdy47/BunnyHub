import type { Metadata } from "next";
import { DashPage, DashPanel } from "@/components/dash/dash-page";
import { DiscordIcon } from "@/components/site/brand-icons";
import { Mail } from "@/components/site/legal";
import { Restarting } from "@/components/site/restarting";
import { LinkButton } from "@/components/ui/link-button";
import { SubmitButton } from "@/components/ui/submit-button";
import { hostConfig } from "@/lib/hosts";
import { serverEnv } from "@/server/env";
import { csrfToken } from "@/server/login";
import { CONFIRM_WORD, type DeleteOutcome } from "@/server/my-data";
import { requireLogin } from "@/server/session";

export const metadata: Metadata = { title: "Delete My Data", robots: { index: false } };

const WHY: Partial<Record<DeleteOutcome, string>> = {
  typed: `Type ${CONFIRM_WORD} in capital letters to confirm. Nothing was deleted.`,
  running: "Your data is already being deleted. Wait a few seconds.",
  reauth: "Log in with Discord again to confirm it’s you. Nothing was deleted. Then type the word once more.",
  incomplete: "Your data isn’t fully deleted yet. Try again in a few seconds.",
  paused: "Changes are paused right now. Nothing was deleted. Try again later.",
  limited: "Too many tries. Nothing was deleted this time. Try again in a minute.",
  restarting: "BunnyNexus is restarting, so this didn’t finish. Try again in a moment.",
  unknown: "No answer came back, so it may or may not have finished. Try again.",
};

export default async function DeleteData({ searchParams }: PageProps<"/account/delete">) {
  const w = await requireLogin("/account/delete");
  const login = serverEnv().login;
  const why = (await searchParams).why;
  const problem = typeof why === "string" && Object.hasOwn(WHY, why) ? WHY[why as DeleteOutcome] : null;
  return (
    <DashPage title="Delete My Data">
      {w.kind !== "in" || !login ? (
        <Restarting again />
      ) : (
        <DashPanel className="space-y-6 py-6 text-lg">
          {problem && (
            <div role="alert" className="space-y-3 rounded-lg border border-border-strong bg-surface-2 p-4">
              <p className="font-semibold">{problem}</p>
              {why === "reauth" && (
                <LinkButton href="/auth/login?next=/account/delete" size="sm" icon={<DiscordIcon />}>
                  Log in again
                </LinkButton>
              )}
            </div>
          )}
          <div>
            <h2 className="heading text-2xl">Deleted</h2>
            <ul className="mt-2 list-disc space-y-1 pl-6">
              <li>Free-game DMs and their history</li>
              <li>Old study timer data: courses, grades, GPA, sessions and semesters</li>
              <li>The record of BunnyNexus messages you saw</li>
              <li>Your logins, in every browser</li>
            </ul>
          </div>
          <div>
            <h2 className="heading text-2xl">Kept</h2>
            <ul className="mt-2 list-disc space-y-1 pl-6">
              <li>Settings of servers you manage. Your ID and name in their history become “Deleted user”</li>
              <li>Messages already sent in Discord</li>
              <li>Server logs, for up to 7 days</li>
            </ul>
          </div>
          <p>This can’t be undone. Download your data first if you want a copy.</p>
          <form method="post" action="/auth/delete-data" className="space-y-4">
            <input type="hidden" name="csrf" value={csrfToken(login.cookieKey, w.token)} />
            <label htmlFor="confirm" className="block font-semibold">
              Type {CONFIRM_WORD} to confirm
            </label>
            <input
              id="confirm"
              name="confirm"
              required
              pattern={CONFIRM_WORD}
              title={CONFIRM_WORD}
              autoComplete="off"
              autoCapitalize="characters"
              spellCheck={false}
              className="h-12 w-full rounded-md border border-border-strong bg-background px-3 text-lg"
            />
            <div className="flex flex-wrap gap-3">
              <SubmitButton variant="danger">Delete my data</SubmitButton>
              <LinkButton href="/account" variant="ghost">
                Cancel
              </LinkButton>
            </div>
          </form>
          {hostConfig().legal && (
            <p className="text-base text-muted-foreground">
              Can’t log in? Email <Mail />.
            </p>
          )}
        </DashPanel>
      )}
    </DashPage>
  );
}
