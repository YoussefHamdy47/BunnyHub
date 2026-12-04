import { ArrowLeft, BellRing, Clock } from "lucide-react";
import type { Metadata } from "next";
import { headers } from "next/headers";
import Link from "next/link";
import { notFound, permanentRedirect } from "next/navigation";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { CopyLink } from "@/components/games/copy-link";
import { GameArt } from "@/components/games/game-art";
import { GameCard } from "@/components/games/game-card";
import { LocalTime } from "@/components/games/local-time";
import { StoreIcon } from "@/components/games/store-icon";
import { StoreMark } from "@/components/games/store-mark";
import { LinkButton } from "@/components/ui/link-button";
import { accessLabel, blurReason, isMature, kindLabel, oneCardPerGame, pageId, pagePath, storeRel } from "@/lib/free-game";
import { previewMeta, structuredData } from "@/lib/free-game-meta";
import { endsIn } from "@/lib/format";
import { hostConfig } from "@/lib/hosts";
import { cn } from "@/lib/utils";
import type { FreeGame, FreePage } from "@/server/bot-api/schemas";
import { countView, freeGames, freePage, renderTime, sharpArt } from "@/server/public-data";
import { withArt } from "@/server/views";

type Props = PageProps<"/free-games/[slug]">;

/** The page's game, or why there is none. Cached for a minute like the list, so metadata and page cost one call. */
async function load(param: string): Promise<{ id: string; page: FreePage } | "not-found" | "unavailable"> {
  const id = pageId(param);
  if (!id) return "not-found";
  const read = await freePage(id);
  if (!read) return "unavailable";
  return read.data.found ? { id, page: read.data.page } : "not-found";
}

export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const got = await load((await params).slug);
  if (got === "not-found") return { title: "Not found" };
  if (got === "unavailable") return { title: "Free game" };
  return previewMeta(got.page, hostConfig().publicUrl);
}

export default async function FreeGamePage({ params, searchParams }: Props) {
  const param = (await params).slug;
  const got = await load(param);
  if (got === "not-found") notFound();
  if (got === "unavailable")
    return (
      <div className="mx-auto max-w-7xl px-4 pt-26 sm:px-6 md:pt-30">
        <BotUnavailable what="This game" />
      </div>
    );
  const { id, page } = got;
  // The ID decides the game; any other name (an old one, a typo) moves to the current address.
  if (param !== `${id}-${page.slug}`) permanentRedirect(pagePath(page.game, page.slug)!);
  countView(`/free-games/${id}`, (await searchParams).ref);

  const now = renderTime();
  const g = page.game;
  const ended = page.status === "ended";
  const [art, otherArt, later] = await Promise.all([sharpArt([g.image, ...g.art], 720), withArt(page.others), ended ? freeNow(g) : Promise.resolve([])]);
  const label = accessLabel(g);
  const ends = endsIn(g.endsAt, g.endEstimated, now);
  const mature = isMature(g);
  const about = g.mature?.level === "adult" ? null : g.description || page.details?.shortDescription || null;
  const reviews = g.rating
    ? `${g.rating.percent}% of ${g.rating.reviews.toLocaleString("en-US")} Steam reviews are positive (${g.rating.label})`
    : page.details?.reviews
      ? `${page.details.reviews.percent}% of ${page.details.reviews.count.toLocaleString("en-US")} player reviews are positive${page.details.reviews.summary ? ` (${page.details.reviews.summary})` : ""}`
      : null;
  const { publicUrl, dashboardUrl } = hostConfig();
  const canonical = new URL(pagePath(g, page.slug)!, publicUrl).href;
  const nonce = (await headers()).get("x-nonce") ?? undefined;
  const data = structuredData(page, canonical);

  return (
    <div className="mx-auto max-w-5xl px-4 pt-24 pb-6 sm:px-6 md:pt-28">
      {data && (
        <script type="application/ld+json" nonce={nonce}>
          {data}
        </script>
      )}
      <Link href="/free-games" className="inline-flex items-center gap-1.5 text-sm text-muted-foreground hover:text-foreground">
        <ArrowLeft className="size-4" aria-hidden /> All free games
      </Link>

      <article className="mt-4 grid gap-8 md:grid-cols-[minmax(0,1.15fr)_minmax(0,1fr)]">
        <div className="min-w-0">
          <GameArt title={g.title} art={art} horror={g.horror} blur={blurReason(g)} whole priority sizes="(min-width: 768px) 560px, 100vw" className="aspect-[16/9] rounded-lg" />
        </div>
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-2 text-sm">
            <StoreMark name={g.store.name} emoji={g.store.emoji} size={16} className="font-semibold" />
            <Tag>{kindLabel(page.kind)}</Tag>
            {mature && <Tag>Mature</Tag>}
          </div>
          <h1 className="heading mt-3 text-4xl break-words sm:text-5xl">{g.title}</h1>

          {/* Not free any more once ended: no price and no label. */}
          {!ended && (
            <p className="mt-4 leading-none">
              {label.free && g.worth && <s className="mr-2 text-lg text-muted-foreground">{g.worth}</s>}
              <span className={cn("heading", label.free ? "text-4xl text-primary-text" : "text-3xl")}>
                {label.free && g.worth ? <span className="sr-only">now </span> : null}
                {label.text}
              </span>
            </p>
          )}

          {ended ? (
            <p className="mt-4 text-lg font-semibold">
              {page.endedAt ? (
                <>
                  Ended on <LocalTime iso={page.endedAt} day />
                </>
              ) : (
                "Ended"
              )}
            </p>
          ) : (
            <div className="mt-4 space-y-1">
              <p className={cn("inline-flex items-center gap-1.5 text-lg font-semibold", ends.soon && "text-primary-text")}>
                <Clock className="size-4" aria-hidden />
                {ends.text}
              </p>
              {g.endsAt && (
                <p className="text-muted-foreground">
                  {g.endEstimated ? "About " : "Until "}
                  <LocalTime iso={g.endsAt} />
                </p>
              )}
            </div>
          )}

          {(g.platforms || reviews) && (
            <dl className="mt-5 space-y-2 text-sm">
              {g.platforms && <Fact name="Platforms">{g.platforms}</Fact>}
              {reviews && <Fact name="Player reviews">{reviews}</Fact>}
            </dl>
          )}
          {about && <p className="mt-5 max-w-prose text-muted-foreground">{about}</p>}

          <div className="mt-6 flex flex-wrap items-start gap-3">
            {!ended && g.claimUrl && (
              <div className="flex flex-col gap-1">
                <LinkButton
                  href={g.claimUrl}
                  newTab
                  size="lg"
                  rel={storeRel(g.claimSponsored)}
                  icon={<StoreIcon emoji={g.store.emoji} size={22} />}
                  label={`Claim ${g.title} on ${g.store.name} (opens the store${g.claimSponsored ? ", affiliate link" : ""})`}
                >
                  {g.keyGiveaway ? "Get key" : "Claim"}
                </LinkButton>
                {g.claimSponsored && <span className="text-xs text-muted-foreground">Affiliate link: BunnyNexus may earn a commission.</span>}
              </div>
            )}
            <LinkButton href={`${dashboardUrl.origin}/account/alerts`} variant="secondary" icon={<BellRing className="size-4" aria-hidden />}>
              Get these in a DM
            </LinkButton>
            <CopyLink url={canonical} />
          </div>
        </div>
      </article>

      {otherArt.length > 0 && (
        <section aria-labelledby="others" className="mt-12">
          <h2 id="others" className="heading mb-4 text-3xl">
            Also free in other stores
          </h2>
          <ul className="divide-y rounded-lg border bg-surface">
            {otherArt.map(({ game: o }) => (
              <OtherStore key={o.id} game={o} />
            ))}
          </ul>
        </section>
      )}

      {ended && later.length > 0 && (
        <section aria-labelledby="now" className="mt-12">
          <h2 id="now" className="heading mb-4 text-3xl">
            Free right now
          </h2>
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {later.map((c) => (
              <GameCard key={c.game.id} item={c} now={now} />
            ))}
          </div>
        </section>
      )}
    </div>
  );
}

/** Other games free now, for an ended page: the bot's own order, one card per game, none blurred, never this game again. */
async function freeNow(ended: FreeGame) {
  const list = await freeGames();
  const cards = oneCardPerGame((list?.data.games ?? []).filter((x) => x.id !== ended.id && !x.mature && x.claimUrl)).slice(0, 3);
  const art = await withArt(cards.map((c) => c.game));
  return art.map((a, i) => ({ ...a, also: cards[i]!.also }));
}

function OtherStore({ game: o }: { game: FreeGame }) {
  const label = accessLabel(o);
  const path = pagePath(o);
  return (
    <li className="flex flex-wrap items-center justify-between gap-3 p-4">
      <div className="min-w-0">
        <StoreMark name={o.store.name} emoji={o.store.emoji} size={16} className="font-semibold" />
        <p className="mt-1 text-sm text-muted-foreground">
          <span className={cn(label.free && "font-semibold text-primary-text")}>{label.text}</span>
          {label.free && o.worth && <s className="ml-2">{o.worth}</s>}
          {path && (
            <Link href={path} prefetch={false} className="ml-3 underline underline-offset-2 hover:text-foreground">
              Details<span className="sr-only"> for {o.title} on {o.store.name}</span>
            </Link>
          )}
        </p>
      </div>
      {o.claimUrl && (
        <div className="flex flex-col items-end gap-1">
          <LinkButton
            href={o.claimUrl}
            newTab
            rel={storeRel(o.claimSponsored)}
            icon={<StoreIcon emoji={o.store.emoji} />}
            label={`Claim ${o.title} on ${o.store.name} (opens the store${o.claimSponsored ? ", affiliate link" : ""})`}
          >
            {o.keyGiveaway ? "Get key" : "Claim"}
          </LinkButton>
          {o.claimSponsored && <span className="text-xs text-muted-foreground">Affiliate link</span>}
        </div>
      )}
    </li>
  );
}

function Tag({ children }: { children: React.ReactNode }) {
  return <span className="font-cond rounded-sm border px-1.5 py-0.5 text-sm leading-none font-semibold text-muted-foreground">{children}</span>;
}

function Fact({ name, children }: { name: string; children: React.ReactNode }) {
  return (
    <div className="flex gap-2">
      <dt className="w-28 shrink-0 text-muted-foreground">{name}</dt>
      <dd className="min-w-0 break-words">{children}</dd>
    </div>
  );
}
