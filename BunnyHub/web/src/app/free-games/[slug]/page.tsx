import { ArrowLeft, BellRing, Clock, ExternalLink, History } from "lucide-react";
import type { Metadata } from "next";
import { headers } from "next/headers";
import Link from "next/link";
import { notFound, permanentRedirect } from "next/navigation";
import { BotUnavailable } from "@/components/games/bot-unavailable";
import { CopyLink } from "@/components/games/copy-link";
import { GameArt } from "@/components/games/game-art";
import { GameCard } from "@/components/games/game-card";
import { GameMedia } from "@/components/games/game-media";
import { GameTint } from "@/components/games/game-tint";
import { LocalTime } from "@/components/games/local-time";
import { StoreIcon } from "@/components/games/store-icon";
import { StoreMark } from "@/components/games/store-mark";
import { Img } from "@/components/ui/img";
import { LinkButton } from "@/components/ui/link-button";
import { alertType } from "@/lib/alerts";
import { accessLabel,blurReason, isMature, kindLabel, oneCardPerGame, pageId, pagePath, storeRel, utcDay } from "@/lib/free-game";
import { previewMeta, structuredData } from "@/lib/free-game-meta";
import { endsIn } from "@/lib/format";
import { hostConfig } from "@/lib/hosts";
import { cn } from "@/lib/utils";
import type { FreeGame, FreePage, GameDetails } from "@/server/bot-api/schemas";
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
  const adult = g.mature?.level === "adult";
  const blur = blurReason(g);
  // Adult-only games show no description and no media; mature ones keep theirs behind a "Show".
  const d = adult ? null : page.details;
  const lead = adult ? null : g.description || d?.shortDescription || null;
  const about = (d?.about ?? []).filter((p) => p !== lead);
  const review = reviewOf(g, d);
  const top = topFacts(d);
  const facts = factsOf(g, d);
  const hasMedia = !!d && (d.screenshots.length > 0 || !!d.trailer?.mp4 || !!d.trailer?.webm || !!d.trailer?.hls);
  const { publicUrl, dashboardUrl } = hostConfig();
  const path = pagePath(g, page.slug)!;
  const canonical = new URL(path, publicUrl).href;
  // My Alerts opens with this game's type picked and a way back here; nothing is saved until Turn On.
  const alerts = new URL("/account/alerts", dashboardUrl.origin);
  if (alertType(g.section)) alerts.searchParams.set("type", g.section);
  alerts.searchParams.set("back", path);
  const nonce = (await headers()).get("x-nonce") ?? undefined;
  const data = structuredData(page, canonical);

  return (
    <GameTint art={art?.url ?? null} className="relative isolate">
      {data && (
        <script type="application/ld+json" nonce={nonce}>
          {data}
        </script>
      )}
      {/* The art, far behind the top of the page; never for art that starts blurred. */}
      {art && !blur && (
        <div aria-hidden className="game-backdrop pointer-events-none absolute inset-x-0 top-0 -z-10 h-[34rem] overflow-hidden">
          <Img src={art.url} alt="" width={640} height={360} sizes="640px" className="size-full scale-110 object-cover opacity-25 blur-3xl dark:opacity-35" />
        </div>
      )}
      <div aria-hidden className="game-glow pointer-events-none absolute inset-x-0 top-0 -z-10 h-[34rem]" />

      <div className="mx-auto max-w-6xl px-4 pt-24 pb-6 sm:px-6 md:pt-28">
        <Link href="/free-games" className="inline-flex items-center gap-1.5 text-sm text-muted-foreground hover:text-foreground">
          <ArrowLeft className="size-4" aria-hidden /> All free games
        </Link>

        <header className="mt-4">
          <div className="flex flex-wrap items-center gap-2 text-sm">
            <StoreMark name={g.store.name} emoji={g.store.emoji} size={16} className="font-semibold" />
            <Tag>{kindLabel(page.kind)}</Tag>
            {mature && <Tag>Mature</Tag>}
          </div>
          <h1 className="heading mt-3 text-4xl break-words sm:text-5xl">{g.title}</h1>
          {review && <ReviewLine review={review} />}
          {g.repeat && <RepeatLine repeat={g.repeat} />}
        </header>

        {/* As on a store page: the trailer and screenshots beside the game's summary; stacked on small screens. */}
        <div className="mt-6 grid gap-6 lg:grid-cols-[minmax(0,1.7fr)_minmax(0,1fr)]">
          <div className="min-w-0">
            {hasMedia && d ? (
              <GameMedia title={g.title} trailer={d.trailer} screenshots={d.screenshots} blur={blur} />
            ) : (
              <GameArt title={g.title} art={art} horror={g.horror} blur={blur} whole priority sizes="(min-width: 1024px) 720px, 100vw" className="aspect-[16/9] rounded-lg shadow-2xl" />
            )}
          </div>
          <div className="min-w-0 space-y-4">
            {/* The capsule, beside the media on wide screens; on small ones the media comes first and is enough. */}
            {hasMedia && (
              <div className="max-lg:hidden">
                <GameArt title={g.title} art={art} horror={g.horror} blur={blur} whole sizes="400px" className="aspect-[16/9] rounded-lg shadow-xl" />
              </div>
            )}
            {lead && <p className="leading-relaxed">{lead}</p>}
            {top.length > 0 && (
              <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1.5 text-sm">
                {top.map(([name, value]) => (
                  <div key={name} className="contents">
                    <dt className="text-muted-foreground">{name}</dt>
                    <dd className="break-words">{value}</dd>
                  </div>
                ))}
              </dl>
            )}
            {g.genres.length > 0 && (
              <ul className="flex flex-wrap gap-1.5" aria-label="Genres">
                {g.genres.map((x) => (
                  <li key={x}>
                    <Tag>{x}</Tag>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>

        <section aria-label={ended ? "Offer ended" : "Claim"} className="mt-6 flex flex-wrap items-center justify-between gap-x-8 gap-y-5 rounded-lg border bg-surface p-5">
          <div>
            {/* Not free any more once ended: no price and no label. */}
            {!ended && (
              <p className="leading-none">
                {label.free && g.worth && <s className="mr-2 text-lg text-muted-foreground">{g.worth}</s>}
                <span className={cn("heading", label.free ? "text-4xl text-primary-text" : "text-3xl")}>
                  {label.free && g.worth ? <span className="sr-only">now </span> : null}
                  {label.text}
                </span>
              </p>
            )}
            {ended ? (
              <p className="text-lg font-semibold">
                {page.endedAt ? (
                  <>
                    Ended on <LocalTime iso={page.endedAt} day />
                  </>
                ) : (
                  "Ended"
                )}
              </p>
            ) : (
              <p className="mt-3 flex flex-wrap items-center gap-x-3 gap-y-1">
                <span className={cn("inline-flex items-center gap-1.5 font-semibold", ends.soon && "text-primary-text")}>
                  <Clock className="size-4" aria-hidden />
                  {ends.text}
                </span>
                {g.endsAt && (
                  <span className="text-muted-foreground">
                    {g.endEstimated ? "About " : "Until "}
                    <LocalTime iso={g.endsAt} />
                  </span>
                )}
              </p>
            )}
          </div>
          <div className="flex flex-wrap items-start gap-3">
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
            <LinkButton href={alerts.href} size="lg" variant="secondary" icon={<BellRing className="size-4" aria-hidden />}>
              Get these in a DM
            </LinkButton>
            <CopyLink url={canonical} size="lg" />
          </div>
        </section>

        {(about.length > 0 || facts.length > 0 || (!hasMedia && !adult)) && (
          <div className="mt-12 grid gap-8 md:grid-cols-[minmax(0,1fr)_20rem]">
            <div className="min-w-0 space-y-6">
              {about.length > 0 && (
                <section aria-labelledby="about">
                  <h2 id="about" className="heading mb-3 text-3xl">
                    About the game
                  </h2>
                  <div className="max-w-prose space-y-3 text-muted-foreground">
                    {about.slice(0, 2).map((p, i) => (
                      <p key={i}>{p}</p>
                    ))}
                    {about.length > 2 && (
                      <details className="group">
                        <summary className="cursor-pointer font-semibold text-primary-text hover:underline">Read more</summary>
                        <div className="mt-3 space-y-3">
                          {about.slice(2).map((p, i) => (
                            <p key={i}>{p}</p>
                          ))}
                        </div>
                      </details>
                    )}
                  </div>
                </section>
              )}
              {!hasMedia && !adult && (
                <p className="text-sm text-muted-foreground">
                  <a
                    href={`https://www.youtube.com/results?search_query=${encodeURIComponent(`${g.title} trailer`)}`}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="inline-flex items-center gap-1 underline underline-offset-2 hover:text-foreground"
                  >
                    Find a trailer on YouTube <ExternalLink className="size-3.5" aria-hidden />
                    <span className="sr-only"> (opens YouTube)</span>
                  </a>
                </p>
              )}
            </div>
            {facts.length > 0 && (
              <aside aria-labelledby="facts" className="h-fit rounded-lg border bg-surface p-5 md:col-start-2">
                <h2 id="facts" className="heading mb-3 text-2xl">
                  Details
                </h2>
                <dl className="space-y-3 text-sm">
                  {facts.map(([name, value]) => (
                    <div key={name}>
                      <dt className="text-muted-foreground">{name}</dt>
                      <dd className="mt-0.5 break-words">{value}</dd>
                    </div>
                  ))}
                </dl>
              </aside>
            )}
          </div>
        )}

        {otherArt.length > 0 && (
          <section aria-labelledby="others" className="mt-14">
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
          <section aria-labelledby="now" className="mt-14">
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
    </GameTint>
  );
}

type Review = { percent: number; count: number; label: string | null; source: string; link: string | null };

/** Player reviews: Steam's when the game has them, else the details' own; none when nobody has reviewed it. */
function reviewOf(g: FreeGame, d: GameDetails | null): Review | null {
  const steam = d?.source === "steam" && d.links.store ? `${d.links.store.replace(/#.*$/, "")}#app_reviews_hash` : null;
  if (g.rating && g.rating.reviews > 0) return { percent: g.rating.percent, count: g.rating.reviews, label: g.rating.label, source: "Steam", link: steam };
  if (d?.reviews && d.reviews.count > 0) return { percent: d.reviews.percent, count: d.reviews.count, label: d.reviews.summary, source: d.source === "steam" ? "Steam" : "player", link: steam };
  return null;
}

/** A game free before: where and when the last time ended. No count: the bot's history may not reach back far enough. */
function RepeatLine({ repeat }: { repeat: NonNullable<FreeGame["repeat"]> }) {
  return (
    <p className="mt-2 flex flex-wrap items-center gap-x-1.5 text-sm text-muted-foreground">
      <History className="size-4 text-primary-text" aria-hidden />
      <span className="font-semibold text-foreground">Free again.</span>
      <span>
        Last free on {repeat.store.name}
        {repeat.endedAt && (
          <>
            , ended <LocalTime iso={repeat.endedAt} day />
          </>
        )}
      </span>
    </p>
  );
}

const STAR = "12,2 15.09,8.26 22,9.27 17,14.14 18.18,21.02 12,17.77 5.82,21.02 7,14.14 2,9.27 8.91,8.26";

/** Player reviews, first thing under the title: stars (the positive share, out of five), the share, Steam's label. */
function ReviewLine({ review }: { review: Review }) {
  const stars = [0, 1, 2, 3, 4].map((i) => <polygon key={i} points={STAR} transform={`translate(${i * 24} 0)`} />);
  return (
    <div className="mt-3 flex flex-wrap items-center gap-x-3 gap-y-1">
      <svg viewBox="0 0 120 24" className="h-5 w-[6.25rem] shrink-0" aria-hidden>
        <defs>
          <clipPath id="review-share">
            <rect width={(review.percent * 120) / 100} height="24" />
          </clipPath>
        </defs>
        <g className="fill-border">{stars}</g>
        <g className="fill-primary" clipPath="url(#review-share)">
          {stars}
        </g>
      </svg>
      <p className="text-sm text-muted-foreground">
        <span className="font-semibold text-foreground">{review.percent}% positive</span>
        {review.label && <> · {review.label}</>} · {review.count.toLocaleString("en-US")} {review.source} {review.count === 1 ? "review" : "reviews"}
        {review.link && (
          <>
            {" · "}
            <a href={review.link} target="_blank" rel="noopener noreferrer" className="underline underline-offset-2 hover:text-foreground">
              Read them<span className="sr-only"> on Steam (opens Steam)</span>
            </a>
          </>
        )}
      </p>
    </div>
  );
}

/** Beside the media, as a store page has them: release and who made it. */
function topFacts(d: GameDetails | null): [string, string][] {
  const out: [string, string][] = [];
  const released = d?.releaseDate ? utcDay(`${d.releaseDate}T00:00:00Z`) : d?.releaseText;
  if (released) out.push(["Released", released]);
  if (d?.developers.length) out.push([d.developers.length > 1 ? "Developers" : "Developer", d.developers.join(", ")]);
  if (d?.publishers.length) out.push([d.publishers.length > 1 ? "Publishers" : "Publisher", d.publishers.join(", ")]);
  return out;
}

/** The Details box: the rest of what is known. */
function factsOf(g: FreeGame, d: GameDetails | null): [string, string][] {
  const out: [string, string][] = [];
  const list = (xs: string[]) => xs.join(", ");
  if (g.platforms) out.push(["Platforms", g.platforms]);
  if (d && d.genres.length > 0 && g.genres.length === 0) out.push(["Genres", list(d.genres)]);
  if (d?.languages.shown.length) out.push(["Languages", list(d.languages.shown) + (d.languages.more > 0 ? ` and ${d.languages.more} more` : "")]);
  if (d?.controller) out.push(["Controller", d.controller === "full" ? "Full controller support" : "Partial controller support"]);
  return out;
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
