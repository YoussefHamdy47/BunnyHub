import type { Metadata } from "next";
import { Overview } from "@/components/settings/overview";
import { SetupCard } from "@/components/settings/setup-card";
import { nothingSetUp } from "@/lib/settings";
import { serverPage } from "@/server/server-page";

export const metadata: Metadata = { title: "Overview", robots: { index: false } };

export default function Page({ params }: PageProps<"/dashboard/[guildId]">) {
  return serverPage(params, "", (guild) => (
    <>
      {nothingSetUp(guild) && <SetupCard title="Set Up Everything" />}
      <Overview guild={guild} now={Date.now()} />
    </>
  ));
}
