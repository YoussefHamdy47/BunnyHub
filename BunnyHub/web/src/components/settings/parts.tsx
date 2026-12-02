"use client";

import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { Bunny } from "@/components/ui/bunny";
import { savingText } from "@/lib/skeleton";
import { Button, Spinner } from "@/components/ui/button";
import { Select, type Option } from "@/components/ui/select";
import { channelName, cleanName, roleName, type Difference } from "@/lib/settings";
import { cn } from "@/lib/utils";
import type { Guild } from "@/server/bot-api/schemas";
import { useSettings, type Parts } from "./provider";

/** A card of settings: its own form, its own Save, its own answer. */
export function Card({ id, title, on, aside, closed, children }: { id: string; title: string; on?: boolean; aside?: ReactNode; closed?: boolean; children: ReactNode }) {
  return (
    <section id={id} aria-labelledby={`${id}-title`} data-tint="" className={cn("mb-6 scroll-mt-24 rounded-xl border p-5", closed ? "bg-surface sm:px-7" : "dash-panel sm:p-7")}>
      <header className={cn("flex flex-wrap items-center gap-x-4 gap-y-3", !closed && "mb-5")}>
        <h2 id={`${id}-title`} className="heading text-3xl">
          {title}
        </h2>
        {on !== undefined && <OnOff on={on} />}
        {aside && <div className="ml-auto">{aside}</div>}
      </header>
      {children}
    </section>
  );
}

export function OnOff({ on, words = ["On", "Off"] }: { on: boolean; words?: [string, string] }) {
  return <span className={cn("shrink-0 rounded-full border px-2.5 py-0.5 text-sm font-semibold", on ? "border-primary bg-primary text-primary-foreground" : "border-border-strong bg-surface-2 text-muted-foreground")}>{on ? words[0] : words[1]}</span>;
}

export function Field({ label, hint, children }: { label: string; hint?: ReactNode; children: (ids: { id: string; describedBy?: string }) => ReactNode }) {
  const id = useId();
  return (
    <div className="min-w-0">
      <label htmlFor={id} className="mb-1.5 block font-semibold">
        {label}
      </label>
      {children({ id, describedBy: hint ? `${id}-hint` : undefined })}
      {hint && (
        <p id={`${id}-hint`} className="mt-1.5 text-sm text-muted-foreground">
          {hint}
        </p>
      )}
    </div>
  );
}

type Ids = { id?: string; describedBy?: string; label?: string };

export function ChannelSelect({ guild, value, onChange, ...ids }: Ids & { guild: Guild; value: string; onChange: (v: string) => void }) {
  const options: Option[] = guild.channels.map((c) => ({
    value: c.id,
    label: `#${cleanName(c.name)}`,
    person: true,
    disabled: !c.canPost && c.id !== value,
    note: c.canPost ? (c.announcement ? "Announcement channel" : undefined) : reason(c.reason),
  }));
  if (value && !guild.channels.some((c) => c.id === value)) options.unshift({ value, label: channelName(guild, value) });
  return <Select {...ids} value={value} onChange={onChange} options={options} placeholder="Pick a channel" />;
}

/** `first`: the choices before the roles. */
export function RoleSelect({ guild, value, onChange, first, ...ids }: Ids & { guild: Guild; value: string; onChange: (v: string) => void; first: Option[] }) {
  const options: Option[] = [
    ...first,
    ...guild.roles.map((r) => ({ value: r.id, label: `@${cleanName(r.name)}`, color: r.color, person: true, disabled: !r.canPing && r.id !== value, note: r.canPing ? undefined : reason(r.reason) })),
  ];
  if (!options.some((o) => o.value === value)) options.splice(first.length, 0, { value, label: roleName(guild, value) });
  return <Select {...ids} value={value} onChange={onChange} options={options} />;
}

const reason = (text: string | null) => (text ? cleanName(text, 400) : "BunnyNexus can’t use it.");

/** Every channel and role that can't be picked, with the bot's reason in full. */
export function CantUse({ guild, roles = true }: { guild: Guild; roles?: boolean }) {
  const channels = guild.channels.filter((c) => !c.canPost);
  const list = roles ? guild.roles.filter((r) => !r.canPing) : [];
  if (channels.length + list.length === 0) return null;
  return (
    <details className="mb-6 rounded-lg border bg-surface px-5 py-3">
      <summary className="cursor-pointer py-1 font-semibold">
        {roles ? "Channels and roles that can’t be used" : "Channels that can’t be used"} ({channels.length + list.length})
      </summary>
      <ul className="mt-2 space-y-3 pb-2">
        {channels.map((c) => (
          <Reason key={c.id} name={`#${cleanName(c.name)}`} reason={reason(c.reason)} />
        ))}
        {list.map((r) => (
          <Reason key={r.id} name={`@${cleanName(r.name)}`} reason={reason(r.reason)} />
        ))}
      </ul>
    </details>
  );
}

function Reason({ name, reason }: { name: string; reason: string }) {
  return (
    <li className="wrap-anywhere">
      <bdi className="font-semibold">{name}</bdi>
      <span className="block text-muted-foreground">{reason}</span>
    </li>
  );
}

export function Check({ checked, onChange, disabled, children }: { checked: boolean; onChange: () => void; disabled?: boolean; children: ReactNode }) {
  return (
    <label className={cn("flex min-h-11 items-center gap-3 rounded-md border px-3 py-2 font-medium", checked ? "border-primary bg-surface" : "bg-surface-2/60", disabled && "opacity-60")}>
      <input type="checkbox" checked={checked} onChange={onChange} disabled={disabled} className="size-5 shrink-0 accent-primary" />
      <span className="flex min-w-0 items-center gap-2">{children}</span>
    </label>
  );
}

/** The bot's answer for one card, next to it. */
export function Answer({ cardKey, onContinue, parts }: { cardKey: string; onContinue?: () => void; parts?: (p: Parts) => ReactNode }) {
  const { notices, login, check, reload, busy, locked } = useSettings();
  const n = notices[cardKey];
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    // Save is gone once it worked: keyboard focus goes to the answer instead of the top of the page.
    if (n && document.activeElement === document.body) box.current?.focus({ preventScroll: true });
  }, [n]);
  return (
    <>
      {busy === cardKey && <Working what={savingText(cardKey)} />}
    <div ref={box} tabIndex={-1} role={n?.tone === "bad" ? "alert" : "status"} className={n ? "mt-5" : undefined}>
      {n && (
        <div data-tone={n.tone} className="notice rounded-lg px-4 py-3">
          {n.tone === "good" && <p className="font-semibold">Saved</p>}
          <p className="whitespace-pre-line wrap-anywhere">{n.text}</p>
          {n.parts && parts?.(n.parts)}
          {n.action === "login" && (
            <Button size="sm" className="mt-3" onClick={login}>
              Log in again
            </Button>
          )}
          {n.action === "reload" && (
            <Button size="sm" className="mt-3" onClick={reload}>
              Reload
            </Button>
          )}
          {n.action === "check" && (
            <Button size="sm" variant="secondary" className="mt-3" onClick={() => void check(cardKey)} disabled={busy !== null}>
              Check again
            </Button>
          )}
          {n.action === "continue" && onContinue && (
            <Button size="sm" className="mt-3" onClick={onContinue} disabled={busy !== null || !!locked}>
              Continue
            </Button>
          )}
        </div>
      )}
    </div>
    </>
  );
}

/** A change that takes a while, such as Set Up Everything. */
function Working({ what }: { what: string }) {
  const [shown, setShown] = useState(false);
  useEffect(() => {
    const t = setTimeout(() => setShown(true), 1_200);
    return () => clearTimeout(t);
  }, []);
  return (
    <div role="status">
      {shown && (
        <div className="pop-in mt-5 flex items-center gap-5 rounded-lg border bg-surface px-5 py-3">
          <Bunny className="w-20 shrink-0" />
          <div>
            <p className="font-semibold">{what}</p>
            <p>Keep this page open.</p>
          </div>
        </div>
      )}
    </div>
  );
}

/** Save and Discard, shown only with unsaved changes; or the differences when the saved values moved meanwhile. */
export function SaveBar({ cardKey, dirty, moved, differences, saveLabel = "Save", onSave }: { cardKey: string; dirty: boolean; moved: boolean; differences: Difference[]; saveLabel?: string; onSave: () => void }) {
  const { discard, busy, locked } = useSettings();
  if (!dirty) return null;
  const working = busy === cardKey;
  const save = (
    <Button variant={moved ? "secondary" : "primary"} onClick={onSave} disabled={!!locked || busy !== null} aria-busy={working}>
      {working && <Spinner />} {working ? "Saving" : moved ? "Use mine" : saveLabel}
    </Button>
  );
  if (moved)
    return (
      <div className="mt-6 rounded-lg border border-border-strong bg-surface p-4">
        <p className="font-semibold">These settings changed since you opened this page.</p>
        <div className="mt-3 overflow-x-auto">
          <table className="w-full min-w-72 text-left">
            <thead>
              <tr className="text-sm text-muted-foreground">
                <th scope="col" className="py-1.5 pr-4 font-medium">
                  <span className="sr-only">Setting</span>
                </th>
                <th scope="col" className="py-1.5 pr-4 font-medium">
                  Mine
                </th>
                <th scope="col" className="py-1.5 font-medium">
                  New settings
                </th>
              </tr>
            </thead>
            <tbody>
              {differences.map((d) => (
                <tr key={d.label} className="border-t align-top">
                  <th scope="row" className="py-2 pr-4 font-medium text-muted-foreground">
                    {d.label}
                  </th>
                  <td className="py-2 pr-4 wrap-anywhere">
                    <bdi>{d.mine}</bdi>
                  </td>
                  <td className="py-2 wrap-anywhere">
                    <bdi>{d.now}</bdi>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <div className="mt-4 flex flex-wrap gap-3">
          {save}
          <Button variant="secondary" onClick={() => discard(cardKey)} disabled={busy !== null}>
            Use the new settings
          </Button>
        </div>
      </div>
    );
  return (
    <div className="mt-6 flex flex-wrap items-center gap-3">
      {save}
      <Button variant="secondary" onClick={() => discard(cardKey)} disabled={busy !== null}>
        Discard
      </Button>
      <span className="text-muted-foreground">Unsaved changes</span>
    </div>
  );
}
