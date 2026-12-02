import type { Metadata } from "next";
import { DiscordIcon } from "@/components/site/brand-icons";
import { PageHead } from "@/components/site/page-head";
import { LinkButton } from "@/components/ui/link-button";

export const metadata: Metadata = { title: "Login", robots: { index: false } };

const WHY: Record<string, string> = {
  expired: "This login link expired. Log in again.",
  cancelled: "The login was cancelled.",
  busy: "Discord is busy. Try again in a few seconds.",
  restarting: "BunnyNexus is restarting. Try again in a moment.",
  off: "Logging in isn't set up on this site yet.",
};

export default async function LoginProblem({ searchParams }: PageProps<"/auth/problem">) {
  const why = (await searchParams).why;
  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="Not logged in">{WHY[typeof why === "string" ? why : ""] ?? WHY.expired}</PageHead>
      {why !== "off" && (
        <LinkButton href="/auth/login" size="lg" icon={<DiscordIcon />}>
          Log in with Discord
        </LinkButton>
      )}
    </div>
  );
}
