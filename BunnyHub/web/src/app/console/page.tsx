import type { Metadata } from "next";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { DealCard } from "@/components/games/deal-card";
import { CardGrid, LeavingSoon, Platform, Shelf } from "@/components/games/console-page";
import { Empty, PageHead } from "@/components/site/page-head";
import { consoleNews, countView, renderTime } from "@/server/public-data";
import { consoleView } from "@/server/views";

export const metadata: Metadata = {
  title: "Console",
  description: "PS Plus games by tier, Game Pass arrivals and departures with dates, Xbox Free Play Days, console in-game items and deals.",
};

const GRID = "mt-5 grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4";

export default async function ConsolePage({ searchParams }: PageProps<"/console">) {
  countView("/console", (await searchParams).ref);
  const news = await consoleNews();
  const now = renderTime();
  const v = news ? await consoleView(news.data) : null;
  const loading = news?.data.loading ?? false;
  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="Console">What PS Plus and Game Pass include, what you can play for a few days, and console deals. Memberships are always named.</PageHead>
      <nav aria-label="Platforms" className="-mt-2 mb-8 flex gap-4 text-lg">
        <a href="#playstation" className="underline-offset-4 hover:underline">PlayStation</a>
        <a href="#xbox" className="underline-offset-4 hover:underline">Xbox</a>
        <a href="#switch" className="underline-offset-4 hover:underline">Switch</a>
      </nav>
      {!news && <BotUnavailable what="This page" />}
      {v && (
        <>
          {v.leaving.length > 0 && <LeavingSoon games={v.leaving} />}

          <Platform id="playstation" title="PlayStation">
            {v.ps.map((t) => (
              <Shelf key={t.tier} id={`ps-${t.tier}`} title={t.heading} note={t.note}>
                <CardGrid entries={t.entries} />
              </Shelf>
            ))}
            {v.ps.length === 0 && <Empty>{loading ? "Still loading. Try again in a minute." : "This month's PS Plus games haven't been announced yet."}</Empty>}
            {v.psItems.length > 0 && (
              <Shelf id="ps-items" title="In-game items" note="Free extras for games you already have. Keys can run out.">
                <CardGrid entries={v.psItems} />
              </Shelf>
            )}
            {v.psDeals.length > 0 && (
              <Shelf id="ps-deals" title="Deals" note="PlayStation Store prices in US dollars.">
                <div className={GRID}>
                  {v.psDeals.map((d) => (
                    <DealCard key={d.deal.id} item={d} now={now} />
                  ))}
                </div>
              </Shelf>
            )}
          </Platform>

          <Platform id="xbox" title="Xbox">
            {v.freePlay && (
              <Shelf id="free-play" title={v.freePlay.heading} note={v.freePlay.note}>
                {v.freePlay.entries.length > 0 && <CardGrid entries={v.freePlay.entries} />}
                <p className="mt-4 text-sm text-muted-foreground">
                  {v.freePlay.url && (
                    <a href={v.freePlay.url} target="_blank" rel="noopener noreferrer" className="underline underline-offset-4">
                      {v.freePlay.url.includes("news.xbox.com") ? "Xbox Wire's post" : "Pure Xbox's roundup"}
                    </a>
                  )}
                  {v.freePlay.backupUrl && (
                    <>
                      {" · "}
                      <a href={v.freePlay.backupUrl} target="_blank" rel="noopener noreferrer" className="underline underline-offset-4">
                        Pure Xbox&apos;s roundup
                      </a>
                    </>
                  )}
                </p>
              </Shelf>
            )}
            {v.coming.length > 0 && (
              <Shelf id="gp-coming" title="Coming to Game Pass">
                <CardGrid entries={v.coming} />
              </Shelf>
            )}
            <Shelf id="gp-added" title="New on Game Pass">
              <CardGrid entries={v.added} />
              {v.added.length === 0 && <Empty>{loading ? "Still loading. Try again in a minute." : "The Game Pass list hasn't been read yet."}</Empty>}
            </Shelf>
            {v.xboxItems.length > 0 && (
              <Shelf id="xbox-items" title="In-game items" note="Free extras for games you already have. Keys can run out.">
                <CardGrid entries={v.xboxItems} />
              </Shelf>
            )}
            {v.xboxDeals.length > 0 && (
              <Shelf id="xbox-deals" title="Deals" note="Xbox store prices in US dollars.">
                <div className={GRID}>
                  {v.xboxDeals.map((d) => (
                    <DealCard key={d.deal.id} item={d} now={now} />
                  ))}
                </div>
              </Shelf>
            )}
          </Platform>

          <Platform id="switch" title="Switch">
            {v.switchItems.length > 0 ? <CardGrid entries={v.switchItems} /> : <Empty>Nothing here yet. Switch items appear once the owner has checked them.</Empty>}
          </Platform>
        </>
      )}
      <div className="h-16" />
    </div>
  );
}
