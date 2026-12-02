"use client";

import { useEffect, useRef, useState } from "react";
import { StoreMark } from "@/components/games/store-mark";
import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/select";
import {
  alertChannels,
  channelName,
  cleanName,
  differences,
  launcherEmoji,
  MAX_CHANNELS,
  POST_CURRENT,
  POST_CURRENT_LABEL,
  REMINDER_LABEL,
  REMINDERS,
  roleName,
  scattered,
  sectionFacts,
  toggled,
  type Launcher,
  type Section,
  type SectionForm,
} from "@/lib/settings";
import type { Change } from "@/lib/write-input";
import { TurnOff } from "./confirm";
import { Answer, CantUse, Card, ChannelSelect, Check, Field, RoleSelect, SaveBar } from "./parts";
import { useCard, useSettings } from "./provider";

type Save = Extract<Change, { kind: "section.save" }>;

export function SectionCards() {
  const { guild } = useSettings();
  const used = alertChannels(guild);
  return (
    <>
      <p className="mb-6 wrap-anywhere">
        Free games can post in up to {MAX_CHANNELS} channels in a server.{" "}
        {used.length === 0 ? (
          "None are used yet."
        ) : (
          <>
            {used.length} of {MAX_CHANNELS} used: <bdi>{used.map((id) => channelName(guild, id)).join(", ")}</bdi>
          </>
        )}
      </p>
      <CantUse guild={guild} />
      {guild.sections.map((s) => (
        <SectionCard key={s.id} section={s} />
      ))}
    </>
  );
}

function toChange(section: Section, f: SectionForm): Save {
  return {
    kind: "section.save",
    section: section.id as Save["section"],
    channelId: f.channelId,
    roleId: f.ping === "none" || f.ping === "own" ? null : f.ping,
    launchers: f.launchers,
    reminderHours: f.reminderHours as Save["reminderHours"],
    reminderPing: f.reminderHours !== 0 && f.reminderPing,
    keepLauncherPings: f.ping === "own",
    postCurrent: f.postCurrent as Save["postCurrent"],
  };
}

function SectionCard({ section }: { section: Section }) {
  const key = `section:${section.id}`;
  const { guild, saved, value: f, dirty, moved, off, set, run, tell } = useCard<SectionForm>(key);
  const launchers = useRef<HTMLDivElement>(null);
  // A section that's off is one line until it's opened, here or from a link to it.
  const [opened, setOpened] = useState(false);
  const closed = !section.on && !dirty && !opened;
  useEffect(() => {
    const t = setTimeout(() => {
      if (window.location.hash === `#${section.id}`) setOpened(true);
    }, 0);
    return () => clearTimeout(t);
  }, [section.id]);
  const name = cleanName(section.name);
  const change = (part: Partial<SectionForm>) => set(key, { ...f, ...part });
  const channels = alertChannels(guild, { section: section.id, channelId: f.channelId });
  const tooMany = f.channelId !== "" && channels.length > MAX_CHANNELS;
  const on = section.launchers.filter((l) => l.on);
  const pings = section.on && (on.some((l) => l.roleId) || section.reminderPing);
  const save = () => {
    if (!f.channelId) return tell(key, { tone: "bad", text: "Pick a channel first." });
    if (f.launchers.length === 0) return tell(key, { tone: "bad", text: "Tick at least one launcher. To stop everything, use Turn off." });
    void run(key, toChange(section, f));
  };
  return (
    <Card
      id={section.id}
      title={name}
      on={section.on}
      closed={closed}
      aside={
        section.on ? (
          <TurnOff
            name={name}
            stops="These games and their ending-soon reminders stop posting in this server."
            unsaved={dirty}
            disabled={off}
            pingsOff={pings && !scattered(section) ? () => void run(key, toChange(section, { ...saved, ping: "none", reminderPing: false, postCurrent: "no" })) : undefined}
            fewer={on.length > 1 ? () => launchers.current?.querySelector("input")?.focus() : undefined}
            turnOff={() => {
              setOpened(false);
              void run(key, { kind: "section.off", section: section.id as Save["section"] });
            }}
          />
        ) : (
          <Button variant={closed ? "primary" : "secondary"} size="sm" aria-expanded={!closed} aria-label={`${closed ? "Set up" : "Close"} ${name}`} disabled={dirty} onClick={() => setOpened(closed)}>
            {closed ? "Set up" : "Close"}
          </Button>
        )
      }
    >
      <fieldset disabled={off} hidden={closed} className="min-w-0">
        <legend className="sr-only">{name} settings</legend>
        <div ref={launchers} className="mb-6" role="group" aria-label={`${name} launchers`}>
          <p className="mb-2 font-semibold">Launchers</p>
          <div className="grid gap-2 sm:grid-cols-2 xl:grid-cols-3">
            {section.launchers.map((l) => (
              <Check
                key={l.id}
                checked={f.launchers.includes(l.id)}
                onChange={() =>
                  change({
                    launchers: toggled(
                      section.launchers.map((x) => x.id),
                      f.launchers,
                      l.id,
                    ),
                  })
                }
              >
                <StoreMark name={cleanName(l.name)} emoji={launcherEmoji(l.id)} size={20} className="[&>span]:whitespace-normal" />
              </Check>
            ))}
          </div>
        </div>
        <div className="grid gap-5 sm:grid-cols-2">
          <Field
            label="Channel"
            hint={
              tooMany
                ? `This would make ${channels.length} channels. A server can use ${MAX_CHANNELS}, so pick one that’s already used.`
                : scattered(section)
                  ? "These launchers post in different channels now. Saving moves them all to this one."
                  : undefined
            }
          >
            {(i) => <ChannelSelect {...i} guild={guild} value={f.channelId} onChange={(channelId) => change({ channelId })} />}
          </Field>
          <Field label="Ping role">
            {(i) => (
              <RoleSelect
                {...i}
                guild={guild}
                value={f.ping}
                onChange={(ping) => change({ ping })}
                first={
                  section.on
                    ? [
                        { value: "none", label: "No ping" },
                        { value: "own", label: "Each launcher’s own" },
                      ]
                    : [{ value: "none", label: "No ping" }]
                }
              />
            )}
          </Field>
          <Field label="Ending-soon reminder">
            {(i) => (
              <Select {...i} value={String(f.reminderHours)} onChange={(v) => change({ reminderHours: Number(v), reminderPing: v !== "0" && f.reminderPing })} options={REMINDERS.map((h) => ({ value: String(h), label: REMINDER_LABEL[h]! }))} />
            )}
          </Field>
          <div className="flex flex-col justify-end">
            <Check checked={f.reminderPing} disabled={f.reminderHours === 0} onChange={() => change({ reminderPing: !f.reminderPing })}>
              Ping with the reminder
            </Check>
          </div>
          <Field label="Post current games now">
            {(i) => (
              <Select {...i} value={f.postCurrent} onChange={(postCurrent) => change({ postCurrent })} options={POST_CURRENT.map((p) => ({ value: p, label: POST_CURRENT_LABEL[p] }))} />
            )}
          </Field>
        </div>
      </fieldset>
      {!section.on && !closed && !dirty && f.channelId === "" && <p className="mt-5 text-muted-foreground">Pick a channel to turn this on.</p>}
      <SaveBar cardKey={key} dirty={dirty} moved={moved} differences={differences(sectionFacts(guild, section, f), sectionFacts(guild, section, saved))} saveLabel={section.on ? "Save" : "Turn on"} onSave={save} />
      <Answer cardKey={key} onContinue={save} />
      {section.on && (
        <details className="mt-6 border-t pt-4">
          <summary className="cursor-pointer py-1 font-semibold">Launcher pings</summary>
          <ul className="mt-3 space-y-4">
            {on.map((l) => (
              <LauncherPing key={l.id} launcher={l} />
            ))}
          </ul>
        </details>
      )}
    </Card>
  );
}

function LauncherPing({ launcher }: { launcher: Launcher }) {
  const key = `ping:${launcher.id}`;
  const { guild, saved, value, dirty, moved, off, set, run } = useCard<string>(key);
  const name = cleanName(launcher.name);
  const save = () => void run(key, { kind: "launcher.ping", launcher: launcher.id, roleId: value || null });
  return (
    <li>
      <fieldset disabled={off} className="grid min-w-0 items-center gap-2 sm:grid-cols-[15rem_1fr]">
        <legend className="sr-only">{name} ping</legend>
        <StoreMark name={name} emoji={launcherEmoji(launcher.id)} size={20} className="font-medium" />
        <RoleSelect guild={guild} value={value} onChange={(v) => set(key, v)} first={[{ value: "", label: "No ping" }]} label={`${name} ping role`} />
      </fieldset>
      <SaveBar cardKey={key} dirty={dirty} moved={moved} differences={[{ label: "Ping", mine: roleName(guild, value || null), now: roleName(guild, saved || null) }]} onSave={save} />
      <Answer cardKey={key} onContinue={save} />
    </li>
  );
}
