import { ArrowRight } from "lucide-react";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { IncludedCard } from "@/components/games/console-cards";
import { DiscordPreview } from "@/components/games/discord-preview";
import { GameCard } from "@/components/games/game-card";
import { Hero } from "@/components/games/hero";
import { Ticker } from "@/components/games/ticker";
import { FadeIn } from "@/components/site/fade-in";
import { compact } from "@/lib/format";
import { serverEnv } from "@/server/env";
import { consoleNews, countView, deals, freeGames, renderTime, sharpArt, stats } from "@/server/public-data";
import { claimDates, exampleReference, gamePassGames, heroes, psPlusGames, ticks, withArt } from "@/server/views";

export default async function Home({ searchParams }: PageProps<"/">) {
  countView("/", (await searchParams).ref);
  const [free, dealList, news, numbers] = await Promise.all([freeGames(), deals(), consoleNews(), stats()]);
  const env = serverEnv();
  const now = renderTime();
  const games = free?.data.games ?? [];
  const shown = games.slice(0, 8);
  const [front, cards, ps, gp] = await Promise.all([heroes(games, now), withArt(shown), news ? psPlusGames(news.data) : [], news ? gamePassGames(news.data) : []]);
  const tape = ticks(dealList?.data.deals ?? []);
  // The example post: a game that is plainly free, never a mature one.
  const plain = games.filter((g) => g.access.kind === "free" && !g.mature);
  const posted = plain.find((g) => g.popularity !== null) ?? plain[0];
  const postArt = posted ? await sharpArt([posted.image], 566) : null;
  const dates = news?.data.psPlus ? claimDates(news.data.psPlus) : null;

  return (
    <>
      <h1 className="sr-only">BunnyNexus: free games, deals, PS Plus and Game Pass, posted to Discord</h1>
      {/* Under the header, and it stays there: the header never covers it. */}
      {tape.length > 0 && (
        <div className="sticky top-16 z-30 mt-16">
          <Ticker items={tape} />
        </div>
      )}
      {front.length > 0 ? (
        <Hero items={front} underTicker={tape.length > 0} />
      ) : (
        <div className="mx-auto max-w-7xl px-4 pt-10 sm:px-6">{!free && <BotUnavailable what="Today's free games" />}</div>
      )}

      <div className="mx-auto max-w-7xl px-4 sm:px-6">
        {cards.length > 0 && (
          <div className="mt-10">
            <section aria-labelledby="free">
              <SectionHead id="free" title="Free games" href="/free-games" more={`All ${games.length}`} />
              <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
                {cards.map((c) => (
                  <GameCard key={c.game.id} item={c} now={now} />
                ))}
              </div>
            </section>
          </div>
        )}

        {(ps.length > 0 || gp.length > 0) && (
          <FadeIn className="mt-20">
            <section aria-labelledby="subscriptions">
              <SectionHead id="subscriptions" title="PS Plus and Game Pass" href="/game-pass-ps-plus" more="See all" />
              <p className="-mt-2 mb-5 text-muted-foreground">
                {[ps.length > 0 && `PS Plus, ${news!.data.psPlus!.month}${dates ? `: claim ${dates}` : ""}`, gp.length > 0 && "Game Pass: added in the last 30 days"].filter(Boolean).join(" · ")}
              </p>
              <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
                {[...ps.slice(0, 4), ...gp.slice(0, 8 - Math.min(4, ps.length))].map((i) => (
                  <IncludedCard key={`${i.service}-${i.id}`} item={i} />
                ))}
              </div>
            </section>
          </FadeIn>
        )}

        <div className="mt-20 grid items-start gap-12 lg:grid-cols-[minmax(0,44rem)_minmax(0,1fr)]">
          {posted && (
            <FadeIn>
              <section aria-labelledby="post">
                <h2 id="post" className="heading mb-5 text-3xl">
                  A post in Discord
                </h2>
                <DiscordPreview game={posted} art={postArt} now={now} reference={exampleReference(posted)} inviteUrl={env.inviteUrl} supportUrl={env.supportUrl} />
              </section>
            </FadeIn>
          )}
          {numbers && (
            <FadeIn className="lg:sticky lg:top-24">
              <section aria-labelledby="numbers">
                <h2 id="numbers" className="heading mb-5 text-3xl">
                  BunnyNexus now
                </h2>
                <dl className="grid grid-cols-2 gap-px overflow-hidden rounded-lg border bg-border">
                  <Stat label="Servers" value={compact(numbers.data.servers)} />
                  <Stat label="Members reached" value={compact(numbers.data.members)} />
                  <Stat label="Free games this month" value={compact(numbers.data.month.games)} />
                  <Stat label="Value this month" value={numbers.data.month.worth} />
                </dl>
              </section>
            </FadeIn>
          )}
        </div>
      </div>
    </>
  );
}

function SectionHead({ id, title, href, more }: { id: string; title: string; href: string; more: string }) {
  return (
    <div className="mb-5 flex items-end justify-between gap-4">
      <h2 id={id} className="heading text-3xl">
        {title}
      </h2>
      <a href={href} className="group/more inline-flex shrink-0 items-center gap-1 font-medium text-primary-text">
        {more}
        <span className="sr-only"> {title}</span>
        <ArrowRight className="size-4 transition-transform group-hover/more:translate-x-0.5" aria-hidden />
      </a>
    </div>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex flex-col-reverse justify-end bg-background px-5 py-7">
      <dt className="mt-1 text-sm text-muted-foreground">{label}</dt>
      <dd className="heading text-4xl sm:text-5xl">{value}</dd>
    </div>
  );
}
