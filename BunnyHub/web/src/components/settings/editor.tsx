"use client";

import { ChevronDown } from "lucide-react";
import { useEffect, useId, useRef, type ReactNode } from "react";
import { DiscordPreview, Mention } from "@/components/games/discord-preview";
import { LauncherIcon } from "@/components/games/launcher-icon";
import { Button } from "@/components/ui/button";
import { Picker } from "@/components/ui/picker";
import { Select } from "@/components/ui/select";
import { Sheet } from "@/components/ui/sheet";
import {
  alertChannels,
  changeSentence,
  channelChoices,
  channelName,
  cleanName,
  differences,
  launcherEmoji,
  MAX_CHANNELS,
  POST_CURRENT,
  POST_CURRENT_LABEL,
  REMINDER_LABEL,
  REMINDERS,
  roleChoices,
  roleName,
  savedForm,
  scattered,
  sectionFacts,
  sectionNeedsSave,
  sectionName,
  same,
  startForm,
  toggled,
  type Launcher,
  type Section,
  type SectionForm,
} from "@/lib/settings";
import { partText, runChain, type Step as Save1 } from "@/lib/chain";
import type { Change } from "@/lib/write-input";
import type { Sample } from "@/lib/sample";
import { HUE_ICON, IconTile } from "./icons";
import { PanelBar, PreviewFrame, Radio, SaveButton, Small, Split, Step, Tile } from "./panel";
import { Check as Tick, Moved } from "./parts";
import { Blocked, useSettings } from "./provider";

type Save = Extract<Change, { kind: "section.save" }>;
export type Samples = Record<string, Sample>;

export function sectionChange(section: Section, f: SectionForm): Save {
  return {
    kind: "section.save",
    section: section.id as Save["section"],
    channelId: f.channelId,
    roleId: f.ping === "none" || f.ping === "own" ? null : f.ping,
    launchers: f.launchers,
    reminderHours: f.reminderHours as Save["reminderHours"],
    reminderPing: f.reminderHours !== 0 && f.reminderPing,
    // A section that's off has no pings to keep.
    keepLauncherPings: section.on && f.ping === "own",
    postCurrent: f.postCurrent as Save["postCurrent"],
  };
}

const pingKey = (l: Launcher) => `ping:${l.id}`;

/** Everything about one section being edited: the form as shown, what was touched, and the launchers' own pings. */
export function useSection(section: Section) {
  const s = useSettings();
  const key = `section:${section.id}`;
  const entry = s.drafts[key];
  const saved = savedForm(s.guild, key) as SectionForm;
  const pings = section.launchers.flatMap((l) => {
    const d = s.drafts[pingKey(l)];
    const now = l.roleId ?? "";
    return d && d.draft !== now ? [{ l, key: pingKey(l), roleId: d.draft as string, now, moved: d.base !== now }] : [];
  });
  const form = entry ? (entry.draft as SectionForm) : startForm(s.guild, section);
  // A launcher's own ping that isn't saved yet: the choice it belongs to stays chosen.
  const f = !entry && pings.length > 0 ? { ...form, ping: "own" } : form;
  const touched = !!entry && !same(entry.draft, saved);
  return { ...s, key, f, saved, pings, touched, moved: touched && section.on && !same(entry.base, saved), unsaved: touched || pings.length > 0, off: !!s.locked || s.busy !== null, keys: [key, ...section.launchers.map(pingKey)] };
}

/** The panel for one section. */
export function SectionEditor({ section, samples, now, asking, setAsking, onLeave, focusLaunchers }: { section: Section; samples: Samples; now: number; asking: boolean; setAsking: (v: boolean) => void; onLeave: () => void; focusLaunchers: boolean }) {
  const e = useSection(section);
  const { guild, f, key, saved, off, busy } = e;
  const name = sectionName(section);
  const Icon = HUE_ICON[section.id];
  const tiles = useRef<HTMLDivElement>(null);
  const working = busy !== null && e.keys.includes(busy);
  const mode = f.ping === "none" || f.ping === "own" ? f.ping : "one";
  const change = (part: Partial<SectionForm>) => {
    const next = { ...f, ...part };
    // Only asked when it can matter, so it can't be left behind by an earlier choice.
    if (section.on && next.channelId === saved.channelId) next.postCurrent = "auto";
    e.set(key, next);
  };
  const dropPings = (ids?: string[]) => section.launchers.filter((l) => !ids || !ids.includes(l.id)).forEach((l) => e.drafts[pingKey(l)] && e.discard(pingKey(l)));
  const channels = alertChannels(guild, { section: section.id, channelId: f.channelId });
  const tooMany = f.channelId !== "" && channels.length > MAX_CHANNELS;
  const posting = f.channelId !== "" && (!section.on || f.channelId !== saved.channelId);
  const sentence = changeSentence(guild, section, f, e.pings.map((p) => ({ name: cleanName(p.l.name), roleId: p.roleId })));

  useEffect(() => {
    if (focusLaunchers) tiles.current?.querySelector("input")?.focus();
  }, [focusLaunchers]);

  const discard = () => e.keys.forEach((k) => (e.drafts[k] || e.notices[k]) && e.discard(k));

  async function save() {
    if (!f.channelId) return e.tell(key, { tone: "bad", text: "Pick a channel first." });
    if (f.launchers.length === 0) return e.tell(key, { tone: "bad", text: "Pick at least one launcher. To stop everything, use the switch." });
    if (f.ping === "") return e.tell(key, { tone: "bad", text: "Pick the role to ping." });
    // A launcher's own ping is a save of its own, after the section's.
    const steps: Save1[] = sectionNeedsSave(section, f) ? [{ key, what: name, change: sectionChange(section, f), draft: f }] : [];
    for (const p of e.pings) steps.push({ key: p.key, what: `${cleanName(p.l.name)}’s ping`, change: { kind: "launcher.ping", launcher: p.l.id, roleId: p.roleId || null } });
    const r = await runChain(steps, (x) => e.run(x.key, x.change, x.draft));
    if (!r.ok) {
      const part = partText(r);
      if (part) e.also(r.left[0]!.key, part);
      return;
    }
    e.drop(key);
    e.done(section.id, name);
    onLeave();
  }

  const ask = () => {
    if (asking) return setAsking(false);
    // A save under way goes on; its answer shows on the row.
    if (e.unsaved && !working) return setAsking(true);
    if (!working) discard();
    onLeave();
  };

  const movedPing = e.pings.find((p) => p.moved);
  const moved = e.moved ? (
    <Moved cardKey={key} differences={differences(sectionFacts(guild, section, f), sectionFacts(guild, section, saved))} onSave={() => void save()} />
  ) : movedPing ? (
    <Moved
      cardKey={movedPing.key}
      differences={[{ label: `${cleanName(movedPing.l.name)} ping`, mine: roleName(guild, movedPing.roleId || null), now: roleName(guild, movedPing.now || null) }]}
      onSave={() => void save()}
    />
  ) : undefined;

  return (
    <Sheet
      title={name}
      hue={section.id}
      wide
      icon={Icon && <IconTile icon={Icon} on={section.on} />}
      onAsk={ask}
      footer={
        <PanelBar
          keys={e.keys}
          onContinue={() => void save()}
          asking={asking}
          onKeep={() => setAsking(false)}
          onDiscard={() => {
            discard();
            onLeave();
          }}
          moved={moved}
          sentence={sentence || (f.ping === "" ? "Pick the role to ping." : mode === "own" && saved.ping !== "own" ? "Pick a role for a launcher." : "No changes")}
          muted={!sentence}
        >
          {e.unsaved && (
            <Button variant="secondary" onClick={discard} disabled={busy !== null}>
              Discard
            </Button>
          )}
          <SaveButton label={section.on ? "Save" : "Turn on"} working={working} disabled={off || tooMany || (section.on && !sentence)} onClick={() => void save()} />
        </PanelBar>
      }
    >
      <Blocked />
      <Split
        form={<fieldset disabled={off} className="min-w-0 space-y-8">
          <legend className="sr-only">{name}</legend>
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
            {tooMany && (
              <p role="alert" className="mt-2 text-bad">
                That would make {channels.length} free-game channels. A server can use {MAX_CHANNELS}, so pick one that’s already used.
              </p>
            )}
            {scattered(section) && <p className="mt-2 text-muted-foreground">Its launchers post in different channels now. Saving moves them all here.</p>}
          </Step>

          <Step
            title="Which launchers?"
            aside={
              <span className="flex gap-1">
                <Small onClick={() => change({ launchers: section.launchers.map((l) => l.id) })}>All</Small>
                <Small
                  onClick={() => {
                    dropPings();
                    change({ launchers: [] });
                  }}
                >
                  None
                </Small>
              </span>
            }
          >
            <div ref={tiles} role="group" aria-label="Launchers" className="grid grid-cols-2 gap-2.5 sm:grid-cols-3">
              {section.launchers.map((l) => (
                <Tile
                  key={l.id}
                  id={l.id}
                  name={cleanName(l.name)}
                  on={f.launchers.includes(l.id)}
                  onChange={() => {
                    const launchers = toggled(section.launchers.map((x) => x.id), f.launchers, l.id);
                    dropPings(launchers);
                    change({ launchers });
                  }}
                />
              ))}
            </div>
            {f.launchers.length === 0 && <p className="mt-2 text-bad">Pick at least one.</p>}
          </Step>

          <Step title="Who gets pinged?">
            <div role="radiogroup" aria-label="Who gets pinged?" className="grid gap-2.5 sm:grid-cols-3">
              {(
                [
                  ["none", "Nobody"],
                  ["one", "One role"],
                  ["own", "A role per launcher"],
                ] as const
              ).map(([m, label]) => (
                <Radio
                  key={m}
                  name="ping"
                  label={label}
                  on={mode === m}
                  onChange={() => {
                    if (m !== "own") dropPings();
                    const usual = saved.ping !== "none" && saved.ping !== "own" ? saved.ping : "";
                    change({ ping: m === "one" ? usual : m });
                  }}
                />
              ))}
            </div>
            {mode === "one" && (
              <div className="pop-in mt-3">
                <Picker key="one" label="Role to ping" value={f.ping} onChange={(ping) => change({ ping })} options={roleChoices(guild, f.ping)} placeholder="Pick a role" none="This server has no roles yet." startOpen={f.ping === ""} disabled={off} />
              </div>
            )}
            {mode === "own" && (
              <ul className="pop-in mt-3 space-y-3">
                {section.launchers
                  .filter((l) => f.launchers.includes(l.id))
                  .map((l) => {
                    const d = e.drafts[pingKey(l)];
                    const value = d ? (d.draft as string) : (l.on ? (l.roleId ?? "") : "");
                    return (
                      <li key={l.id} className="grid items-start gap-x-4 gap-y-1.5 sm:grid-cols-[11rem_1fr]">
                        <span className="flex min-h-12 items-center gap-2.5 font-medium max-sm:min-h-0">
                          <LauncherIcon id={l.id} emoji={launcherEmoji(l.id)} size={22} className="size-5.5" />
                          <span className="min-w-0">{cleanName(l.name)}</span>
                        </span>
                        <Picker
                          label={`${cleanName(l.name)} role`}
                          value={value}
                          onChange={(v) => e.set(pingKey(l), v)}
                          options={[{ value: "", label: "Nobody", group: "" }, ...roleChoices(guild, value)]}
                          placeholder="Nobody"
                          none="This server has no roles yet."
                          disabled={off}
                        />
                      </li>
                    );
                  })}
              </ul>
            )}
          </Step>

          <details className="group rounded-lg border bg-surface">
            <summary className="flex min-h-12 cursor-pointer list-none items-center gap-2 rounded-lg px-4 font-semibold [&::-webkit-details-marker]:hidden">
              <ChevronDown className="size-4 text-muted-foreground transition-transform group-open:rotate-180" aria-hidden /> More options
            </summary>
            <div className="space-y-4 border-t p-4">
              <Labelled label="Ending-soon reminder">
                {(id) => <Select id={id} value={String(f.reminderHours)} onChange={(v) => change({ reminderHours: Number(v), reminderPing: v !== "0" && f.reminderPing })} options={REMINDERS.map((h) => ({ value: String(h), label: REMINDER_LABEL[h]! }))} />}
              </Labelled>
              {f.reminderHours !== 0 && (
                <Tick checked={f.reminderPing} onChange={() => change({ reminderPing: !f.reminderPing })}>
                  Ping with the reminder
                </Tick>
              )}
              {posting && (
                <Labelled label="Post the games that are free now">
                  {(id) => <Select id={id} value={f.postCurrent} onChange={(postCurrent) => change({ postCurrent })} options={POST_CURRENT.map((p) => ({ value: p, label: POST_CURRENT_LABEL[p] }))} />}
                </Labelled>
              )}
            </div>
          </details>
        </fieldset>}
        preview={<Preview section={section} f={f} samples={samples} now={now} channel={f.channelId ? channelName(guild, f.channelId) : "#your-channel"} mention={mention(f, e.drafts)} />}
      />
    </Sheet>
  );

  function mention(form: SectionForm, drafts: typeof e.drafts) {
    const shown = pickSample(section, form, samples);
    const l = section.launchers.find((x) => x.id === shown?.id);
    const id = mode === "none" ? "" : mode === "one" ? form.ping : l ? ((drafts[pingKey(l)]?.draft as string | undefined) ?? (l.on ? (l.roleId ?? "") : "")) : "";
    const role = id ? guild.roles.find((r) => r.id === id) : undefined;
    return role ? { name: cleanName(role.name), color: role.color } : null;
  }
}

/** A free game from one of the chosen launchers, the first that has one. */
function pickSample(section: Section, f: SectionForm, samples: Samples): { id: string; sample: Sample } | null {
  for (const l of section.launchers) if (f.launchers.includes(l.id) && samples[l.id]) return { id: l.id, sample: samples[l.id]! };
  return null;
}

function Preview({ section, f, samples, now, channel, mention }: { section: Section; f: SectionForm; samples: Samples; now: number; channel: string; mention: { name: string; color: number } | null }) {
  const shown = pickSample(section, f, samples);
  return (
    <PreviewFrame channel={channel} said={f.launchers.length === 0 ? "Nothing would be posted." : `A post in ${channel}${mention ? `, pinging @${mention.name}` : ", pinging nobody"}${shown ? `: ${shown.sample.game.postTitle}` : ""}.`}>
      {shown ? (
        <DiscordPreview game={shown.sample.game} art={shown.sample.art} now={now} reference={shown.sample.reference} inviteUrl={null} supportUrl={null} mention={mention} whole />
      ) : (
        <div className="px-4 py-5 text-[#dfe0e2]">
          <p className="font-medium">BunnyNexus</p>
          {mention && f.launchers.length > 0 && <Mention name={mention.name} />}
          <div className="mt-2 grid aspect-[16/9] place-items-center rounded-lg border border-[#97979f]/[0.12] bg-[#242429] px-6 text-center text-sm text-[#b5b6bd]">{f.launchers.length === 0 ? "Nothing would be posted." : "Nothing is free on these launchers now. The next game shows here."}</div>
        </div>
      )}
    </PreviewFrame>
  );
}

function Labelled({ label, children }: { label: string; children: (id: string) => ReactNode }) {
  const id = useId();
  return (
    <div>
      <label htmlFor={id} className="mb-1.5 block font-semibold">
        {label}
      </label>
      {children(id)}
    </div>
  );
}
