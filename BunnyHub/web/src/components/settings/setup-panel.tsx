"use client";

import { Check as Tick } from "lucide-react";
import type { ReactNode } from "react";
import { Button, Spinner } from "@/components/ui/button";
import { Sheet } from "@/components/ui/sheet";
import { cleanName, launchersOn, sectionName, sectionSummary, SETUP_ROLES, setupLeft } from "@/lib/settings";
import { Answer, Check } from "./parts";
import { Blocked, useSettings } from "./provider";

export const SETUP = "setup";

function useSetup() {
  const s = useSettings();
  const reuse = (s.drafts[SETUP]?.draft as boolean | undefined) ?? true;
  const go = async () => {
    const ok = await s.run(SETUP, { kind: "setup", reuseExisting: reuse });
    if (ok) s.done("*", "Everything");
    return ok;
  };
  return { ...s, reuse, deals: !s.guild.dealsBoard.on, off: !!s.locked || s.busy !== null, go };
}

/** What it makes, and exactly what it changes on a server that is already set up. */
function Body() {
  const { guild, reuse, deals, off, set } = useSetup();
  const on = guild.sections.filter((s) => s.on);
  return (
    <>
      <h3 className="heading text-2xl">What gets made</h3>
      <ul className="mt-3 space-y-2">
        <Item>#free-games, in a Free Games category, read-only for members</Item>
        <Item>Four ping roles: {SETUP_ROLES.map((r) => `@${r}`).join(", ")}</Item>
        {deals && <Item>#deals, read-only for members, and @Deals</Item>}
      </ul>
      <h3 className="heading mt-7 text-2xl">What turns on</h3>
      <ul className="mt-3 space-y-2">
        <Item>All four free-games sections, with their usual launchers</Item>
        {deals ? <Item>Deals, with a ping at most every 24 hours</Item> : <Item>Deals are on already and aren’t changed</Item>}
        <Item>Games that are free now are posted in new channels</Item>
        <Item>The role picker is posted in the free-games channel</Item>
      </ul>
      {on.length > 0 && (
        <div className="notice mt-7 rounded-lg px-4 py-3" data-tone="bad">
          <p className="font-semibold">These are on already and will be changed</p>
          <ul className="mt-2 space-y-2.5">
            {on.map((s) => (
              <li key={s.id} className="wrap-anywhere">
                <span className="font-semibold">{sectionName(s)}</span>
                <span className="block text-muted-foreground">Now: {launchersOn(s)} → {sectionSummary(guild, s)}</span>
                <span className="block">
                  Then: all usual launchers → {reuse ? "the free-games channels found here, or #free-games" : "#free-games"} · pings {reuse ? "the free-games roles found here, or " : ""}@{SETUP_ROLES[guild.sections.indexOf(s)] ?? cleanName(s.name)}
                </span>
              </li>
            ))}
          </ul>
        </div>
      )}
      <fieldset disabled={off} className="mt-7">
        <legend className="sr-only">Options</legend>
        <Check checked={reuse} onChange={() => set(SETUP, !reuse)}>
          Use free-game channels and roles already here
        </Check>
      </fieldset>
      <p className="mt-4 text-muted-foreground">You and BunnyNexus both need Manage Roles and Manage Channels.</p>
    </>
  );
}

/** What the bot made before Discord stopped answering. */
export function SetupAnswer() {
  const { guild, deals, go } = useSetup();
  return (
    <Answer
      cardKey={SETUP}
      onContinue={() => void go()}
      parts={(p) => {
        const left = setupLeft(guild, p.made, deals);
        return (
          <div className="mt-3 grid gap-4 sm:grid-cols-2">
            <List title="Made">{p.made.length > 0 ? p.made.map((m) => <li key={m}>{m}</li>) : <li>Nothing</li>}</List>
            {left.existing.length > 0 && (
              <List title="Already in the server">
                {left.existing.map((m) => (
                  <li key={m}>{m}</li>
                ))}
              </List>
            )}
            {left.missing.length > 0 && (
              <List title="Not made">
                {left.missing.map((m) => (
                  <li key={m}>{m}</li>
                ))}
              </List>
            )}
          </div>
        );
      }}
    />
  );
}

/** The list is the question, and the button is the answer. */
export function SetupSheet({ onLeave }: { onLeave: () => void }) {
  const { guild, off, busy, go, set, notices } = useSetup();
  const replaces = guild.sections.some((s) => s.on);
  const working = busy === SETUP;
  return (
    <Sheet
      title="Set Everything Up"
      onAsk={() => {
        if (!working) set(SETUP, true);
        onLeave();
      }}
      footer={
        <>
          <div className="[&_.notice]:mt-0 [&_.notice]:mb-3.5">{(notices[SETUP] || working) && <SetupAnswer />}</div>
          <div className="flex flex-wrap justify-end gap-3">
            <Button variant="secondary" onClick={onLeave}>
              Cancel
            </Button>
            <Button onClick={() => void go().then((ok) => ok && onLeave())} disabled={off} aria-busy={working}>
              {working && <Spinner />} {working ? "Setting up" : replaces ? "Replace these settings" : "Set up everything"}
            </Button>
          </div>
        </>
      }
    >
      <Blocked />
      <Body />
    </Sheet>
  );
}

function Item({ children }: { children: ReactNode }) {
  return (
    <li className="flex gap-2.5">
      <Tick className="mt-1 size-4 shrink-0 text-good" aria-hidden />
      <span className="min-w-0">{children}</span>
    </li>
  );
}

function List({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="min-w-0">
      <h3 className="font-semibold">{title}</h3>
      <ul className="mt-1.5 list-disc space-y-1 pl-5 wrap-anywhere marker:text-muted-foreground">{children}</ul>
    </div>
  );
}
