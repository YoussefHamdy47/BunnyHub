import { relative } from "@/lib/discord-text";
import type { DealSample, DealSamples } from "@/lib/sample";
import { DEAL_STORE_NAME, DEAL_STORES, launcherEmoji } from "@/lib/settings";
import { B, Card, Divider, Key, Mention, Message, Stars, SubText, Time, type Pinged } from "./discord-preview";
import { LauncherIcon } from "./launcher-icon";

const SUBTITLE = "75% off or more · most loved first (high ratings from lots of players), then biggest discount, then lowest price";
const REGIONAL = "Prices are US store prices in USD. Stores price by region, so yours may be different.";

/** Deals as the bot posts them (DealCards): a post for new deals, or the one board. Real deals from the public list. */
export function DealsPreview({ samples, board, mention, now }: { samples: DealSamples | null; board: boolean; mention: Pinged; now: number }) {
  if (!samples || samples.all === 0) return <p className="px-4 py-10 text-center text-sm text-[#b5b6bd]">No deals right now. The next ones show here.</p>;
  return board ? <Board s={samples} mention={mention} now={now} /> : <Post s={samples} mention={mention} now={now} />;
}

function Post({ s, mention, now }: { s: DealSamples; mention: Pinged; now: number }) {
  const deals = s.deals.slice(0, 2);
  const words = deals.length === 1 ? "deal" : "deals";
  return (
    <Message
      label="How new deals are posted in Discord"
      above={
        mention && (
          <>
            <Mention name={mention.name} /> {deals.length === 1 ? "A new deal" : `${deals.length} new ${words}`}
          </>
        )
      }
    >
      <Card>
        <Head title={deals.length === 1 ? "New deal" : `${deals.length} new ${words}`} />
        <Divider />
        {deals.map((d) => (
          <div key={d.id} className="flex items-start gap-3">
            <p className="min-w-0 flex-1 wrap-anywhere">
              <span className="font-semibold text-[#7bb0f5]">{d.title}</span>
              <br />
              <Logo id={d.store} /> {DEAL_STORE_NAME[d.store]} · <Price d={d} /> · <Rating d={d} />
              <Ends d={d} now={now} />
            </p>
            <Key out>Open on {DEAL_STORE_NAME[d.store]}</Key>
          </div>
        ))}
        <Divider />
        <SubText>
          {REGIONAL}
          <br />
          Prices checked {s.updatedAt && <Time>{relative(s.updatedAt, now)}</Time>} · Prices from each store
        </SubText>
        <Buttons s={s} mention={mention} />
      </Card>
    </Message>
  );
}

function Board({ s, mention, now }: { s: DealSamples; mention: Pinged; now: number }) {
  const named = s.deals.slice(0, 3).map((d) => d.title);
  const stores = DEAL_STORES.filter((id) => s.totals[id]);
  return (
    <Message
      label="How the deals board is posted in Discord"
      above={
        mention && (
          <>
            <Mention name={mention.name} /> New deals: <B>{named.join(", ")}</B>
          </>
        )
      }
    >
      <Card>
        <Head title={`${s.all} good deals right now`} />
        <Divider />
        {stores.map((id) => {
          const list = s.deals.filter((d) => d.store === id).slice(0, 4);
          const total = s.totals[id] ?? list.length;
          return (
            <div key={id} className="wrap-anywhere">
              <p>
                <Logo id={id} /> <B>{DEAL_STORE_NAME[id]}</B>
                {total > list.length && ` · top ${list.length} of ${total}`}
              </p>
              {list.map((d) => (
                <p key={d.id}>
                  <span className="text-[#7bb0f5]">{d.title}</span> · <Price d={d} /> · {d.rating}
                  <Ends d={d} now={now} />
                </p>
              ))}
              {total > list.length && (
                <SubText>
                  + {total - list.length} more on {DEAL_STORE_NAME[id]} · tap <B>{`${DEAL_STORE_NAME[id]} (${total})`}</B> below
                </SubText>
              )}
            </div>
          );
        })}
        <Divider />
        <SubText>
          {REGIONAL}
          <br />
          Updated {s.updatedAt && <Time>{relative(s.updatedAt, now)}</Time>} · Prices from each store · The buttons open every deal, only for you
        </SubText>
        <Buttons s={s} mention={mention} stores={stores} />
      </Card>
    </Message>
  );
}

function Head({ title }: { title: string }) {
  return (
    <div>
      <p className="text-base font-bold">{title}</p>
      <SubText>{SUBTITLE}</SubText>
    </div>
  );
}

function Buttons({ s, mention, stores = [] }: { s: DealSamples; mention: Pinged; stores?: readonly DealSample["store"][] }) {
  return (
    <div className="flex flex-wrap gap-2">
      <Key primary>See All {s.all} Deals</Key>
      {stores.map((id) => (
        <Key key={id} icon={<LauncherIcon id={id} emoji={launcherEmoji(id)} size={20} className="size-5" />}>
          {`${DEAL_STORE_NAME[id]} (${s.totals[id]})`}
        </Key>
      ))}
      {mention && <Key>Ping Me for Deals</Key>}
    </div>
  );
}

const money = (cents: number) => `$${Math.floor(cents / 100)}.${String(cents % 100).padStart(2, "0")}`;
const Logo = ({ id }: { id: string }) => <LauncherIcon id={id} emoji={launcherEmoji(id)} size={22} className="size-[1.375em] align-[-0.3em]" />;

function Price({ d }: { d: DealSample }) {
  return (
    <>
      <B>{money(d.priceCents)}</B> <s>{money(d.normalCents)}</s> · {d.percentOff}% off
    </>
  );
}

function Rating({ d }: { d: DealSample }) {
  const percent = /(\d+)%/.exec(d.rating)?.[1];
  const of5 = /([\d.]+)\/5/.exec(d.rating)?.[1];
  const value = percent ? Number(percent) : of5 ? Number(of5) * 20 : null;
  return (
    <>
      {value !== null && <Stars percent={value} />} {d.rating}
    </>
  );
}

function Ends({ d, now }: { d: DealSample; now: number }) {
  return d.endsAt ? (
    <>
      {" "}
      · ends <Time>{relative(d.endsAt, now)}</Time>
    </>
  ) : null;
}
