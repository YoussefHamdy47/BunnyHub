"use client";

import { Check, Eye } from "lucide-react";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { LauncherIcon } from "@/components/games/launcher-icon";
import { Button, Spinner } from "@/components/ui/button";
import { launcherEmoji } from "@/lib/settings";
import { cn } from "@/lib/utils";
import { Answer } from "./parts";
import { useSettings } from "./provider";

/** Parts every settings panel is made of. */

/** The panel's bar: the bot's answers, then what Save will do, or the question when leaving with unsaved changes. */
export function PanelBar({ keys, onContinue, asking, onKeep, onDiscard, moved, sentence, muted, children }: { keys: string[]; onContinue: () => void; asking: boolean; onKeep: () => void; onDiscard: () => void; moved?: ReactNode; sentence: string; muted: boolean; children: ReactNode }) {
  const { notices, busy } = useSettings();
  return (
    <>
      <div className="[&_.notice]:mt-0 [&_.notice]:mb-3.5 [&>div]:mt-0">{keys.map((k) => (notices[k] || busy === k ? <Answer key={k} cardKey={k} onContinue={onContinue} /> : null))}</div>
      {asking ? (
        <div role="alertdialog" aria-label="Unsaved changes" className="flex flex-wrap items-center gap-3">
          <p className="min-w-0 flex-1 basis-56 font-semibold">Discard your changes?</p>
          <AutoFocus>
            <Button variant="secondary" onClick={onKeep}>
              Keep editing
            </Button>
          </AutoFocus>
          <Button onClick={onDiscard}>Discard</Button>
        </div>
      ) : (
        (moved ?? (
          <div className="flex flex-wrap items-center gap-x-4 gap-y-3">
            <p role="status" className={cn("min-w-0 flex-1 basis-64 wrap-anywhere", muted && "text-muted-foreground")}>
              {sentence}
            </p>
            <div className="flex gap-3 max-sm:w-full max-sm:[&>button]:flex-1">{children}</div>
          </div>
        ))
      )}
    </>
  );
}

export function SaveButton({ label, working, disabled, onClick }: { label: string; working: boolean; disabled: boolean; onClick: () => void }) {
  return (
    <Button onClick={onClick} disabled={disabled} aria-busy={working}>
      {working && <Spinner />} {working ? "Saving" : label}
    </Button>
  );
}

/** The form, and the preview that stays in view beside it. On a phone the preview is behind a button, unless `shown`. */
export function Split({ form, preview, shown }: { form: ReactNode; preview: ReactNode; shown?: boolean }) {
  const [open, setOpen] = useState(!!shown);
  return (
    <div className="grid gap-8 lg:grid-cols-[minmax(0,1fr)_minmax(0,25rem)]">
      {form}
      <div className={cn("min-w-0", shown && "max-lg:order-first")}>
        <Button variant="secondary" className="w-full lg:hidden" aria-expanded={open} onClick={() => setOpen(!open)}>
          <Eye className="size-4" aria-hidden /> {open ? "Hide preview" : "Preview"}
        </Button>
        <div className={cn("lg:sticky lg:top-0 lg:block", open ? "max-lg:mt-4" : "hidden")}>{preview}</div>
      </div>
    </div>
  );
}

/** A picture of Discord: how the post will look. Nothing in it can be pressed. */
export function PreviewFrame({ said, channel, children }: { said: string; channel: string; children: ReactNode }) {
  return (
    <section aria-label="Preview">
      <h3 className="heading mb-3 flex min-h-9 items-center gap-2 text-2xl max-lg:hidden">
        <Eye className="size-5 text-muted-foreground" aria-hidden /> Preview
      </h3>
      <p className="sr-only">{said}</p>
      <div className="overflow-hidden rounded-xl border-2 border-dashed border-border-strong bg-[#1a1a1e]">
        <p className="flex items-center gap-3 border-b border-[#97979f]/15 px-4 py-2.5 text-sm text-[#dfe0e2]" aria-hidden>
          <bdi className="min-w-0 flex-1 truncate font-semibold">{channel}</bdi>
          <span className="shrink-0 rounded-full bg-[#97979f]/20 px-2 py-0.5 text-xs font-semibold lg:hidden">Preview</span>
        </p>
        <div className="max-h-[calc(100dvh-17rem)] overflow-y-auto max-lg:max-h-none">
          <div inert className="preview-post">
            {children}
          </div>
        </div>
      </div>
    </section>
  );
}

export function Step({ title, aside, children }: { title: string; aside?: ReactNode; children: ReactNode }) {
  return (
    <section>
      <div className="mb-3 flex min-h-9 items-center justify-between gap-4">
        <h3 className="heading text-2xl">{title}</h3>
        {aside}
      </div>
      {children}
    </section>
  );
}

export function Small({ onClick, children }: { onClick: () => void; children: ReactNode }) {
  return (
    <button type="button" onClick={onClick} className="min-h-9 rounded-md px-3 font-semibold text-primary-text transition-colors hover:bg-foreground/10 disabled:opacity-60">
      {children}
    </button>
  );
}

/** A launcher to tick. */
export function Tile({ id, name, on, onChange }: { id: string; name: string; on: boolean; onChange: () => void }) {
  return (
    <label className="tile relative flex min-h-24 cursor-pointer flex-col items-center justify-center gap-2 rounded-lg border px-2 py-3 text-center">
      <input type="checkbox" checked={on} onChange={onChange} className="sr-only" />
      <LauncherIcon id={id} emoji={launcherEmoji(id)} size={36} className="size-9" />
      <span className="text-sm leading-tight font-semibold">{name}</span>
      <span className="tile-tick absolute top-1.5 right-1.5 grid size-5 place-items-center rounded-full" aria-hidden>
        <Check className="size-3.5" strokeWidth={3} />
      </span>
    </label>
  );
}

export function Radio({ name, label, on, onChange, picture }: { name: string; label: string; on: boolean; onChange: () => void; picture?: ReactNode }) {
  return (
    <label className={cn("tile relative flex min-h-12 cursor-pointer gap-2.5 rounded-lg border px-3.5 py-2 font-semibold", picture ? "flex-col py-3.5" : "items-center")}>
      {picture}
      <span className="flex items-center gap-2.5">
        <input type="radio" name={name} checked={on} onChange={onChange} className="size-4.5 shrink-0 accent-primary" />
        {label}
      </span>
    </label>
  );
}

/** Keyboard focus goes to the safe answer. */
export function AutoFocus({ children }: { children: ReactNode }) {
  const box = useRef<HTMLSpanElement>(null);
  useEffect(() => box.current?.querySelector("button")?.focus(), []);
  return <span ref={box}>{children}</span>;
}
