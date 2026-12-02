"use client";

import type { ReactNode } from "react";
import { Spinner } from "@/components/ui/button";
import { SETUP_ROLES, setupLeft } from "@/lib/settings";
import { ConfirmButton } from "./confirm";
import { Answer, Card, Check } from "./parts";
import { useCard } from "./provider";

export function SetupCard({ title }: { title: string }) {
  const key = "setup";
  const { guild, value: reuse, off, busy, set, run } = useCard<boolean>(key);
  const deals = !guild.dealsBoard.on;
  const moved = guild.sections.filter((s) => s.on).map((s) => s.name);
  const go = () => void run(key, { kind: "setup", reuseExisting: reuse });
  return (
    <Card id="setup" title={title}>
      <div className="grid gap-x-8 gap-y-5 sm:grid-cols-2">
        <List title="Channels">
          <li>A Free Games category</li>
          <li>#free-games, read-only for members</li>
          {deals && <li>#deals, read-only for members</li>}
          {reuse && <li>If a free-games channel is already here, that one is used</li>}
        </List>
        <List title="Ping roles">
          {SETUP_ROLES.map((r) => (
            <li key={r}>@{r}</li>
          ))}
          {deals && <li>@Deals</li>}
          {reuse && <li>If a free-games role is already here, that one is used</li>}
        </List>
        <List title="Settings">
          <li>All four free-games sections turn on, with their usual launchers</li>
          {deals ? <li>Deals post in #deals, with a ping at most every 24 hours</li> : <li>The Deals Board is already on and isn’t changed</li>}
        </List>
        <List title="Posts">
          <li>Games that are free now, in channels that are new</li>
          <li>The role picker, in the free-games channel</li>
        </List>
      </div>
      {moved.length > 0 && <p className="mt-5 font-semibold">{moved.join(", ")} {moved.length === 1 ? "is" : "are"} already on and will be changed to this setup.</p>}
      <p className="mt-5 text-muted-foreground">You and BunnyNexus both need Manage Roles and Manage Channels.</p>
      <fieldset disabled={off} className="mt-5">
        <legend className="sr-only">Set Up Everything options</legend>
        <Check checked={reuse} onChange={() => set(key, !reuse)}>
          Use the free-game channels and roles already here
        </Check>
      </fieldset>
      <div className="mt-6">
        <ConfirmButton label="Set up everything" title="Set up everything?" run={go} disabled={off} busy={busy === key ? <Spinner /> : null}>
          <p>This makes the channels and roles in the list, turns every section on and posts in the server now.</p>
          <p>{reuse ? "Free-game channels and roles already here are used, found by name (such as #freebies, #steam or @Epic Games)." : "Only channels and roles with exactly these names are used again."}</p>
        </ConfirmButton>
      </div>
      <Answer
        cardKey={key}
        onContinue={go}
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
    </Card>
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
