import type { Metadata } from "next";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { CommandList } from "@/components/site/command-list";
import { PageHead } from "@/components/site/page-head";
import { commands, countView } from "@/server/public-data";

export const metadata: Metadata = { title: "Commands", description: "Every BunnyNexus slash command and what it does." };

export default async function CommandsPage({ searchParams }: PageProps<"/commands">) {
  countView("/commands", (await searchParams).ref);
  const list = await commands();
  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="Commands">Type these in any channel BunnyNexus can see.</PageHead>
      {list ? <CommandList commands={list.data.commands} /> : <BotUnavailable what="The commands list" />}
    </div>
  );
}
