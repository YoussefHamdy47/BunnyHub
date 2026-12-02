"use client";

import { useRef } from "react";
import { StoreMark } from "@/components/games/store-mark";
import { Button, Spinner } from "@/components/ui/button";
import { Select } from "@/components/ui/select";
import { COOLDOWNS, DEAL_STORE_NAME, DEAL_STORES, dealsFacts, differences, launcherEmoji, STYLE_LABEL, STYLES, toggled, type DealsForm } from "@/lib/settings";
import type { Change } from "@/lib/write-input";
import { TurnOff } from "./confirm";
import { Answer, CantUse, Card, ChannelSelect, Check, Field, RoleSelect, SaveBar } from "./parts";
import { useCard } from "./provider";

type Save = Extract<Change, { kind: "deals.save" }>;

function toChange(f: DealsForm): Save {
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

export function DealsCard() {
  const key = "deals";
  const { guild, saved, value: f, dirty, moved, off, set, run, tell, busy } = useCard<DealsForm>(key);
  const stores = useRef<HTMLDivElement>(null);
  const on = guild.dealsBoard.on;
  const change = (part: Partial<DealsForm>) => set(key, { ...f, ...part });
  const save = () => {
    if (!f.channelId) return tell(key, { tone: "bad", text: "Pick a channel first." });
    if (f.pingStores.length === 0) return tell(key, { tone: "bad", text: "Tick at least one launcher. For no pings at all, set the ping role to No ping." });
    void run(key, toChange(f));
  };
  const auto = () => void run("deals-auto", { kind: "deals.auto" });
  return (
    <>
      <CantUse guild={guild} />
      <Card
        id="deals-board"
        title="Deals Board"
        on={on}
        aside={
          on && (
            <TurnOff
              name="Deals Board"
              stops="Deals stop posting in this server."
              unsaved={dirty}
              disabled={off}
              pingsOff={saved.roleId ? () => void run(key, toChange({ ...saved, roleId: "" })) : undefined}
              fewer={saved.roleId && saved.pingStores.length > 1 ? () => stores.current?.querySelector("input")?.focus() : undefined}
              turnOff={() => void run(key, { kind: "deals.off" })}
            />
          )
        }
      >
        <fieldset disabled={off} className="min-w-0">
          <legend className="sr-only">Deals Board settings</legend>
          <div className="grid gap-5 sm:grid-cols-2">
            <Field label="Channel">{(i) => <ChannelSelect {...i} guild={guild} value={f.channelId} onChange={(channelId) => change({ channelId })} />}</Field>
            <Field label="Style">
              {(i) => (
                <Select {...i} value={f.style} onChange={(style) => change({ style })} options={STYLES.map((s) => ({ value: s, label: STYLE_LABEL[s] }))} />
              )}
            </Field>
            <Field label="Ping role">{(i) => <RoleSelect {...i} guild={guild} value={f.roleId} onChange={(roleId) => change({ roleId })} first={[{ value: "", label: "No ping" }]} />}</Field>
            <Field label="Time between pings">
              {(i) => (
                <Select {...i} value={String(f.pingEveryHours)} onChange={(v) => change({ pingEveryHours: Number(v) })} options={COOLDOWNS.map((h) => ({ value: String(h), label: `At least ${h} hours` }))} />
              )}
            </Field>
          </div>
          <div ref={stores} className="mt-6" role="group" aria-label="Launchers that ping">
            <p className="mb-2 font-semibold">Launchers that ping</p>
            <div className="grid gap-2 sm:grid-cols-2 xl:grid-cols-3">
              {DEAL_STORES.map((d) => (
                <Check key={d} checked={f.pingStores.includes(d)} onChange={() => change({ pingStores: toggled(DEAL_STORES, f.pingStores, d) })}>
                  <StoreMark name={DEAL_STORE_NAME[d]} emoji={launcherEmoji(d)} size={20} />
                </Check>
              ))}
            </div>
          </div>
        </fieldset>
        {!on && !dirty && <p className="mt-5 text-muted-foreground">Pick a channel to turn this on.</p>}
        <SaveBar cardKey={key} dirty={dirty} moved={moved} differences={differences(dealsFacts(guild, f), dealsFacts(guild, saved))} saveLabel={on ? "Save" : "Turn on"} onSave={save} />
        <Answer cardKey={key} onContinue={save} />
      </Card>
      <Card id="deals-auto" title="Auto-Setup">
        <p>Makes a #deals channel and a @Deals role, or uses the ones already here, and posts deals there{on ? " instead of the channel above" : ""}.</p>
        <Button className="mt-5" variant="secondary" onClick={auto} disabled={off} aria-busy={busy === "deals-auto"}>
          {busy === "deals-auto" && <Spinner />} Set up deals
        </Button>
        <Answer cardKey="deals-auto" onContinue={auto} />
      </Card>
    </>
  );
}
