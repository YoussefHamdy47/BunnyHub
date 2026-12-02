"use client";

import { ChevronRight, CircleAlert, CircleCheck, SlidersHorizontal, WandSparkles } from "lucide-react";
import { useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { LauncherIcon } from "@/components/games/launcher-icon";
import { Button } from "@/components/ui/button";
import { Switch } from "@/components/ui/switch";
import { relative } from "@/lib/discord-text";
import type { DealSamples } from "@/lib/sample";
import { channelName, cleanName, DEAL_STORE_NAME, DEAL_STORES, dealsSummary, fromBot, launcherEmoji, logosOf, nothingSetUp, problems, savedForm, scattered, sectionForm, sectionName, sectionSummary, serverStatus, shortName, wouldPost, type Problem, type Section } from "@/lib/settings";
import type { Guild } from "@/server/bot-api/schemas";
import { TurnOff } from "./confirm";
import { DEALS, DEALS_AUTO, DEALS_NAME, dealsChange, DealsEditor, useDeals } from "./deals-editor";
import { SectionEditor, sectionChange, useSection, type Samples } from "./editor";
import { HUE_ICON, IconTile } from "./icons";
import { Answer } from "./parts";
import { useSettings } from "./provider";
import { PICKER, PICKER_NAME, RolesEditor } from "./roles-editor";
import { SETUP, SetupAnswer, SetupSheet } from "./setup-panel";

const SHOWN = 3;

/** "Free games on in 2 sections · Deals on", and what needs fixing. */
export function Status() {
  const { guild } = useSettings();
  const n = problems(guild).length;
  return (
    <p className="flex flex-wrap items-center gap-x-3 gap-y-1">
      <span>{serverStatus(guild)}</span>
      {n > 0 && (
        <span className="inline-flex items-center gap-1.5 font-semibold text-bad">
          <CircleAlert className="size-4" aria-hidden /> {n} {n === 1 ? "problem" : "problems"} to fix
        </span>
      )}
    </p>
  );
}

// ---- which panel is open: the part of the address after #, so Back closes it and old links open it ----

type Open = { id: string; launchers?: boolean } | null;

const focusRow = (id: string | null) => setTimeout(() => document.activeElement === document.body && id && document.getElementById(`edit-${id}`)?.focus(), 60);

function useOpen(ids: string[]) {
  const { drafts, guild, resumed, busy } = useSettings();
  const [open, setOpen] = useState<Open>(null);
  const [asking, setAsking] = useState(false);
  /** A row's panel has been open: the rows stay shown on a server that has nothing yet. */
  const [chosen, setChosen] = useState(false);
  const pushed = useRef(false);
  const from = useRef<string | null>(null);
  // What the browser's Back button, and a save that ends later, must know.
  const now = useRef<{ open: Open; unsaved: boolean; busy: boolean }>({ open: null, unsaved: false, busy: false });
  useEffect(() => {
    const s = guild.sections.find((x) => x.id === open?.id);
    const keys = s ? [`section:${s.id}`, ...s.launchers.map((l) => `ping:${l.id}`)] : open?.id === "deals" ? [DEALS] : [];
    const unsaved = keys.some((k) => drafts[k] && JSON.stringify(drafts[k].draft) !== JSON.stringify(savedForm(guild, k)));
    now.current = { open, unsaved, busy: busy !== null };
  }, [open, drafts, guild, busy]);

  const put = useCallback((o: Open) => {
    setOpen(o);
    if (o && o.id !== "setup") setChosen(true);
  }, []);

  const show = useCallback(
    (id: string, launchers = false) => {
      from.current = id;
      setAsking(false);
      if (window.location.hash !== `#${id}`) {
        window.history.pushState(null, "", `#${id}`);
        pushed.current = true;
      }
      put({ id, launchers });
    },
    [put],
  );

  /** Closes the panel `id`; nothing when another one is open by now. */
  const leave = useCallback((id: string) => {
    if (now.current.open?.id !== id) return;
    now.current = { ...now.current, open: null };
    setAsking(false);
    setOpen(null);
    if (window.location.hash) {
      if (pushed.current) window.history.back();
      else window.history.replaceState(null, "", window.location.pathname);
    }
    pushed.current = false;
    // Opened from a link or after logging in again, nothing had focus: the row's own button gets it.
    focusRow(from.current);
  }, []);

  const list = ids.join();
  useEffect(() => {
    const known = list.split(",");
    const sync = () => {
      const id = window.location.hash.slice(1);
      const { open: at, unsaved, busy: saving } = now.current;
      if (at && at.id !== id && unsaved && !saving) {
        // Discarding goes back to Home, not to the panel this address was for.
        if (id) window.history.replaceState(null, "", window.location.pathname);
        window.history.pushState(null, "", `#${at.id}`);
        pushed.current = true;
        return setAsking(true);
      }
      setAsking(false);
      if (known.includes(id)) {
        from.current = id;
        pushed.current = true;
        return put(at?.id === id ? at : { id });
      }
      pushed.current = false;
      setOpen(null);
      if (at) focusRow(from.current);
    };
    const first = setTimeout(() => {
      const nav = performance.getEntriesByType("navigation")[0] as PerformanceNavigationTiming | undefined;
      const id = window.location.hash.slice(1);
      // Opened from a link: Back closes the panel and stays on Home.
      if (known.includes(id) && nav?.type === "navigate" && !now.current.open) {
        window.history.replaceState(null, "", window.location.pathname);
        window.history.pushState(null, "", `#${id}`);
      }
      sync();
    }, 0);
    // Also fired when only the part after # changes.
    window.addEventListener("popstate", sync);
    return () => {
      clearTimeout(first);
      window.removeEventListener("popstate", sync);
    };
  }, [list, put]);

  useEffect(() => {
    if (!resumed) return;
    const [kind, id] = resumed.split(":");
    const section = kind === "section" ? id : kind === "ping" ? guild.sections.find((s) => s.launchers.some((l) => l.id === id))?.id : kind === DEALS || kind === DEALS_AUTO ? "deals" : kind === PICKER ? "roles" : kind === SETUP ? "setup" : undefined;
    if (!section || !list.split(",").includes(section)) return;
    const t = setTimeout(() => show(section), 0);
    return () => clearTimeout(t);
    // Only when the form comes back, not when the settings change later.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [resumed]);

  return { open, asking, setAsking, chosen, show, leave };
}

type Panel = ReturnType<typeof useOpen>;

function Panels({ p, samples, deals, now }: { p: Panel; samples: Samples; deals: DealSamples | null; now: number }) {
  const { guild } = useSettings();
  const section = guild.sections.find((s) => s.id === p.open?.id);
  const shared = { asking: p.asking, setAsking: p.setAsking, focusLaunchers: !!p.open?.launchers, now };
  if (section) return <SectionEditor key={section.id} section={section} samples={samples} onLeave={() => p.leave(section.id)} {...shared} />;
  if (p.open?.id === "deals") return <DealsEditor samples={deals} onLeave={() => p.leave("deals")} {...shared} />;
  if (p.open?.id === "roles") return <RolesEditor onLeave={() => p.leave("roles")} />;
  return p.open?.id === "setup" ? <SetupSheet onLeave={() => p.leave("setup")} /> : null;
}

// ---- the page ----

export function Home({ samples, deals, now }: { samples: Samples; deals: DealSamples | null; now: number }) {
  const { guild } = useSettings();
  const p = useOpen([...guild.sections.map((s) => s.id), "deals", "roles", "setup"]);
  const empty = nothingSetUp(guild) && !guild.rolePicker;
  const choosing = empty && !p.chosen;
  return (
    <>
      {p.open?.id !== "setup" && <SetupAnswer />}
      {choosing ? (
        <FirstTime onAll={() => p.show("setup")} onSelf={() => p.show(guild.sections[0]?.id ?? "setup")} />
      ) : (
        <>
          <ul className="rows overflow-hidden rounded-xl border bg-surface">
            {guild.sections.map((s) => (
              <SectionRow key={s.id} section={s} p={p} />
            ))}
            <DealsRow p={p} />
            <RolesRow p={p} />
          </ul>
          <p className="mt-3 text-right">
            <button id="edit-setup" type="button" aria-haspopup="dialog" onClick={() => p.show("setup")} className="min-h-9 text-sm font-semibold text-muted-foreground underline underline-offset-4 hover:text-foreground">
              {empty ? "Set everything up for me" : "Run full setup again"}
            </button>
          </p>
        </>
      )}
      <Changes guild={guild} now={now} />
      <Panels p={p} samples={samples} deals={deals} now={now} />
    </>
  );
}

function FirstTime({ onAll, onSelf }: { onAll: () => void; onSelf: () => void }) {
  return (
    <div className="mx-auto grid max-w-3xl gap-5 py-6 sm:grid-cols-2 sm:py-14">
      <Big icon={<WandSparkles className="size-14" aria-hidden />} title="Set everything up for me" text="Makes the channels and ping roles, and turns it all on." onClick={onAll} id="edit-setup" main />
      <Big icon={<SlidersHorizontal className="size-14" aria-hidden />} title="Choose myself" text="Pick the channel, launchers and pings." onClick={onSelf} />
    </div>
  );
}

function Big({ icon, title, text, onClick, main, id }: { icon: ReactNode; title: string; text: string; onClick: () => void; main?: boolean; id?: string }) {
  return (
    <button id={id} type="button" aria-haspopup="dialog" onClick={onClick} data-main={main || undefined} className="big-choice flex flex-col items-center gap-5 rounded-2xl border px-6 py-9 text-center sm:py-14">
      <span className="shrink-0">{icon}</span>
      <span className="min-w-0">
        <span className="heading block text-4xl text-balance">{title}</span>
        <span className="mt-3 block text-lg text-balance text-muted-foreground">{text}</span>
      </span>
    </button>
  );
}

function Changes({ guild, now }: { guild: Guild; now: number }) {
  const list = guild.changes;
  if (list.length === 0) return null;
  return (
    <section aria-labelledby="changes" className="mt-10">
      <h2 id="changes" className="heading mb-2 text-2xl">
        Recent Changes
      </h2>
      <ChangeList list={list.slice(0, SHOWN)} now={now} />
      {list.length > SHOWN && (
        <details className="group">
          <summary className="inline-flex min-h-11 cursor-pointer list-none items-center font-semibold text-primary-text underline-offset-4 group-open:hidden hover:underline [&::-webkit-details-marker]:hidden">Show all</summary>
          <ChangeList list={list.slice(SHOWN)} now={now} />
        </details>
      )}
      <p className="mt-2 text-sm text-muted-foreground">Changes made in Discord aren’t listed.</p>
    </section>
  );
}

function ChangeList({ list, now }: { list: Guild["changes"]; now: number }) {
  return (
    <ul className="divide-y border-t">
      {list.map((c) => (
        <li key={c.at + c.action + c.userId} className="flex flex-wrap items-baseline gap-x-4 gap-y-0.5 py-2.5">
          <p className="min-w-0 flex-1 basis-72 wrap-anywhere">{cleanName(fromBot(c.summary), 400)}</p>
          <p className="text-sm text-muted-foreground">
            <bdi>{cleanName(c.name, 32)}</bdi>, <time dateTime={c.at}>{relative(c.at, now)}</time>
          </p>
        </li>
      ))}
    </ul>
  );
}

// ---- rows ----

type RowProps = { id: string; name: string; on: boolean; summary: ReactNode; stores?: { id: string; name: string }[]; fix: Problem[]; onOpen: () => void; control: ReactNode; note?: string; children?: ReactNode };

/** The whole row opens the panel; its switch and buttons lie above that, each a control of its own. */
function Row({ id, name, on, summary, stores = [], fix, onOpen, control, note, children }: RowProps) {
  const { saved } = useSettings();
  const Icon = HUE_ICON[id]!;
  const logos = logosOf(stores.map((s) => s.id));
  return (
    <li id={`row-${id}`} data-hue={id} data-on={on || undefined} className="row relative scroll-mt-24 px-3.5 py-3 sm:px-5 sm:py-4">
      <div className="flex items-center gap-3 sm:gap-4">
        <IconTile icon={Icon} on={on} className="size-10 sm:size-13 sm:[&_svg]:size-7" />
        <div className="min-w-0 flex-1">
          <div className="flex items-center gap-2.5">
            <h2 className="heading min-w-0 text-[1.45rem] sm:text-[1.7rem]">
              <button id={`edit-${id}`} type="button" aria-haspopup="dialog" aria-describedby={`about-${id}`} onClick={onOpen} className="row-open text-left">
                {name}
              </button>
            </h2>
            {(saved === id || saved === "*") && (
              <span className="inline-flex shrink-0 items-center gap-1 text-sm font-semibold text-good" aria-hidden>
                <CircleCheck className="saved-tick size-4.5" /> Saved
              </span>
            )}
          </div>
          <p id={`about-${id}`} className="mt-0.5 line-clamp-2 wrap-anywhere text-muted-foreground max-sm:text-[0.95rem] max-sm:leading-snug sm:mt-1 sm:line-clamp-1">
            {summary}
            {stores.length > 0 && <span className="sr-only">. {stores.map((s) => s.name).join(", ")}</span>}
            {logos.length > 0 && <Logos ids={logos} className="ml-2 inline align-[-0.2em] sm:hidden" size="mr-1 size-4.5" />}
          </p>
          {note && <p className="mt-0.5 text-sm font-semibold text-primary-text">{note}</p>}
        </div>
        {logos.length > 0 && <Logos ids={logos} className="flex max-w-56 shrink-0 flex-wrap justify-end gap-1.5 max-sm:hidden" size="size-5.5" />}
        <ChevronRight className="row-chevron size-5 shrink-0 text-muted-foreground max-sm:hidden" aria-hidden />
        <div className="relative z-10 grid w-14 shrink-0 place-items-center">{control}</div>
      </div>
      {fix.map((x) => (
        <div key={x.text} className="notice relative mt-3.5 flex flex-wrap items-center gap-x-4 gap-y-2 rounded-lg px-4 py-2.5" data-tone="bad">
          <CircleAlert className="size-5 shrink-0 text-bad" aria-hidden />
          <p className="min-w-0 flex-1 basis-56 wrap-anywhere">{cleanName(x.text, 400)}</p>
          <Button size="sm" variant="secondary" className="z-10" aria-haspopup="dialog" aria-label={`${fixLabel(x)} for ${name}`} onClick={onOpen}>
            {fixLabel(x)}
          </Button>
        </div>
      ))}
      {children && <div className="relative z-10">{children}</div>}
    </li>
  );
}

function Logos({ ids, className, size }: { ids: string[]; className: string; size: string }) {
  return (
    <span className={className} aria-hidden>
      {ids.map((id) => (
        <LauncherIcon key={id} id={id} emoji={launcherEmoji(id)} size={22} className={size} />
      ))}
    </span>
  );
}

const fixLabel = (x: Problem) => (x.fix === "channel" ? "Pick a channel" : "Pick a role");

function SectionRow({ section, p }: { section: Section; p: Panel }) {
  const e = useSection(section);
  const name = sectionName(section);
  const on = section.launchers.filter((l) => l.on);
  const pings = section.on && (on.some((l) => l.roleId) || section.reminderPing);
  const isOpen = p.open?.id === section.id;
  const working = e.busy !== null && e.keys.includes(e.busy);
  const ticked = (ok: boolean) => ok && e.done(section.id, name);
  const notices = isOpen ? [] : e.keys.filter((k) => e.notices[k] || e.busy === k);
  return (
    <Row
      id={section.id}
      name={name}
      on={section.on}
      summary={section.on ? sectionSummary(e.guild, section) : wouldPost(section)}
      stores={on.map((l) => ({ id: l.id, name: shortName(l) }))}
      note={e.unsaved && !isOpen && !working ? "Unsaved changes" : undefined}
      fix={problems(e.guild).filter((x) => x.row === section.id)}
      onOpen={() => p.show(section.id)}
      control={
        section.on ? (
          <TurnOff
            name={name}
            busy={working}
            stops="These games and their ending-soon reminders stop posting in this server. Anything already being sent may still arrive."
            unsaved={e.unsaved}
            disabled={e.off}
            pingsOff={pings && !scattered(section) ? () => void e.run(e.key, sectionChange(section, { ...sectionForm(section), ping: "none", reminderPing: false, postCurrent: "no" })).then(ticked) : undefined}
            fewer={on.length > 1 ? () => p.show(section.id, true) : undefined}
            turnOff={() =>
              void e.run(e.key, { kind: "section.off", section: section.id as "mobile" }).then((ok) => {
                if (ok) e.pings.forEach((x) => e.discard(x.key));
                ticked(ok);
              })
            }
          />
        ) : (
          <Switch label={name} busy={working} disabled={e.off} onPress={() => p.show(section.id)} />
        )
      }
    >
      {notices.length > 0 && notices.map((k) => <Answer key={k} cardKey={k} onContinue={() => p.show(section.id)} />)}
    </Row>
  );
}

function DealsRow({ p }: { p: Panel }) {
  const e = useDeals();
  const { saved, on } = e;
  const isOpen = p.open?.id === "deals";
  const working = e.busy === DEALS || e.busy === DEALS_AUTO;
  const ticked = (ok: boolean) => ok && e.done(DEALS, DEALS_NAME);
  const notices = isOpen ? [] : [DEALS, DEALS_AUTO].filter((k) => e.notices[k] || e.busy === k);
  const open = () => p.show("deals");
  return (
    <Row
      id="deals"
      name={DEALS_NAME}
      on={on}
      summary={on ? dealsSummary(e.guild) : "Big discounts on Steam, GOG and consoles"}
      // Deals come from every launcher; the ones that ping are in the panel.
      stores={on ? DEAL_STORES.map((id) => ({ id, name: DEAL_STORE_NAME[id] })) : []}
      note={e.unsaved && !isOpen && !working ? "Unsaved changes" : undefined}
      fix={problems(e.guild).filter((x) => x.row === "deals")}
      onOpen={open}
      control={
        on ? (
          <TurnOff
            name={DEALS_NAME}
            busy={working}
            stops="Deals stop posting in this server."
            unsaved={e.unsaved}
            disabled={e.off}
            pingsOff={saved.roleId ? () => void e.run(DEALS, dealsChange({ ...saved, roleId: "" })).then(ticked) : undefined}
            fewer={saved.roleId && saved.pingStores.length > 1 ? () => p.show("deals", true) : undefined}
            turnOff={() => void e.run(DEALS, { kind: "deals.off" }).then(ticked)}
          />
        ) : (
          <Switch label={DEALS_NAME} busy={working} disabled={e.off} onPress={open} />
        )
      }
    >
      {notices.length > 0 && notices.map((k) => <Answer key={k} cardKey={k} onContinue={open} />)}
    </Row>
  );
}

function RolesRow({ p }: { p: Panel }) {
  const { guild, notices, busy } = useSettings();
  const picker = guild.rolePicker;
  const open = () => p.show("roles");
  return (
    <Row
      id="roles"
      name={PICKER_NAME}
      on={!!picker}
      summary={picker ? `Posted in ${channelName(guild, picker.channelId)}` : "Members pick their own ping roles"}
      fix={problems(guild).filter((x) => x.row === "roles")}
      onOpen={open}
      control={
        <Button size="sm" variant="secondary" className="px-3" aria-haspopup="dialog" aria-label={picker ? "Post the role picker again" : "Post the role picker"} onClick={open}>
          Post
        </Button>
      }
    >
      {p.open?.id !== "roles" && (notices[PICKER] || busy === PICKER) && <Answer cardKey={PICKER} onContinue={open} />}
    </Row>
  );
}
