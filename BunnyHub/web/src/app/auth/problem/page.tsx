import type { Metadata } from "next";
import { DiscordIcon } from "@/components/site/brand-icons";
import { LegalNotice } from "@/components/site/legal-notice";
import { PageHead } from "@/components/site/page-head";
import { hostConfig } from "@/lib/hosts";
import { LinkButton } from "@/components/ui/link-button";

export const metadata: Metadata = { title: "Login", robots: { index: false } };

const WHY: Record<string, string> = {
  expired: "This login link expired. Log in again.",
  cancelled: "The login was cancelled.",
  busy: "Discord is busy. Try again in a few seconds.",
  restarting: "BunnyNexus is restarting. Try again in a moment.",
  ended: "Your login ended before the answer came back. Log in again to see what is stored about you.",
  off: "Logging in isn't set up on this site yet.",
};

export default async function LoginProblem({ searchParams }: PageProps<"/auth/problem">) {
  const why = (await searchParams).why;
  if (why === "deleted")
    return (
      <div className="mx-auto max-w-7xl px-4 sm:px-6">
        <PageHead title="Data deleted">Your data was deleted and you are logged out everywhere.</PageHead>
        <LinkButton href={`${hostConfig().publicUrl.origin}/#signed-out`} size="lg">
          Home
        </LinkButton>
      </div>
    );
  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="Not logged in">{WHY[typeof why === "string" ? why : ""] ?? WHY.expired}</PageHead>
      {why !== "off" && (
        <LinkButton href="/auth/login" size="lg" icon={<DiscordIcon />}>
          Log in with Discord
        </LinkButton>
      )}
      <LegalNotice login className="mt-6" />
    </div>
  );
}
