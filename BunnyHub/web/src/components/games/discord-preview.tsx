import { BellOff, ExternalLink } from "lucide-react";
import { Img } from "@/components/ui/img";
import { postDay, postTime, relative, starQuarters, starCount } from "@/lib/discord-text";
import { isEmojiUrl } from "@/lib/media";
import { cn } from "@/lib/utils";
import type { FreeGame } from "@/server/bot-api/schemas";
import { blurReason } from "@/lib/free-game";
import { GameArt, type Art } from "./game-art";

/**
 * A free-game post exactly as the bot builds it, part by part from FreebieComponentCards.single (and the button policy
 * of FreebieAnnouncementCards.components), with a live game's own data. Colours, spacing and sizes are Discord's
 * default dark theme in both of our themes: it is a picture of Discord, not our design.
 */
const STARS = ["star_empty", "star_quarter", "star_half", "star_three_quarter", "star_full"] as const;
/** The role auto-setup makes for the section the game belongs to (FreebieSection.roleName). */
const ROLES: Record<string, string> = {
  "major-pc": "Free Games: Major PC",
  "other-pc": "Free Games: Indie PC",
  console: "Free Games: Console",
  mobile: "Free Games: Mobile",
};

export type Pinged = { name: string; color: number } | null;
type Props = { game: FreeGame; art: Art; now: number; reference: string; inviteUrl: string | null; supportUrl: string | null; /** The role it pings; left out, the one auto-setup makes. */ mention?: Pinged; /** The art uncropped, as in Discord. */ whole?: boolean; /** As a DM: no role is pinged, and Unsubscribe is below. */ dm?: boolean; /** Not free now. */ past?: boolean };

export function DiscordPreview({ game: g, art, now, reference, inviteUrl, supportUrl, mention = { name: ROLES[g.section] ?? "Free Games", color: 0 }, whole, dm, past }: Props) {
  const posted = g.postedAt ? postTime(g.postedAt, now) : null;
  return (
    <Message label={dm ? `How ${g.title} looks in a DM` : `How ${g.title} is posted in Discord`} at={posted} above={!dm && mention && <Mention name={mention.name} />}>
      <Card>
            <GameArt title={g.postTitle} art={art} horror={g.horror} blur={blurReason(g)} sizes="(min-width: 1024px) 566px, 90vw" whole={whole} className="aspect-[16/9] rounded-lg" />
            <div className="min-w-0">
              <p className="text-xl leading-[1.375] font-bold">
                <Link href={g.claimUrl}>{g.postTitle}</Link>
              </p>
              {g.description && <p className="text-base leading-[1.375rem] break-words whitespace-pre-line">{g.description}</p>}
            </div>
            <Divider />
            <div className="text-base leading-[1.375rem]">
              <p>
                <B>The deal</B> {g.bonus ? (
                  <>
                    <B>Free bonus bundle</B> · the game is free to play
                  </>
                ) : g.worth ? (
                  <>
                    <s>{g.worth}</s> → <B>Free</B>
                  </>
                ) : (
                  <B>Free</B>
                )}
              </p>
              {g.rating && (
                <p>
                  <B>Players</B> <Stars percent={g.rating.percent} /> <B>{g.rating.label}</B> · {g.rating.percent}% of {starCount(g.rating.reviews)} Steam reviews
                </p>
              )}
              {g.repeat && (
                <p>
                  <B>Repeated Free Game</B> Last free on {g.repeat.store.name}
                  {g.repeat.endedAt && (
                    <>
                      , ended <Time>{postDay(g.repeat.endedAt)}</Time>
                    </>
                  )}
                </p>
              )}
              <p>
                <B>Claim window</B>{" "}
                {g.endsAt ? (
                  <>
                    {past ? "Ended" : "Ends"} <Time>{relative(g.endsAt, now)}</Time> · <Time>{postTime(g.endsAt, now, true)}</Time>
                    {g.endEstimated && " (estimated)"}
                  </>
                ) : (
                  "No end date listed"
                )}
              </p>
              <p>
                <B>Platforms</B> {g.platforms || g.store.name}
              </p>
              {(g.regions.blocked.length > 0 || g.regions.only.length > 0) && (
                <p>
                  <B>Region</B> <Regions regions={g.regions} />
                </p>
              )}
              {g.mobile.length > 0 && (
                <>
                  <p>
                    <B>Mobile</B>{" "}
                    {g.mobile.map((m, i) => (
                      <span key={m.url}>
                        {i > 0 && " · "}
                        <Link href={m.url}>{m.label}</Link>
                        {m.endsAt !== g.endsAt && (
                          <>
                            {" "}
                            until <Time>{postTime(m.endsAt, now, true)}</Time>
                          </>
                        )}
                        {JSON.stringify(m.regions) !== JSON.stringify(g.regions) && (m.regions.blocked.length > 0 || m.regions.only.length > 0) && (
                          <>
                            {" "}
                            <Regions regions={m.regions} />
                          </>
                        )}
                      </span>
                    ))}
                  </p>
                  <p className="text-[0.8125rem] leading-[1.125rem] text-[#949ba4]">
                    <Glyph name="_phone" /> A separate claim from PC
                  </p>
                </>
              )}
            </div>
            <Divider />
            <div className="flex flex-wrap gap-2">
              <LinkKey href={g.claimUrl} emoji={g.store.emoji}>
                Claim Free Game
              </LinkKey>
              {g.checkoutUrl && <LinkKey href={g.checkoutUrl}>Instant Checkout</LinkKey>}
              {g.mobile.map((m) => (
                <LinkKey key={m.url} href={m.url} emoji={m.emoji}>
                  Claim {m.label} Version
                </LinkKey>
              ))}
              {!dm && <Key>Ping Me for Free Games</Key>}
            </div>
            <p className="text-[0.8125rem] leading-[1.125rem] text-[#949ba4]">
              Powered by {g.poweredBy} • ref {reference}
              {inviteUrl && (
                <>
                  <br />
                  <Link href={inviteUrl}>Add BunnyNexus to your server</Link>
                  {supportUrl && (
                    <>
                      {" · "}
                      <Link href={supportUrl}>Join our server</Link>
                    </>
                  )}
                </>
              )}
            </p>
      </Card>
      {dm && (
        <div className="mt-2">
          <Key icon={<BellOff className="size-4" aria-hidden />}>Unsubscribe</Key>
        </div>
      )}
    </Message>
  );
}

/** A message from the bot, as Discord shows it. */
export function Message({ label, at, above, children }: { label: string; at?: string | null; above?: React.ReactNode; children: React.ReactNode }) {
  return (
    <figure className="overflow-hidden rounded-lg bg-[#1a1a1e] font-[system-ui,'Noto_Sans','Helvetica_Neue',Helvetica,Arial,sans-serif] text-[#dfe0e2] shadow-2xl shadow-black/30" aria-label={label}>
      <div className="flex items-start gap-4 px-4 py-4">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img src="/brand/icon-still.webp" alt="" width={40} height={40} className="mt-0.5 size-10 shrink-0 rounded-full bg-white" loading="lazy" />
        <div className="min-w-0 flex-1">
          <p className="flex flex-wrap items-baseline leading-[1.375rem]">
            <span className="font-medium text-[#fbfbfb]">BunnyNexus</span>
            {/* BunnyNexus is a verified app, so Discord draws a check before APP. */}
            <span className="ml-1 inline-flex h-[0.9375rem] items-center gap-0.5 self-center rounded-sm bg-[#5865f2] pr-[0.275rem] pl-[0.2rem] text-xs leading-[1.3] font-semibold text-white">
              <svg viewBox="0 0 16 16" className="size-2.5" aria-hidden>
                <path d="M3 8.5 6.5 12 13 4.5" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round" />
              </svg>
              <span className="sr-only">Verified </span>APP
            </span>
            {at && <span className="ml-2 text-xs text-[#949ba4]">{at}</span>}
          </p>
          {/* The mention line. */}
          {above && <p className="text-base leading-[1.375rem] wrap-anywhere">{above}</p>}
          {children}
        </div>
      </div>
    </figure>
  );
}

export const Mention = ({ name }: { name: string }) => <span className="rounded-[3px] bg-[#5865f2]/[0.24] px-0.5 font-medium wrap-anywhere text-[#a9bbff]">@{name}</span>;
export const Card = ({ children }: { children: React.ReactNode }) => <div className="mt-2 flex max-w-[37.5rem] flex-col gap-2 rounded-lg border border-[#97979f]/[0.12] bg-[#242429] p-4 text-base leading-[1.375rem]">{children}</div>;
export const SubText = ({ children }: { children: React.ReactNode }) => <p className="text-[0.8125rem] leading-[1.125rem] text-[#949ba4]">{children}</p>;

/** A button that only looks like one. `out`: it leads out of Discord. */
export function Key({ primary, icon, out, children }: { primary?: boolean; icon?: React.ReactNode; out?: boolean; children: React.ReactNode }) {
  return (
    <span className={cn("inline-flex min-h-8 max-w-full shrink-0 items-center gap-2 rounded-lg border border-[#97979f]/[0.04] px-[0.6875rem] py-1 text-sm leading-[1.125rem] font-medium", primary ? "bg-[#5865f2] text-white" : "bg-[#97979f]/[0.12] text-[#efeff0]")}>
      {icon}
      <span className="max-w-48 min-w-0 wrap-anywhere">{children}</span>
      {out && <ExternalLink className="size-4" aria-hidden />}
    </span>
  );
}

export const B = ({ children }: { children: React.ReactNode }) => <strong className="font-semibold">{children}</strong>;
export const Divider = () => <hr className="my-0.5 border-[#97979f]/[0.12]" />;
export const Time = ({ children }: { children: React.ReactNode }) => <span className="rounded-[3px] bg-[#97979f]/[0.16] px-0.5">{children}</span>;

function Link({ href, children }: { href: string | null; children: React.ReactNode }) {
  return href ? (
    <a href={href} target="_blank" rel="noopener noreferrer nofollow" className="text-[#7bb0f5] hover:underline">
      {children}
    </a>
  ) : (
    <>{children}</>
  );
}

function LinkKey({ href, emoji, children }: { href: string | null; emoji?: string | null; children: React.ReactNode }) {
  const look = "inline-flex min-h-8 items-center gap-2 rounded-lg border border-[#97979f]/[0.04] bg-[#97979f]/[0.12] px-[0.6875rem] text-sm leading-[1.125rem] font-medium text-[#efeff0] hover:bg-[#97979f]/[0.2]";
  const inside = (
    <>
      {isEmojiUrl(emoji) && <Img src={emoji} alt="" width={20} height={20} className="size-5" />}
      {children}
      {href && <ExternalLink className="size-4" aria-hidden />}
    </>
  );
  return href ? (
    <a href={href} target="_blank" rel="noopener noreferrer nofollow" className={look}>
      {inside}
    </a>
  ) : (
    <span className={look}>{inside}</span>
  );
}

/** Emoji as Discord draws them (Twemoji); Windows has no flag emoji of its own. */
function Glyph({ name, alt = "" }: { name: string; alt?: string }) {
  // eslint-disable-next-line @next/next/no-img-element
  return <img src={`/flags/${name}.svg`} alt={alt} width={22} height={22} loading="lazy" className="inline-block size-[1.375em] align-[-0.3em]" />;
}

/** FreebieRegions.flags: sorted, at most twelve, then "+N". */
function Regions({ regions }: { regions: FreeGame["regions"] }) {
  const blocked = regions.blocked.length > 0;
  const codes = [...(blocked ? regions.blocked : regions.only)].sort();
  return (
    <>
      <Glyph name={blocked ? "_no-entry" : "_check"} /> {blocked ? "Not claimable in " : "Only claimable in "}
      {codes.slice(0, 12).map((c) => (
        <span key={c}>
          <Glyph name={c.toLowerCase()} alt={c} />{" "}
        </span>
      ))}
      {codes.length > 12 && `+${codes.length - 12}`}
    </>
  );
}

export function Stars({ percent }: { percent: number }) {
  return (
    <span className="inline-flex align-[-0.3em]" role="img" aria-label={`${(percent / 20).toFixed(1)} of 5 stars`}>
      {starQuarters(percent).map((q, i) => (
        // eslint-disable-next-line @next/next/no-img-element
        <img key={i} src={`/brand/stars/${STARS[q]}.png`} alt="" width={22} height={22} loading="lazy" className="size-[1.375em]" />
      ))}
    </span>
  );
}
