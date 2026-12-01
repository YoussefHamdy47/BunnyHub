import { ArrowRight, BellRing, Clock, ExternalLink, Plus, Settings2 } from "lucide-react";
import Link from "next/link";
import { BotUnavailable } from "@/components/games/bot-unavailable";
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
  const strip = games.filter((g) => g !== featured).slice(0, 4);

  return (
    <>
      <section className="mx-auto grid max-w-6xl items-center gap-10 px-4 pt-12 pb-16 sm:px-6 md:pt-20 lg:grid-cols-[1.05fr_1fr] lg:gap-14">
        <div>
          <p className="mb-5 inline-flex items-center gap-2 rounded-full border bg-surface px-3 py-1 text-xs font-semibold text-muted-foreground">
            <span className="size-1.5 rounded-full bg-primary" aria-hidden />
            A Discord bot for free games and deals
          </p>
          <h1 className="font-display-wide text-display text-balance">
            Never miss a <span className="text-primary-text">free game</span> again.
          </h1>
          <p className="mt-6 max-w-xl text-lg text-pretty text-muted-foreground">
            BunnyNexus posts every free game from Epic, Steam, GOG, PlayStation, Xbox and more to your server the moment it drops, pings the
            people who want it, and reminds them before it ends.
          </p>
          <div className="mt-8 flex flex-wrap gap-3">
            {env.inviteUrl && (
              <Button asChild size="lg">
                <a href={env.inviteUrl} rel="noopener noreferrer">
                  <Plus /> Add to Discord
                </a>
              </Button>
            )}
            <Button asChild size="lg" variant="secondary">
              <Link href="/free-games">
                See free games <ArrowRight />
              </Link>
            </Button>
          </div>
          {numbers && (
            <dl className="mt-10 grid max-w-lg grid-cols-3 gap-4 border-t pt-6">
              <Stat label="Discord servers" value={compact(numbers.data.servers)} />
              <Stat label="Free games this month" value={String(numbers.data.month.games)} />
              <Stat label="Given away this month" value={numbers.data.month.worth} />
            </dl>
          )}
        </div>
        {featured ? <Featured game={featured} now={now} /> : !free && <BotUnavailable what="Today's free games" />}
      </section>

      {strip.length > 0 && (
        <section className="mx-auto max-w-6xl px-4 sm:px-6" aria-labelledby="free-now">
          <div className="mb-5 flex items-end justify-between gap-4">
            <div>
              <h2 id="free-now" className="font-display text-title">Free right now</h2>
              <p className="mt-1 text-sm text-muted-foreground">{games.length} games you can keep forever, today.</p>
            </div>
            <Link href="/free-games" className="inline-flex shrink-0 items-center gap-1 text-sm font-semibold text-primary-text hover:underline">
              See all <ArrowRight className="size-4" />
            </Link>
          </div>
          <div className="scroll-row -mx-4 flex snap-x snap-mandatory scroll-px-4 gap-4 overflow-x-auto px-4 pb-2 sm:mx-0 sm:grid sm:grid-cols-2 sm:overflow-visible sm:px-0 lg:grid-cols-4">
            {strip.map((g) => (
              <GameCard key={g.id} game={g} now={now} className="w-[78%] shrink-0 snap-start sm:w-auto" />
            ))}
          </div>
        </section>
      )}

      <section className="mx-auto mt-24 max-w-6xl px-4 sm:px-6" aria-labelledby="how">
        <h2 id="how" className="font-display text-title">Set up in a minute</h2>
        <ol className="mt-8 grid gap-4 md:grid-cols-3">
          <Step n="01" icon={<Plus />} title="Add BunnyNexus" text="Invite the bot to your server. It only needs to post and ping in the channels you pick." />
          <Step n="02" icon={<Settings2 />} title="Pick what you want" text="Run /freegames setup, or press Set Up Everything to get channels, ping roles and a deals board in one go." />
          <Step n="03" icon={<BellRing />} title="Games arrive" text="Each free game lands with its art, worth and a Claim button, and a reminder before it ends." />
        </ol>
      </section>

      {env.inviteUrl && (
        <section className="mx-auto mt-24 max-w-6xl px-4 sm:px-6">
          <div className="relative overflow-hidden rounded-xl border bg-surface p-8 shadow-card sm:p-12">
            <div className="absolute inset-y-0 left-0 w-1.5 bg-primary" aria-hidden />
            <div className="flex flex-col gap-6 md:flex-row md:items-center md:justify-between">
              <div>
                <h2 className="font-display text-title text-balance">Bring free games to your server.</h2>
                <p className="mt-2 text-muted-foreground">Free to use. Open source. No paywalls on the alerts.</p>
              </div>
              <div className="flex flex-wrap gap-3">
                <Button asChild size="lg">
                  <a href={env.inviteUrl} rel="noopener noreferrer">
                    <Plus /> Add to Discord
                  </a>
                </Button>
                {env.supportUrl && (
                  <Button asChild size="lg" variant="secondary">
                    <a href={env.supportUrl} rel="noopener noreferrer">Support server</a>
                  </Button>
                )}
              </div>
            </div>
          </div>
        </section>
      )}
    </>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div>
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="font-display mt-1 text-2xl sm:text-3xl">{value}</dd>
    </div>
  );
}

function Step({ n, icon, title, text }: { n: string; icon: React.ReactNode; title: string; text: string }) {
  return (
    <li className="rounded-lg border bg-surface p-6 shadow-card">
      <div className="flex items-center justify-between">
        <span className="font-display-wide text-3xl text-primary-text">{n}</span>
        <span className="flex size-10 items-center justify-center rounded-md bg-primary-soft text-primary-text [&_svg]:size-5" aria-hidden>
          {icon}
        </span>
      </div>
      <h3 className="mt-6 text-lg font-bold">{title}</h3>
      <p className="mt-2 text-sm text-muted-foreground">{text}</p>
    </li>
  );
}

/** The hero's big card: the first live free game with art. */
function Featured({ game, now }: { game: FreeGame; now: number }) {
  const ends = endsIn(game.endsAt, game.endEstimated, now);
  return (
    <article className="relative overflow-hidden rounded-xl border bg-surface shadow-lift">
      <GameArt title={game.title} image={game.image} horror={game.horror} priority sizes="(min-width: 1024px) 560px, 100vw" className="aspect-[16/10]" />
      <div className="p-5 sm:p-6">
        <div className="flex items-center justify-between gap-3 text-xs font-semibold text-muted-foreground">
          <StoreMark name={game.store.name} emoji={game.store.emoji} />
          <span className="rounded-sm bg-primary px-2 py-0.5 text-[0.7rem] font-bold tracking-wider text-primary-foreground uppercase">Free now</span>
        </div>
        <h2 className="font-display mt-3 text-2xl leading-tight sm:text-3xl">{game.title}</h2>
        <div className="mt-5 flex flex-wrap items-end justify-between gap-4">
          <div>
            <div className="flex items-baseline gap-2">
              <span className="font-display text-3xl text-primary-text">Free</span>
              {game.worth && <s className="text-muted-foreground">{game.worth}</s>}
            </div>
            <p className="mt-1 flex items-center gap-1.5 text-sm text-muted-foreground">
              <Clock className="size-4" aria-hidden /> {ends.text}
            </p>
          </div>
          {game.claimUrl && (
            <Button asChild size="lg">
              <a href={game.claimUrl} rel="noopener noreferrer nofollow" target="_blank" aria-label={`Claim ${game.title} on ${game.store.name} (opens the store)`}>
                Claim <ExternalLink />
              </a>
            </Button>
          )}
        </div>
      </div>
    </article>
  );
}
