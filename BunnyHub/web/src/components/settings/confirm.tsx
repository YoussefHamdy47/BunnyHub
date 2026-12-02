"use client";

import { useId, useRef, type ComponentProps, type ReactNode } from "react";
import { Button } from "@/components/ui/button";

type Choice = { label: string; run: () => void };

/** One plain confirmation: every choice is the same size, none is preselected, and Escape or Cancel does nothing. */
function Confirm({ title, children, choices, trigger }: { title: string; children: ReactNode; choices: Choice[]; trigger: ComponentProps<typeof Button> }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const id = useId();
  return (
    <>
      <Button {...trigger} aria-haspopup="dialog" onClick={() => dialog.current?.showModal()} />
      <dialog
        ref={dialog}
        aria-labelledby={id}
        onClick={(e) => e.target === e.currentTarget && e.currentTarget.close()}
        className="m-auto max-h-[calc(100dvh-2rem)] w-[min(30rem,calc(100vw-2rem))] overflow-y-auto rounded-xl border border-border-strong bg-surface text-foreground"
      >
        <div className="p-6">
          <h3 id={id} className="heading text-2xl wrap-anywhere">
            {title}
          </h3>
          <div className="mt-3 space-y-2">{children}</div>
          <div className="mt-6 grid gap-3">
            {choices.map((c) => (
              <Button
                key={c.label}
                variant="secondary"
                onClick={() => {
                  dialog.current?.close();
                  c.run();
                }}
              >
                {c.label}
              </Button>
            ))}
            <Button variant="ghost" onClick={() => dialog.current?.close()}>
              Cancel
            </Button>
          </div>
        </div>
      </dialog>
    </>
  );
}

/** Turn off (section 7.7), with the lighter choices beside it. */
export function TurnOff({ name, stops, unsaved, pingsOff, fewer, turnOff, disabled }: { name: string; stops: string; unsaved: boolean; pingsOff?: () => void; fewer?: () => void; turnOff: () => void; disabled: boolean }) {
  const choices: Choice[] = [];
  if (pingsOff) choices.push({ label: "Pings off only", run: pingsOff });
  if (fewer) choices.push({ label: "Fewer launchers", run: fewer });
  choices.push({ label: "Turn off", run: turnOff });
  return (
    <Confirm
      title={`Turn off ${name}?`}
      choices={choices}
      trigger={{ variant: "secondary", size: "sm", disabled, "aria-label": `Turn off ${name}`, children: "Turn off" }}
    >
      <p>{stops}</p>
      {unsaved && <p>Your unsaved changes on this card will be discarded.</p>}
    </Confirm>
  );
}

export function ConfirmButton({ label, title, children, run, disabled, busy }: { label: string; title: string; children: ReactNode; run: () => void; disabled: boolean; busy?: ReactNode }) {
  return (
    <Confirm
      title={title}
      choices={[{ label, run }]}
      trigger={{
        disabled,
        children: (
          <>
            {busy} {label}
          </>
        ),
      }}
    >
      {children}
    </Confirm>
  );
}
