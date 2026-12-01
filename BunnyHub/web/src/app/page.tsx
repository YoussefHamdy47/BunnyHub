import { ArrowRight } from "lucide-react";
import Link from "next/link";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { DiscordPreview } from "@/components/games/discord-preview";
import { FeaturedCarousel, type Featured } from "@/components/games/featured-carousel";
import { GameCard } from "@/components/games/game-card";
import { Button } from "@/components/ui/button";
import { compact, endsIn } from "@/lib/format";
import { isMediaUrl } from "@/lib/media";
import type { FreeGame } from "@/server/bot-api/schemas";
import { serverEnv } from "@/server/env";
import { countView, freeGames, renderTime, stats } from "@/server/public-data";

const FEATURED = 5;

function featured(g: FreeGame, now: number): Featured {
  return {
    id: g.id,
    title: g.title,
    image: g.image,
    horror: g.horror,
    store: { name: g.store.name, emoji: g.store.emoji },
    worth: g.worth,
    ends: endsIn(g.endsAt, g.endEstimated, now).text,
    genres: g.genres,
    claimUrl: g.claimUrl,
  };
}

export default async function Home({ searchParams }: PageProps<"/">) {
  countView("/", (await searchParams).ref);
  const [free, numbers] = await Promise.all([freeGames(), stats()]);
  const env = serverEnv();
  const now = renderTime();
  const games = free?.data.games ?? [];
  // Games with art make the banner; the rest are in the grid below anyway.
  const front = [...games.filter((g) => isMediaUrl(g.image) && !g.horror), ...games.filter((g) => !isMediaUrl(g.image) || g.horror)]
    .slice(0, FEATURED)
    .map((g) => featured(g, now));

  return (
    <>
      <section className="relative isolate">
        <div className="mx-auto max-w-7xl px-4 pt-10 sm:px-6 md:pt-14">
          <div className="mb-8 flex flex-col gap-6 md:flex-row md:items-end md:justify-between">
            <div className="max-w-2xl">
              <h1 className="font-cond text-[2.75rem] leading-[0.9] font-extrabold uppercase sm:text-6xl">
                Every free game,
                <br />
                <span className="text-primary-text">in your Discord.</span>
              </h1>
              <p className="mt-4 max-w-lg text-lg text-muted-foreground">
                BunnyNexus watches Epic, Steam, GOG, PlayStation, Xbox and the mobile stores, and posts each free game to your server the moment it
                drops.
              </p>
            </div>
            <div className="grid shrink-0 gap-2 sm:flex sm:flex-wrap">
              {env.inviteUrl && (
                <Button asChild size="lg">
                  <a href={env.inviteUrl} rel="noopener noreferrer">Add to Discord</a>
                </Button>
              )}
              <Button asChild size="lg" variant="secondary" className="bg-background/40 backdrop-blur-sm">
                <Link href="/free-games">Browse free games</Link>
              </Button>
            </div>
          </div>
          {front.length > 0 ? <FeaturedCarousel items={front} /> : !free && <BotUnavailable what="Today's free games" />}
          {numbers && (
            <dl className="mt-8 grid grid-cols-3 divide-x border-y">
              <Stat label="Servers" value={compact(numbers.data.servers)} />
              <Stat label="Free games this month" value={String(numbers.data.month.games)} />
              <Stat label="Given away this month" value={numbers.data.month.worth} />
            </dl>
          )}
        </div>
      </section>

      <div className="mx-auto max-w-7xl px-4 sm:px-6">
        {games.length > 0 && (
          <section className="mt-16" aria-labelledby="free-now">
            <div className="mb-5 flex items-end justify-between gap-4">
              <h2 id="free-now" className="font-cond text-3xl font-extrabold uppercase">
                Free right now <span className="text-muted-foreground">{games.length}</span>
              </h2>
              <Link href="/free-games" className="label inline-flex shrink-0 items-center gap-1 text-primary-text hover:underline">
                Filter and sort <ArrowRight className="size-4" />
              </Link>
            </div>
            <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
              {games.slice(0, 8).map((g) => (
                <GameCard key={g.id} game={g} now={now} />
              ))}
            </div>
          </section>
        )}

        {games[0] && (
          <section className="mt-24 grid gap-12 lg:grid-cols-[1fr_1.05fr] lg:items-center" aria-labelledby="in-discord">
            <div>
              <p className="label text-primary-text">In your server</p>
              <h2 id="in-discord" className="font-cond mt-2 text-4xl leading-[0.95] font-extrabold uppercase sm:text-5xl">
                Lands in your channel
                <br />
                like this.
              </h2>
              <dl className="mt-8 border-b">
                <Feature term="Pick the stores">Epic and Steam only, everything on PC, consoles, mobile, or all of it, each in its own channel if you like.</Feature>
                <Feature term="Ping who wants it">A role per store or section, and a role picker so members opt in themselves.</Feature>
                <Feature term="Never miss the end">A reminder before a game stops being free. Ended posts are marked, not left lying.</Feature>
                <Feature term="One-click setup">
                  <code className="rounded-sm bg-surface-2 px-1.5 py-0.5 text-[0.85em] text-foreground">/freegames setup</code>, or Set Up Everything makes
                  the channels and roles for you.
                </Feature>
              </dl>
            </div>
            <DiscordPreview game={games.find((g) => isMediaUrl(g.image) && !g.horror) ?? games[0]} now={now} />
          </section>
        )}
      </div>
    </>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div className="px-3 py-4 first:pl-0 sm:px-6">
      <dt className="label text-[0.7rem] text-muted-foreground sm:text-[0.8125rem]">{label}</dt>
      <dd className="font-cond mt-1 text-3xl font-extrabold sm:text-5xl">{value}</dd>
    </div>
  );
}

function Feature({ term, children }: { term: string; children: React.ReactNode }) {
  return (
    <div className="grid gap-1 border-t py-4 sm:grid-cols-[11rem_1fr] sm:gap-6">
      <dt className="label pt-0.5">{term}</dt>
      <dd className="text-muted-foreground">{children}</dd>
    </div>
  );
}
