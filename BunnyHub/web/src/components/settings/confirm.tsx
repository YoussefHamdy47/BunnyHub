"use client";

import { useId, useRef, type ComponentProps, type ReactNode } from "react";
import { Button, Spinner } from "@/components/ui/button";
import { Switch } from "@/components/ui/switch";

type Choice = { label: string; run: () => void };

/** One plain confirmation: every choice is the same size, none is preselected, and Escape or Cancel does nothing. */
function Confirm({ title, children, choices, trigger }: { title: string; children: ReactNode; choices: Choice[]; trigger: ComponentProps<typeof Button> | { toggle: { label: string; busy?: boolean; disabled: boolean } } }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const id = useId();
  const ask = () => {
    dialog.current?.showModal();
    // Focus starts on the answer that does nothing.
    dialog.current?.querySelector<HTMLElement>("[data-cancel]")?.focus();
  };
  return (
    <>
      {"toggle" in trigger ? <Switch on {...trigger.toggle} onPress={ask} /> : <Button {...trigger} aria-haspopup="dialog" onClick={ask} />}
      <dialog
        ref={dialog}
        aria-labelledby={id}
        onClick={(e) => e.target === e.currentTarget && e.currentTarget.close()}
        onCancel={(e) => e.stopPropagation()}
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
            <Button variant="ghost" data-cancel="" onClick={() => dialog.current?.close()}>
              Cancel
            </Button>
          </div>
        </div>
      </dialog>
    </>
  );
}

/** The switch of something that's on: turning it off (section 7.7), with the lighter choices beside it. */
export function TurnOff({ name, stops, unsaved, pingsOff, fewer, turnOff, disabled, busy }: { name: string; stops: string; unsaved: boolean; pingsOff?: () => void; fewer?: () => void; turnOff: () => void; disabled: boolean; busy?: boolean }) {
  const choices: Choice[] = [];
  if (pingsOff) choices.push({ label: "Pings off only", run: pingsOff });
  if (fewer) choices.push({ label: "Fewer launchers", run: fewer });
  choices.push({ label: "Turn off", run: turnOff });
  return (
    <Confirm title={`Turn off ${name}?`} choices={choices} trigger={{ toggle: { label: name, busy, disabled } }}>
      <p>{stops}</p>
      {unsaved && <p>Your unsaved changes here will be discarded.</p>}
    </Confirm>
  );
}

/** A button that asks first. `choice`: the answer that does it. */
export function ConfirmButton({ label, choice, icon, title, children, run, disabled, busy, variant = "secondary" }: { label: string; choice: string; icon?: ReactNode; title: string; children: ReactNode; run: () => void; disabled: boolean; busy: boolean; variant?: "primary" | "secondary" }) {
  return (
    <Confirm
      title={title}
      choices={[{ label: choice, run }]}
      trigger={{
        disabled,
        variant,
        className: "max-sm:w-full",
        "aria-busy": busy,
        children: (
          <>
            {busy ? <Spinner /> : icon} {label}
          </>
        ),
      }}
    >
      {children}
    </Confirm>
  );
}
