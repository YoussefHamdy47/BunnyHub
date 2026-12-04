"use client";

import { ArrowLeft, BellOff, Check, Send } from "lucide-react";
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { DiscordPreview } from "@/components/games/discord-preview";
import { LauncherIcon } from "@/components/games/launcher-icon";
import { HUE_ICON, IconTile } from "@/components/settings/icons";
import { Button, Spinner } from "@/components/ui/button";
import { LinkButton } from "@/components/ui/link-button";
import { canceledText, cardWords, limitLine, offText, ordered, reconcile, REFUSED, UNCONFIRMED, TYPES, typeNames, unsaved, type AlertsInput, type AlertsOutcome, type AlertsState, type SectionId } from "@/lib/alerts";
import { isOffline } from "@/lib/online";
import { isCurrent, pastExample, type Sample } from "@/lib/sample";
import { launcherEmoji } from "@/lib/settings";
import { cn } from "@/lib/utils";
import type { Alerts } from "@/server/bot-api/schemas";

/**
 * My Alerts: the DMs as the bot last confirmed them, and what was picked but not saved. Nothing is shown as on or sent
 * until the bot says so, nothing is sent twice, and Turn Off never waits for anything else.
 */
type Job = "save" | "test" | "check";
type Help = "closed" | "server";
/** Beside what was pressed: under the heading, Turn On, Send Test DM, or in the save bar. */
type Slot = "top" | "main" | "test" | "bar";
type Notice = { at: Slot; /** Not an answer to a press: the page doesn't move. */ quiet?: boolean; tone: "good" | "bad" | "info"; text: string; action?: "login" | "check" | "reload"; help?: Help };
type Props = { initial: Alerts; userId: string; csrf: string; paused: string | null; samples: Partial<Record<SectionId, Sample>>; now: number; inviteUrl: string | null; supportUrl: string | null; startWith?: SectionId | null; gameUrl?: string | null };

const CHANGE_MS = 45_000;
const READ_MS = 12_000;
const POLL_MS = 4_000;
const POLLS = 3;
const FOCUS_MS = 3_000;
const PENDING_MS = 6_000;
const KEPT_MS = 15 * 60_000;
const STORE = "bn:alerts";
const PATH = "/account/alerts";
const wait = (ms: number) => new Promise<void>((done) => setTimeout(done, ms));
const clock = (at: number) => new Date(at).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });

/** One request; a lost or unreadable answer is "unknown", never a second try. */
async function post(path: string, body: unknown): Promise<AlertsOutcome> {
  try {
    const r = await fetch(path, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body), cache: "no-store", redirect: "error", signal: AbortSignal.timeout(CHANGE_MS) });
    if (r.status === 429) return { kind: "limited", retryAfter: Math.max(1, Number(r.headers.get("retry-after")) || 30) };
    return r.ok ? ((await r.json()) as AlertsOutcome) : { kind: "unknown" };
  } catch {
    return { kind: "unknown" };
  }
}

export function AlertsPage({ initial, userId, csrf, paused, samples, now, inviteUrl, supportUrl, startWith = null, gameUrl = null }: Props) {
  const [alerts, setAlerts] = useState(initial);
  // From a game page, its type starts picked; nothing is saved until Turn On (or Save).
  const [picked, setPicked] = useState<SectionId[]>(() => {
    const saved = initial.state === "off" ? [] : ordered(initial.sections);
    return startWith ? ordered([...saved, startWith]) : saved;
  });
  const [ask, setAsk] = useState(false);
  const [busy, setBusy] = useState<Job | null>(null);
  const [turningOff, setTurningOff] = useState(false);
  const [notice, setNotice] = useState<Notice | null>(null);
  const [locked, setLocked] = useState<string | null>(paused);
  const [tick, setTick] = useState(0);
  // What a request that ends later must compare with: kept beside the state, and set in the same moment.
  const [clockNow, setClockNow] = useState(now);
  const bar = useRef<HTMLDivElement>(null);
  const at = useRef({ alerts: initial, picked, seq: 0, offs: 0, busy: false, off: false, readAt: 0, leaving: false });

  const put = useCallback((a: Alerts, p: SectionId[], question = false) => {
    at.current.alerts = a;
    at.current.picked = p;
    at.current.seq++;
    setAlerts(a);
    setPicked(p);
    setAsk(question);
  }, []);
  const pick = useCallback((p: SectionId[]) => {
    at.current.picked = p;
    setPicked(p);
    setNotice(null);
  }, []);

  /** The DMs as they are now; null when they couldn't be read. Never throws away what was picked. */
  const read = useCallback(
    async (quiet = false, slot: Slot = "top"): Promise<Alerts | null> => {
      const seq = at.current.seq;
      at.current.readAt = Date.now();
      setClockNow(Date.now());
      try {
        const r = await fetch(`${PATH}/state`, { cache: "no-store", redirect: "error", signal: AbortSignal.timeout(READ_MS) });
        if (r.status === 401) {
          setNotice({ at: slot, tone: "info", text: "You’re logged out. Log in again; what you picked is kept.", action: "login" });
          return null;
        }
        if (!r.ok) return null;
        const seen = (await r.json()) as AlertsState;
        if (seen.userId !== userId) {
          // Someone else logged in meanwhile: nothing of theirs is shown here.
          at.current.leaving = true;
          window.location.reload();
          return null;
        }
        if (at.current.seq !== seq) return at.current.alerts;
        const m = reconcile(at.current.alerts, seen.alerts, at.current.picked);
        put(seen.alerts, m.picked, m.ask);
        if (m.note && !quiet && !m.ask) setNotice({ at: "top", quiet: true, tone: "info", text: m.note });
        return seen.alerts;
      } catch {
        return null;
      }
    },
    [put, userId],
  );

  const keep = useCallback(() => {
    try {
      sessionStorage.setItem(STORE, JSON.stringify({ userId, at: Date.now(), picked: at.current.picked }));
    } catch {
      // Storage blocked: the rest still works.
    }
    at.current.leaving = true;
  }, [userId]);
  const login = useCallback(() => {
    keep();
    window.location.assign(new URL(`/auth/login?quiet=1&next=${encodeURIComponent(PATH)}`, window.location.origin));
  }, [keep]);

  const dirty = unsaved(alerts, picked);
  useEffect(() => {
    if (!dirty || alerts.state !== "on") return;
    const root = document.documentElement;
    root.dataset.unsaved = "";
    const warn = (e: BeforeUnloadEvent) => {
      if (!at.current.leaving) e.preventDefault();
    };
    window.addEventListener("beforeunload", warn);
    return () => {
      delete root.dataset.unsaved;
      window.removeEventListener("beforeunload", warn);
    };
  }, [dirty, alerts.state]);

  useEffect(() => {
    // Back from logging in again: what was picked, and nothing is sent.
    const t = setTimeout(() => {
      try {
        const k = JSON.parse(sessionStorage.getItem(STORE) ?? "null") as { userId?: unknown; at?: unknown; picked?: unknown } | null;
        sessionStorage.removeItem(STORE);
        if (!k || k.userId !== userId || typeof k.at !== "number" || Date.now() - k.at > KEPT_MS || !Array.isArray(k.picked)) return;
        const mine = ordered(k.picked.map(String));
        if (!unsaved(at.current.alerts, mine)) return;
        pick(mine);
        setNotice({ at: "top", quiet: true, tone: "info", text: "What you picked is back. Nothing was sent." });
      } catch {
        // Nothing kept.
      }
    }, 0);
    return () => clearTimeout(t);
  }, [pick, userId]);

  useEffect(() => {
    const look = () => {
      const c = at.current;
      if (document.visibilityState !== "visible" || c.busy || c.off || Date.now() - c.readAt < FOCUS_MS) return;
      void read();
    };
    const back = (e: PageTransitionEvent) => {
      if (e.persisted) window.location.reload();
    };
    window.addEventListener("focus", look);
    document.addEventListener("visibilitychange", look);
    window.addEventListener("pageshow", back);
    return () => {
      window.removeEventListener("focus", look);
      document.removeEventListener("visibilitychange", look);
      window.removeEventListener("pageshow", back);
    };
  }, [read]);

  useEffect(() => {
    if (alerts.state !== "pending" || busy) return;
    const t = setInterval(() => {
      if (document.visibilityState === "visible" && !at.current.off) void read();
    }, PENDING_MS);
    return () => clearInterval(t);
  }, [alerts.state, busy, read]);

  useEffect(() => {
    if (!tick) return;
    const t = setTimeout(() => setTick(0), 4_000);
    return () => clearTimeout(t);
  }, [tick]);

  /** Said for every kind of answer that isn't good news of its own. */
  const said = useCallback(
    (o: AlertsOutcome, job: Job | "off", at: Slot): Notice => {
      const nothing = job === "test" ? "No test was sent." : job === "off" ? "DMs may still be on." : "Nothing was changed.";
      switch (o.kind) {
        case "refused":
          return { at, tone: "bad", text: o.reason === "dm_unknown" && job === "save" ? UNCONFIRMED : REFUSED[o.reason], help: o.reason === "dm_closed" ? "closed" : o.reason === "no_shared_server" ? "server" : undefined };
        case "limited":
          return { at, tone: "bad", text: `${nothing} Too many tries in a short time. Try again at ${clock(Date.now() + o.retryAfter * 1000 + 59_000)}.` };
        case "paused":
          return { at, tone: "bad", text: o.message };
        case "login":
          return { at, tone: "info", text: "You’re logged out. Log in again; what you picked is kept.", action: "login" };
        case "blocked":
          return { at, tone: "bad", text: `${nothing} Reload the page and try again.`, action: "reload" };
        case "restarting":
          return { at, tone: "bad", text: `BunnyNexus is restarting. ${nothing} Try again soon.` };
        default:
          return { at, tone: "bad", text: `${nothing} Try again soon.` };
      }
    },
    [],
  );

  /** After an answer that may hide a saved change: reads what is there, and sends nothing. */
  const settle = useCallback(
    async (before: Alerts, offs: number, slot: Slot) => {
      setNotice({ at: slot, tone: "info", text: "No answer came back. Reading your DMs again." });
      for (let i = 0; i < POLLS; i++) {
        await wait(POLL_MS);
        if (at.current.offs !== offs) return;
        const seen = await read(true, slot);
        if (!seen) continue;
        if (seen.v !== before.v && seen.state !== "pending") {
          const on = seen.state === "on";
          return setNotice({ at: slot, tone: "info", text: on ? `DMs are on for ${typeNames(seen.sections)}.` : "DMs are off. Check your Discord DMs; you can turn them on again." });
        }
      }
      if (at.current.offs !== offs) return;
      setNotice({ at: slot, tone: "bad", text: "It may or may not be saved, and it wasn’t sent again. Check before you try again.", action: "check" });
    },
    [read],
  );

  const run = useCallback(
    async (job: "save" | "test") => {
      const c = at.current;
      if (c.busy || c.off) return;
      const slot: Slot = job === "test" ? "test" : c.alerts.state === "on" ? "bar" : "main";
      if (isOffline()) return setNotice({ at: slot, tone: "bad", text: "You’re offline. Nothing was sent." });
      c.busy = true;
      setBusy(job);
      setNotice(null);
      setTick(0);
      const before = c.alerts;
      const offs = c.offs;
      const mine = c.picked;
      const body: AlertsInput = job === "save" ? { kind: "save", v: before.v, sections: mine, csrf, submit: crypto.randomUUID() } : { kind: "test", csrf, submit: crypto.randomUUID() };
      try {
        const o = await post(`${PATH}/change`, body);
        // Turned off meanwhile: that is the last word, whatever this answer says.
        if (c.offs !== offs) return;
        switch (o.kind) {
          case "saved":
            put(o.alerts, ordered(o.alerts.sections));
            if (before.state === "on") setTick(Date.now());
            else setNotice({ at: slot, tone: "good", text: "DMs are on. Check your Discord DMs for the confirmation." });
            return;
          case "tested":
            return setNotice({ at: slot, tone: "good", text: "Test DM sent. Check your Discord DMs." });
          case "conflict": {
            const m = reconcile(before, o.alerts, mine);
            put(o.alerts, m.picked, m.ask);
            const why = m.note ?? "Your DMs were changed in Discord or another tab.";
            return setNotice({ at: slot, tone: "info", text: job === "test" ? `No test was sent. ${why}` : `Not saved. ${why}` });
          }
          case "unknown":
          case "still_saving":
            if (job === "test") return setNotice({ at: slot, tone: "info", text: "No answer came back, so the test may or may not have been sent. Check your Discord DMs." });
            return await settle(before, offs, slot);
          case "duplicate":
            return setNotice({ at: slot, tone: "info", text: "That was already sent.", action: "check" });
          case "paused":
            setLocked(o.message);
            return setNotice(said(o, job, slot));
          case "refused":
            await read(true, slot);
            if (c.offs === offs) setNotice(said(o, job, slot));
            return;
          default:
            return setNotice(said(o, job, slot));
        }
      } finally {
        c.busy = false;
        setBusy(null);
      }
    },
    [csrf, put, read, said, settle],
  );

  /** Also Cancel: the same request, from a setup that isn't finished. */
  const turnOff = useCallback(async (slot: Slot = "top") => {
    const c = at.current;
    if (c.off) return;
    const canceling = c.alerts.state === "pending" || (c.alerts.state === "off" && c.busy);
    if (isOffline()) return setNotice({ at: slot, tone: "bad", text: "You’re offline. Nothing was sent, so DMs may still be on." });
    c.off = true;
    setTurningOff(true);
    setNotice(null);
    setTick(0);
    const before = c.alerts;
    // From here on an earlier save's answer, or a read that began before, changes nothing on the page.
    c.offs++;
    c.seq++;
    const offs = c.offs;
    try {
      let o = await post(`${PATH}/off`, { csrf, submit: crypto.randomUUID() });
      if (c.offs !== offs) return;
      if (o.kind === "unknown" || o.kind === "still_saving" || o.kind === "duplicate") {
        await wait(o.kind === "duplicate" ? POLL_MS : 1_000);
        const seen = await read(true, slot);
        if (seen?.state === "off") o = { kind: "off", alerts: seen, stillSending: 0 };
        else return setNotice({ at: slot, tone: "bad", text: `No answer came back, so DMs may still be on. Press ${canceling ? "Cancel" : "Turn Off"} again.` });
      }
      if (o.kind !== "off") return setNotice(said(o, "off", slot));
      put(o.alerts ?? { ...before, state: "off", sections: [], sentToday: null, pendingUntil: null }, o.alerts && o.alerts.state !== "off" ? ordered(o.alerts.sections) : []);
      setNotice({ at: slot, tone: "good", text: canceling ? canceledText(o.stillSending) : offText(o.stillSending) });
      if (!o.alerts) void read(true);
    } finally {
      c.off = false;
      setTurningOff(false);
    }
  }, [csrf, put, read, said]);

  const check = useCallback(async () => {
    if (at.current.busy) return;
    at.current.busy = true;
    setBusy("check");
    try {
      const seen = await read(true);
      if (!seen) setNotice((n) => (n?.action === "login" ? n : { at: n?.at ?? "top", tone: "bad", text: "Your DMs couldn’t be read. Try again soon.", action: "check" }));
      else setNotice((n) => ({ at: n?.at ?? "top", tone: "info", text: seen.state === "on" ? `DMs are on for ${typeNames(seen.sections)}.` : seen.state === "off" ? "DMs are off." : "DMs are still being set up." }));
    } finally {
      at.current.busy = false;
      setBusy(null);
    }
  }, [read]);

  const on = alerts.state === "on";
  const pending = alerts.state === "pending";
  const canChange = alerts.enabled && !locked && !pending;
  const off = busy !== null || turningOff;
  const ready = !off;
  const held = { "aria-disabled": off || undefined };
  const look = (id: SectionId) => {
    const s = samples[id];
    return s && !s.example && !isCurrent(s.game, clockNow) ? pastExample(s) : s;
  };
  const wanted = (picked.length > 0 ? ordered(picked) : TYPES.map((t) => t.id)).map(look).filter((s) => s !== undefined);
  const sample = wanted.find((s) => !s.example) ?? wanted[0];
  const first = !on && !pending && canChange && picked.length === 0;
  const answer = (slot: Slot) => <Answer notice={notice?.at === slot ? notice : null} busy={busy} inviteUrl={inviteUrl} supportUrl={supportUrl} onLogin={login} onCheck={() => void check()} />;
  const barNotice = notice?.at === "bar";
  const barShown = on && (dirty || ask || tick > 0);

  useEffect(() => {
    // The Save button that was pressed is gone.
    if (tick > 0 && document.activeElement === document.body) bar.current?.focus({ preventScroll: true });
  }, [tick]);

  return (
    <div className="grid items-start gap-x-10 gap-y-12 lg:grid-cols-[minmax(0,1fr)_minmax(0,26rem)]">
      <div className="min-w-0">
        {gameUrl && (on || pending) ? (
          <div className="mb-6 flex flex-wrap items-center gap-x-4 gap-y-2 rounded-xl border bg-surface px-4 py-3">
            <p className="min-w-0 flex-1 basis-52">{on ? "You’re set. Go back to the game you were looking at." : "Confirm in your Discord DMs, then go back to the game."}</p>
            <LinkButton href={gameUrl} icon={<ArrowLeft className="size-4" aria-hidden />}>
              Back to the game
            </LinkButton>
          </div>
        ) : gameUrl ? (
          <a href={gameUrl} className="mb-6 inline-flex items-center gap-1.5 text-sm text-muted-foreground hover:text-foreground">
            <ArrowLeft className="size-4" aria-hidden /> Back to the game
          </a>
        ) : null}
        {locked && <Band label={locked}>Turn Off still works.</Band>}
        {!alerts.enabled && <Band label="DMs are off for everyone right now.">{on ? "Nothing is sent. Your choices are kept." : "They can’t be turned on until that changes."}</Band>}
        {alerts.enabled && alerts.full && !on && <Band label="DMs are full right now.">You can still try.</Band>}
        {pending && (
          <Band label="Waiting for the confirmation DM.">
            Check your Discord DMs. {alerts.pendingUntil && <Until at={alerts.pendingUntil} />}
          </Band>
        )}

        <div className="mb-4 flex min-h-11 flex-wrap items-center justify-between gap-x-4 gap-y-2">
          <h2 className="heading text-3xl">{on ? (alerts.enabled ? "DMs are on" : "DMs are paused") : pending ? "Not on yet" : "Pick your games"}</h2>
          {(on || pending) && (
            <Button variant="secondary" onClick={() => void turnOff()} aria-disabled={turningOff || undefined} aria-busy={turningOff}>
              {turningOff ? <Spinner /> : on && <BellOff className="size-4" aria-hidden />} {pending ? (turningOff ? "Canceling" : "Cancel") : turningOff ? "Turning off" : "Turn Off"}
            </Button>
          )}
        </div>
        {answer("top")}

        <fieldset disabled={!canChange || !ready} className="min-w-0">
          <legend className="sr-only">Game types</legend>
          <div className="grid gap-4 sm:grid-cols-2">
            {TYPES.map((t) => (
              <Card key={t.id} type={t} checked={picked.includes(t.id)} words={cardWords(alerts, t.id, picked.includes(t.id))} onChange={() => pick(picked.includes(t.id) ? picked.filter((x) => x !== t.id) : ordered([...picked, t.id]))} />
            ))}
          </div>
        </fieldset>

        {!on && !pending && (
          <div className="mt-6 flex flex-wrap items-center gap-x-5 gap-y-3">
            <Button size="lg" className={cn("max-sm:w-full", first && "key-wait text-muted-foreground disabled:opacity-100")} onClick={() => void run("save")} disabled={!canChange || picked.length === 0} {...held} aria-busy={busy === "save"} aria-describedby={first ? "pick-one about-limit" : "about-limit"}>
              {busy === "save" && <Spinner />} {busy === "save" ? "Sending the confirmation DM" : "Turn On DMs"}
            </Button>
            {first && <p id="pick-one">Pick at least one.</p>}
            {/* Nothing is on yet, but a save under way can be called off. */}
            {busy === "save" && (
              <Button size="lg" variant="secondary" className="max-sm:w-full" onClick={() => void turnOff("main")} aria-disabled={turningOff || undefined} aria-busy={turningOff}>
                {turningOff && <Spinner />} Cancel
              </Button>
            )}
          </div>
        )}

        {answer("main")}

        {/* Always there, so what appears in it is announced. Its own place is right under the cards, so Send Test DM below is never under it. */}
        <div ref={bar} tabIndex={-1} className={cn("sticky bottom-4 z-20", (barShown || barNotice) && "mt-6 space-y-3")}>
          {answer("bar")}
          {tick > 0 && !dirty && <p className="rounded-xl border border-border-strong bg-surface px-4 py-3 font-semibold text-good shadow-lg" aria-hidden>Saved</p>}
        {on && ask && (
          <div role="group" aria-label="Choose which to keep" className="notice rounded-lg px-4 py-3 shadow-lg">
            <p className="font-semibold">Your game types changed since you opened this page.</p>
            <dl className="mt-2 grid grid-cols-[auto_1fr] gap-x-4 gap-y-1">
              <dt className="text-muted-foreground">Mine</dt>
              <dd>{typeNames(picked) || "None"}</dd>
              <dt className="text-muted-foreground">Saved now</dt>
              <dd>{typeNames(alerts.sections) || "None"}</dd>
            </dl>
            <div className="mt-3 flex flex-wrap gap-3">
              {picked.length > 0 && (
                <Button size="sm" variant="secondary" onClick={() => void run("save")} disabled={!canChange} {...held} aria-busy={busy === "save"}>
                  {busy === "save" && <Spinner />} Save mine
                </Button>
              )}
              <Button size="sm" variant="secondary" onClick={() => ready && put(alerts, ordered(alerts.sections))} {...held}>
                Keep what’s saved
              </Button>
            </div>
          </div>
        )}
        {on && dirty && !ask && (
          <div role="region" aria-label="Unsaved changes" className="flex flex-wrap items-center gap-x-4 gap-y-3 rounded-xl border border-border-strong bg-surface px-4 py-3 shadow-lg">
            <p className="min-w-0 flex-1 basis-52">{picked.length === 0 ? "No game type is picked. To stop all DMs, turn them off." : "You have unsaved changes."}</p>
            <div className="flex gap-3 max-sm:w-full max-sm:[&>button]:flex-1">
              <Button variant="secondary" onClick={() => ready && pick(ordered(alerts.sections))} {...held}>
                Discard
              </Button>
              {picked.length === 0 ? (
                <Button onClick={() => void turnOff()} aria-disabled={turningOff || undefined} aria-busy={turningOff}>
                  {turningOff && <Spinner />} {turningOff ? "Turning off" : "Turn Off"}
                </Button>
              ) : (
                <Button onClick={() => void run("save")} disabled={!canChange} {...held} aria-busy={busy === "save"}>
                  {busy === "save" && <Spinner />} {busy === "save" ? "Saving" : "Save"}
                </Button>
              )}
            </div>
          </div>
        )}
        </div>

        <div id="about-limit" className="mt-5 flex min-h-10 flex-wrap items-center justify-between gap-x-4 gap-y-3">
          <p className="text-muted-foreground">
            {limitLine(alerts)}
          </p>
          {on && alerts.enabled && (
            <Button variant="secondary" onClick={() => void run("test")} disabled={!!locked} {...held} aria-busy={busy === "test"}>
              {busy === "test" ? <Spinner /> : <Send className="size-4" aria-hidden />} {busy === "test" ? "Sending" : "Send Test DM"}
            </Button>
          )}
        </div>
        {answer("test")}
        <p role="status" className="sr-only">
          {tick > 0 && "Saved"}
        </p>
      </div>

      <Preview sample={sample} now={clockNow} inviteUrl={inviteUrl} supportUrl={supportUrl} />
    </div>
  );
}

function Band({ label, children }: { label: string; children: ReactNode }) {
  return (
    <p role="status" className="mb-6 rounded-lg border border-border-strong bg-surface p-5">
      <span className="font-semibold">{label}</span> {children}
    </p>
  );
}

/** A time in the visitor's own clock, once the page runs there. */
function Until({ at }: { at: string }) {
  const [text, setText] = useState("");
  useEffect(() => {
    const t = setTimeout(() => setText(clock(Date.parse(at))), 0);
    return () => clearTimeout(t);
  }, [at]);
  return text ? <>If nothing comes, you can try again after {text}.</> : null;
}

/** A whole card to press. */
function Card({ type, checked, words, onChange }: { type: (typeof TYPES)[number]; checked: boolean; words: string | null; onChange: () => void }) {
  const Icon = HUE_ICON[type.id]!;
  return (
    <label data-hue={type.id} className="tile relative flex min-h-36 cursor-pointer flex-col justify-between gap-4 rounded-xl border p-5">
      <input type="checkbox" checked={checked} onChange={onChange} className="sr-only" aria-label={type.name} aria-describedby={words ? `words-${type.id}` : undefined} />
      <span className="flex items-center gap-4 pr-8">
        <IconTile icon={Icon} on={checked} className="size-13 [&_svg]:size-7" />
        <span className="min-w-0">
          <span className="heading block text-[1.6rem] leading-tight">{type.name}</span>
          {words && (
            <span id={`words-${type.id}`} className={cn("block font-semibold", words === "On" ? "text-good" : "text-muted-foreground")} aria-hidden>
              {words}
            </span>
          )}
        </span>
      </span>
      <span className="flex flex-wrap gap-2.5" aria-hidden>
        {type.launchers.map((id) => (
          <LauncherIcon key={id} id={id} emoji={launcherEmoji(id)} size={26} className="size-6.5" />
        ))}
      </span>
      <span className="tile-tick absolute top-4 right-4 grid size-6 place-items-center rounded-full" aria-hidden>
        <Check className="size-4" strokeWidth={3} />
      </span>
    </label>
  );
}

function Answer({ notice: n, busy, inviteUrl, supportUrl, onLogin, onCheck }: { notice: Notice | null; busy: Job | null; inviteUrl: string | null; supportUrl: string | null; onLogin: () => void; onCheck: () => void }) {
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    // What was pressed may be gone: keyboard focus goes to the answer instead of the top of the page.
    if (!n) return;
    // Under the header and above the save bar, without scrolling for it.
    // The save bar's own answer is always in view.
    if (!n.quiet && n.at !== "bar") box.current?.scrollIntoView({ block: "nearest" });
    if (document.activeElement === document.body) box.current?.focus({ preventScroll: true });
  }, [n]);
  const extra = useMemo(() => n && (n.action || n.help === "server"), [n]);
  return (
    <div ref={box} tabIndex={-1} role={n?.tone === "bad" ? "alert" : "status"} className={n && n.at !== "bar" ? "my-4 scroll-mb-4" : undefined}>
      {n && (
        <div data-tone={n.tone} className="notice rounded-lg px-4 py-3">
          <p className="font-semibold">{n.text}</p>
          {n.help === "closed" && <p className="mt-1">In Discord, open a server you share with BunnyNexus, then Privacy Settings, and allow direct messages.</p>}
          {n.help === "server" && <p className="mt-1">Add BunnyNexus to a server of yours, or join its support server.</p>}
          {extra && (
            <div className="mt-3 flex flex-wrap gap-3">
              {n.help === "server" && inviteUrl && (
                <LinkButton href={inviteUrl} size="sm" newTab>
                  Add to Discord
                </LinkButton>
              )}
              {n.help === "server" && supportUrl && (
                <LinkButton href={supportUrl} size="sm" variant="secondary" newTab>
                  Join support server
                </LinkButton>
              )}
              {n.action === "login" && (
                <Button size="sm" onClick={onLogin}>
                  Log in again
                </Button>
              )}
              {n.action === "reload" && (
                <Button size="sm" onClick={() => window.location.reload()}>
                  Reload
                </Button>
              )}
              {n.action === "check" && (
                <Button size="sm" variant="secondary" onClick={onCheck} aria-disabled={busy !== null || undefined}>
                  Check again
                </Button>
              )}
            </div>
          )}
        </div>
      )}
    </div>
  );
}

/** A picture of Discord: how a DM looks. Nothing in it can be pressed. */
function Preview({ sample, now, inviteUrl, supportUrl }: { sample: Sample | undefined; now: number; inviteUrl: string | null; supportUrl: string | null }) {
  return (
    <section aria-label="Preview" className="min-w-0">
      <h2 className="heading mb-4 flex min-h-11 items-center gap-3 text-3xl">
        Preview {sample?.example && <span className="rounded-md border border-border-strong px-2.5 py-1 font-sans text-sm font-semibold text-muted-foreground">Example</span>}
      </h2>
      {sample && <p className="sr-only">{sample.example ? "An example of a DM" : `A DM about ${sample.game.postTitle}`}, with an Unsubscribe button.</p>}
      <div inert className="overflow-hidden rounded-xl border-2 border-dashed border-border-strong bg-[#1a1a1e]">
        {sample && <DiscordPreview game={sample.game} art={sample.art} now={now} reference={sample.reference} inviteUrl={inviteUrl} supportUrl={supportUrl} whole dm past={sample.example} />}
      </div>
    </section>
  );
}
