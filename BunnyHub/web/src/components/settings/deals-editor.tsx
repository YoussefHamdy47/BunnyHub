"use client";

import { WandSparkles } from "lucide-react";
import { useEffect, useRef } from "react";
import { DealsPreview } from "@/components/games/deals-preview";
import { Button } from "@/components/ui/button";
import { Picker } from "@/components/ui/picker";
import { Sheet } from "@/components/ui/sheet";
import type { DealSamples } from "@/lib/sample";
import { channelChoices, channelName, cleanName, COOLDOWNS, DEAL_STORE_NAME, DEAL_STORES, dealsFacts, dealsForm, dealsSentence, differences, roleChoices, same, startDeals, STYLE_LABEL, STYLES, toggled, type DealsForm } from "@/lib/settings";
import type { Change } from "@/lib/write-input";
import { ConfirmButton } from "./confirm";
import { HUE_ICON, IconTile } from "./icons";
import { PanelBar, PreviewFrame, Radio, SaveButton, Small, Split, Step, Tile } from "./panel";
import { Moved } from "./parts";
import { Blocked, useSettings } from "./provider";

type Save = Extract<Change, { kind: "deals.save" }>;
export const DEALS = "deals";
export const DEALS_AUTO = "deals-auto";
export const DEALS_NAME = "Deals Board";
/** "One role" is chosen, but not which yet. Never sent. */
const WHICH = "?";

export function dealsChange(f: DealsForm): Save {
  return {
    kind: "deals.save",
    channelId: f.channelId,
    style: f.style as Save["style"],
    roleId: f.roleId || null,
    // The bot keeps "all" as an empty list.
    pingStores: f.pingStores.length === DEAL_STORES.length ? [] : (f.pingStores as Save["pingStores"]),
    pingEveryHours: f.pingEveryHours as Save["pingEveryHours"],
  };
}

export function useDeals() {
  const s = useSettings();
  const entry = s.drafts[DEALS];
  const saved = dealsForm(s.guild.dealsBoard);
  const f = entry ? (entry.draft as DealsForm) : startDeals(s.guild);
  const on = s.guild.dealsBoard.on;
  const unsaved = !!entry && !same(entry.draft, saved);
  return { ...s, f, saved, on, unsaved, moved: unsaved && on && !same(entry.base, saved), off: !!s.locked || s.busy !== null };
}

type Props = { samples: DealSamples | null; now: number; asking: boolean; setAsking: (v: boolean) => void; onLeave: () => void; focusLaunchers: boolean };

export function DealsEditor({ samples, now, asking, setAsking, onLeave, focusLaunchers }: Props) {
  const e = useDeals();
  const { guild, f, saved, on, off, busy } = e;
  const tiles = useRef<HTMLDivElement>(null);
  const working = busy === DEALS || busy === DEALS_AUTO;
  const asksRole = f.roleId === WHICH;
  const role = asksRole ? "" : f.roleId;
  const sentence = asksRole ? "Pick the role to ping." : dealsSentence(guild, f);
  const change = (part: Partial<DealsForm>) => e.set(DEALS, { ...f, ...part });
  const discard = () => [DEALS, DEALS_AUTO].forEach((k) => (e.drafts[k] || e.notices[k]) && e.discard(k));

  useEffect(() => {
    if (focusLaunchers) tiles.current?.querySelector("input")?.focus();
  }, [focusLaunchers]);

  async function save() {
    if (!f.channelId) return e.tell(DEALS, { tone: "bad", text: "Pick a channel first." });
    if (asksRole) return e.tell(DEALS, { tone: "bad", text: "Pick the role to ping." });
    if (f.roleId && f.pingStores.length === 0) return e.tell(DEALS, { tone: "bad", text: "Pick at least one launcher to ping for. For no pings, choose Nobody." });
    if (!(await e.run(DEALS, dealsChange(f), f))) return;
    e.done(DEALS, DEALS_NAME);
    onLeave();
  }
  async function auto() {
    if (!(await e.run(DEALS_AUTO, { kind: "deals.auto" }))) return;
    e.drop(DEALS);
    e.done(DEALS, DEALS_NAME);
    onLeave();
  }
  const ask = () => {
    if (asking) return setAsking(false);
    // A save under way goes on; its answer shows on the row.
    if (e.unsaved && !working) return setAsking(true);
    if (!working) discard();
    onLeave();
  };

  const picked = role ? guild.roles.find((r) => r.id === role) : undefined;
  const mention = picked ? { name: cleanName(picked.name), color: picked.color } : null;
  const channel = f.channelId ? channelName(guild, f.channelId) : "#your-channel";
  return (
    <Sheet
      title={DEALS_NAME}
      hue="deals"
      wide
      icon={<IconTile icon={HUE_ICON.deals!} on={on} />}
      onAsk={ask}
      footer={
        <PanelBar
          keys={[DEALS, DEALS_AUTO]}
          onContinue={() => void (e.notices[DEALS_AUTO] ? auto() : save())}
          asking={asking}
          onKeep={() => setAsking(false)}
          onDiscard={() => {
            discard();
            onLeave();
          }}
          moved={e.moved && <Moved cardKey={DEALS} differences={differences(dealsFacts(guild, { ...f, roleId: role }), dealsFacts(guild, saved))} onSave={() => void save()} /> || undefined}
          sentence={sentence || "No changes"}
          muted={!sentence}
        >
          {e.unsaved && (
            <Button variant="secondary" onClick={discard} disabled={busy !== null}>
              Discard
            </Button>
          )}
          <SaveButton label={on ? "Save" : "Turn on"} working={busy === DEALS} disabled={off || (on && !sentence)} onClick={() => void save()} />
        </PanelBar>
      }
    >
      <Blocked />
      <Split
        form={
          <fieldset disabled={off} className="min-w-0 space-y-8">
            <legend className="sr-only">{DEALS_NAME}</legend>
            <Step title="Where?">
              <Picker
                label="Channel"
                value={f.channelId}
                onChange={(channelId) => change({ channelId })}
                options={channelChoices(guild, f.channelId)}
                placeholder="Pick a channel"
                none="BunnyNexus can’t see any channels here. Give it View Channel and Send Messages in one."
                startOpen={f.channelId === "" && !focusLaunchers}
                disabled={off}
              />
              <div className="mt-3">
                <ConfirmButton
                  label="Make the channel and role for me"
                  icon={<WandSparkles className="size-4" aria-hidden />}
                  choice={on ? "Replace these settings" : "Make them"}
                  title="Make #deals and @Deals?"
                  run={() => void auto()}
                  disabled={off}
                  busy={busy === DEALS_AUTO}
                >
                  <p>Makes #deals and @Deals, or uses the ones already here. Each deal gets a post there, with a ping at most once every 24 hours.</p>
                  {on && (
                    <p>
                      Deals are set to <bdi className="font-semibold">{channelName(guild, guild.dealsBoard.channelId)}</bdi> now. That changes.
                    </p>
                  )}
                  {e.unsaved && <p>Your unsaved changes here will be discarded.</p>}
                  <p className="text-muted-foreground">You and BunnyNexus both need Manage Roles and Manage Channels.</p>
                </ConfirmButton>
              </div>
            </Step>

            <Step title="How?">
              <div role="radiogroup" aria-label="How?" className="grid gap-2.5 sm:grid-cols-2">
                {STYLES.map((s) => (
                  <Radio key={s} name="style" label={STYLE_LABEL[s]} on={f.style === s} onChange={() => change({ style: s })} picture={<StylePicture board={s === "board"} />} />
                ))}
              </div>
            </Step>

            <Step title="Who gets pinged?">
              <div role="radiogroup" aria-label="Who gets pinged?" className="grid gap-2.5 sm:grid-cols-2">
                <Radio name="deals-ping" label="Nobody" on={f.roleId === ""} onChange={() => change({ roleId: "", pingStores: saved.pingStores, pingEveryHours: saved.pingEveryHours })} />
                <Radio name="deals-ping" label="One role" on={f.roleId !== ""} onChange={() => change({ roleId: saved.roleId || WHICH })} />
              </div>
              {f.roleId !== "" && (
                <div className="pop-in mt-3">
                  <Picker label="Role to ping" value={role} onChange={(roleId) => change({ roleId })} options={roleChoices(guild, role)} placeholder="Pick a role" none="This server has no roles yet." startOpen={asksRole} disabled={off} />
                </div>
              )}
            </Step>

            {f.roleId !== "" && (
              <>
                <Step
                  title="Which launchers ping?"
                  aside={
                    <span className="flex gap-1">
                      <Small onClick={() => change({ pingStores: [...DEAL_STORES] })}>All</Small>
                      <Small onClick={() => change({ pingStores: [] })}>None</Small>
                    </span>
                  }
                >
                  <div ref={tiles} role="group" aria-label="Launchers that ping" className="grid grid-cols-2 gap-2.5 sm:grid-cols-3">
                    {DEAL_STORES.map((d) => (
                      <Tile key={d} id={d} name={DEAL_STORE_NAME[d]} on={f.pingStores.includes(d)} onChange={() => change({ pingStores: toggled(DEAL_STORES, f.pingStores, d) })} />
                    ))}
                  </div>
                  {f.pingStores.length === 0 && <p className="mt-2 text-bad">Pick at least one.</p>}
                </Step>
                <Step title="Time between pings">
                  <div role="radiogroup" aria-label="Time between pings" className="grid gap-2.5 sm:grid-cols-3">
                    {COOLDOWNS.map((h) => (
                      <Radio key={h} name="cooldown" label={`At least ${h} hours`} on={f.pingEveryHours === h} onChange={() => change({ pingEveryHours: h })} />
                    ))}
                  </div>
                </Step>
              </>
            )}
          </fieldset>
        }
        preview={
          <PreviewFrame channel={channel} said={`${f.style === "board" ? "One board" : "A post for each deal"} in ${channel}, ${mention ? `pinging @${mention.name}` : "pinging nobody"}.`}>
            <DealsPreview samples={samples} board={f.style === "board"} mention={mention} now={now} />
          </PreviewFrame>
        }
      />
    </Sheet>
  );
}

/** One message after another, or one that is changed in place. */
function StylePicture({ board }: { board: boolean }) {
  return (
    <svg viewBox="0 0 160 72" className="style-picture h-18 w-full" aria-hidden>
      {board ? (
        <>
          <rect x="18" y="4" width="124" height="64" rx="5" className="sp-card" />
          <rect x="27" y="11" width="54" height="5" rx="2.5" className="sp-strong" />
          {[70, 54, 64, 46].map((w, i) => (
            <g key={w}>
              <rect x="27" y={24 + i * 10} width="5" height="5" rx="1.5" className="sp-strong" />
              <rect x="37" y={24 + i * 10} width={w} height="5" rx="2.5" className="sp-line" />
              <rect x="118" y={24 + i * 10} width="15" height="5" rx="2.5" className="sp-line" />
            </g>
          ))}
        </>
      ) : (
        [52, 66, 44].map((w, i) => (
          <g key={w}>
            <rect x="18" y={3 + i * 23} width="124" height="19" rx="4" className="sp-card" />
            <rect x="26" y={8 + i * 23} width={w} height="4" rx="2" className="sp-strong" />
            <rect x="26" y={15 + i * 23} width={w + 20} height="3" rx="1.5" className="sp-line" />
          </g>
        ))
      )}
    </svg>
  );
}
