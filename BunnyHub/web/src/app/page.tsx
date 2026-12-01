import { ArrowRight, ExternalLink } from "lucide-react";
import Link from "next/link";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { DiscordPreview } from "@/components/games/discord-preview";
import { GameArt } from "@/components/games/game-art";
import { GameCard } from "@/components/games/game-card";
import { StoreMark } from "@/components/games/store-mark";
import { Button } from "@/components/ui/button";
import { compact, endsIn } from "@/lib/format";
import { isMediaUrl } from "@/lib/media";
import type { FreeGame } from "@/server/bot-api/schemas";
import { serverEnv } from "@/server/env";
import { countView, freeGames, renderTime, stats } from "@/server/public-data";

export default async function Home({ searchParams }: PageProps<"/">) {
  countView("/", (await searchParams).ref);
  const [free, numbers] = await Promise.all([freeGames(), stats()]);
  const env = serverEnv();
  const now = renderTime();
  const games = free?.data.games ?? [];
  const featured = games.find((g) => !g.horror && isMediaUrl(g.image)) ?? games[0];
  const rest = games.filter((g) => g !== featured).slice(0, 8);

  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <section className="grid gap-6 pt-6 lg:grid-cols-[minmax(0,1fr)_20rem]">
        {featured ? <Billboard game={featured} now={now} /> : <BotUnavailable what="Today's free games" />}
        <aside className="flex flex-col gap-5 lg:py-1">
          <div>
            <h1 className="font-cond text-[2.6rem] leading-[0.95] font-extrabold uppercase">Free games, posted to your Discord.</h1>
            <p className="mt-3 text-muted-foreground">
              BunnyNexus watches Epic, Steam, GOG, PlayStation, Xbox, mobile stores and more, and posts each free game in your server the moment it
              drops.
            </p>
          </div>
          {env.inviteUrl && (
            <div className="flex flex-col gap-2">
              <Button asChild size="lg">
                <a href={env.inviteUrl} rel="noopener noreferrer">Add to Discord</a>
              </Button>
              {env.supportUrl && (
                <a href={env.supportUrl} rel="noopener noreferrer" className="label text-center text-muted-foreground hover:text-foreground">
                  or ask in the support server
                </a>
              )}
            </div>
          )}
          {numbers && (
            <dl className="mt-auto divide-y border-y text-sm">
              <Row label="Servers" value={compact(numbers.data.servers)} />
              <Row label="Free games this month" value={String(numbers.data.month.games)} />
              <Row label="Given away this month" value={numbers.data.month.worth} />
            </dl>
          )}
        </aside>
      </section>

      {rest.length > 0 && (
        <section className="mt-14" aria-labelledby="free-now">
          <SectionHead id="free-now" title="Free right now" count={games.length} link={{ href: "/free-games", label: "All free games" }} />
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
            {rest.map((g) => (
              <GameCard key={g.id} game={g} now={now} />
            ))}
          </div>
        </section>
      )}

      {featured && (
        <section className="mt-16 grid items-center gap-10 border-t pt-12 lg:grid-cols-2" aria-labelledby="in-discord">
          <div>
            <p className="label text-primary-text">In your server</p>
            <h2 id="in-discord" className="font-cond mt-2 text-4xl leading-none font-extrabold uppercase">Posted the moment it drops</h2>
            <ul className="mt-6 space-y-4 text-muted-foreground">
              <li><b className="text-foreground">Pick the stores.</b> Epic and Steam only, everything on PC, consoles, mobile, or all of it.</li>
              <li><b className="text-foreground">Ping who wants it.</b> A role per store or section, and a role picker so members choose for themselves.</li>
              <li><b className="text-foreground">Never miss the end.</b> A reminder before a game stops being free, and ended posts are marked.</li>
            </ul>
            <p className="mt-6 text-sm text-muted-foreground">
              Set it up with <code className="rounded-sm bg-surface-2 px-1.5 py-0.5 text-foreground">/freegames setup</code>, or let Set Up Everything
              make the channels and roles for you.
            </p>
          </div>
          <DiscordPreview game={featured} now={now} />
        </section>
      )}
    </div>
  );
}

function Row({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex items-baseline justify-between gap-4 py-2.5">
      <dt className="text-muted-foreground">{label}</dt>
      <dd className="font-cond text-2xl font-bold">{value}</dd>
    </div>
  );
}

function SectionHead({ id, title, count, link }: { id: string; title: string; count?: number; link?: { href: string; label: string } }) {
  return (
    <div className="mb-4 flex items-end justify-between gap-4 border-b pb-2">
      <h2 id={id} className="font-cond text-2xl font-extrabold uppercase">
        {title}
        {count !== undefined && <span className="ml-2 text-muted-foreground">{count}</span>}
      </h2>
      {link && (
        <Link href={link.href} className="label inline-flex shrink-0 items-center gap-1 text-primary-text hover:underline">
          {link.label} <ArrowRight className="size-4" />
        </Link>
      )}
    </div>
  );
}

/** The featured free game, as a store's front-page banner: art first, the facts on it. */
function Billboard({ game, now }: { game: FreeGame; now: number }) {
  const ends = endsIn(game.endsAt, game.endEstimated, now);
  return (
    <article className="group relative overflow-hidden rounded-lg border bg-surface-2 text-white">
      <GameArt title={game.title} image={game.image} horror={game.horror} priority sizes="(min-width: 1280px) 880px, 100vw" className="aspect-[4/5] sm:aspect-[16/9]" />
      <div className="pointer-events-none absolute inset-0 bg-gradient-to-t from-black/90 via-black/35 to-transparent" aria-hidden />
      <div className="absolute inset-x-0 bottom-0 flex flex-col gap-3 p-5 sm:flex-row sm:items-end sm:justify-between sm:p-7">
        <div className="min-w-0">
          <p className="label flex items-center gap-2 text-white/80">
            <span className="rounded-sm bg-primary px-1.5 py-0.5 text-primary-foreground">Free now</span>
            <StoreMark name={game.store.name} emoji={game.store.emoji} size={14} />
          </p>
          <h2 className="font-cond mt-2 text-4xl leading-[0.95] font-extrabold uppercase text-balance sm:text-5xl lg:text-6xl">{game.title}</h2>
          <p className="mt-2 text-sm text-white/80">
            {game.worth && <s className="mr-2">{game.worth}</s>}
            {ends.text}
          </p>
        </div>
        {game.claimUrl && (
          <Button asChild size="lg" className="shrink-0">
            <a href={game.claimUrl} rel="noopener noreferrer nofollow" target="_blank" aria-label={`Claim ${game.title} on ${game.store.name} (opens the store)`}>
              Claim free <ExternalLink />
            </a>
          </Button>
        )}
      </div>
    </article>
  );
}
