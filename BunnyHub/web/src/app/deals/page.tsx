import type { Metadata } from "next";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { DealsBrowser } from "@/components/games/browser";
import { Empty, PageHead } from "@/components/site/page-head";
import { ago } from "@/lib/format";
import { countView, deals, renderTime } from "@/server/public-data";
import { dealsWithArt } from "@/server/views";

export const metadata: Metadata = {
  title: "Game deals",
  description: "Well-reviewed games on sale at Steam, GOG, PlayStation, Xbox and Nintendo, in US dollars.",
};

export default async function DealsPage({ searchParams }: PageProps<"/deals">) {
  countView("/deals", (await searchParams).ref);
  const list = await deals();
  const now = renderTime();
  const items = await dealsWithArt(list?.data.deals ?? []);
  const updatedAt = list?.data.updatedAt ? Date.parse(list.data.updatedAt) : null;
  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="Deals">{items.length > 0 && `${items.length} games, prices in US dollars${updatedAt ? `, checked ${ago(updatedAt, now)}` : ""}`}</PageHead>
      {!list && <BotUnavailable what="The deals list" />}
      {list && items.length === 0 && <Empty>{list.data.loading ? "The first check of the stores is still running. Try again in a minute." : "No deals right now. Check back soon."}</Empty>}
      {items.length > 0 && <DealsBrowser items={items} now={now} />}
    </div>
  );
}
