"use client";

import { X } from "lucide-react";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { Bunny } from "@/components/ui/bunny";
import { Button, Spinner } from "@/components/ui/button";
import type { Difference } from "@/lib/settings";
import { savingText } from "@/lib/skeleton";
import { cn } from "@/lib/utils";
import { useSettings, type Parts } from "./provider";

export function Check({ checked, onChange, disabled, children }: { checked: boolean; onChange: () => void; disabled?: boolean; children: ReactNode }) {
  return (
    <label className={cn("flex min-h-11 items-center gap-3 rounded-md border px-3 py-2 font-medium", checked ? "border-primary bg-surface" : "bg-surface-2/60", disabled && "opacity-60")}>
      <input type="checkbox" checked={checked} onChange={onChange} disabled={disabled} className="size-5 shrink-0 accent-primary" />
      <span className="flex min-w-0 items-center gap-2">{children}</span>
    </label>
  );
}

/** The bot's answer for one part, next to it. It stays until it's dealt with or closed. */
export function Answer({ cardKey, onContinue, parts }: { cardKey: string; onContinue?: () => void; parts?: (p: Parts) => ReactNode }) {
  const { notices, login, check, reload, tell, busy, locked } = useSettings();
  const n = notices[cardKey];
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    // What was pressed may be gone: keyboard focus goes to the answer instead of the top of the page.
    if (n && document.activeElement === document.body) box.current?.focus({ preventScroll: true });
  }, [n]);
  return (
    <>
      {busy === cardKey && <Working what={savingText(cardKey)} />}
      <div ref={box} tabIndex={-1} role={n?.tone === "bad" ? "alert" : "status"} className={n ? "mt-3.5" : undefined}>
        {n && (
          <div data-tone={n.tone} className="notice flex gap-3 rounded-lg px-4 py-3">
            <div className="min-w-0 flex-1">
              {n.text && <p className="whitespace-pre-line wrap-anywhere">{n.text}</p>}
              {n.also && <p className={cn("wrap-anywhere", n.text && "mt-1.5")}>{n.also}</p>}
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
            {!n.action && busy === null && (
              <button type="button" aria-label="Dismiss" onClick={() => tell(cardKey, null)} className="-my-1 -mr-2 grid size-9 shrink-0 place-items-center rounded-md transition-colors hover:bg-foreground/10">
                <X className="size-4" aria-hidden />
              </button>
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
        <div className="pop-in my-3.5 flex items-center gap-5 rounded-lg border bg-surface px-5 py-3">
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

/** The saved values moved meanwhile: what differs, and which to keep. */
export function Moved({ cardKey, differences, onSave }: { cardKey: string; differences: Difference[]; onSave: () => void }) {
  const { discard, busy, locked } = useSettings();
  const working = busy === cardKey;
  return (
    <div>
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
        <Button variant="secondary" onClick={onSave} disabled={!!locked || busy !== null} aria-busy={working}>
          {working && <Spinner />} {working ? "Saving" : "Use mine"}
        </Button>
        <Button variant="secondary" onClick={() => discard(cardKey)} disabled={busy !== null}>
          Use the new settings
        </Button>
      </div>
    </div>
  );
}
