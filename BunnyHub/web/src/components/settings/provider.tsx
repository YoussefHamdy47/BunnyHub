"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { save } from "@/app/dashboard/[guildId]/actions";
import { Restarting } from "@/components/site/restarting";
import { isOffline } from "@/lib/online";
import { fromBot, partsOf, same, savedForm, withoutPost, worthSaying, type Form } from "@/lib/settings";
import type { Change, Outcome } from "@/lib/write-input";
import type { Guild } from "@/server/bot-api/schemas";

/**
 * One settings page: the settings as the bot last confirmed them, and what was typed but not saved yet. Nothing typed
 * is shown as saved until the bot's answer says so, one change runs at a time, and nothing is ever sent twice.
 */
export type Parts = ReturnType<typeof partsOf>;
export type Notice = { tone: "good" | "bad" | "info"; text: string; action?: "login" | "check" | "continue" | "reload"; parts?: Parts; /** Of several saves: which are in and which aren't. */ also?: string };
type Entry = { draft: Form; base: Form };

type Ctx = {
  guild: Guild;
  /** Why nothing can be changed now; null when it can. */
  locked: string | null;
  busy: string | null;
  drafts: Record<string, Entry>;
  notices: Record<string, Notice>;
  set: (key: string, value: Form) => void;
  discard: (key: string) => void;
  /** The card whose form came back after logging in again or a reload. */
  resumed: string | null;
  restarting: boolean;
  /** True when the bot confirmed it. `draft`: the form as shown, when it wasn't typed in. */
  run: (key: string, change: Change, draft?: Form) => Promise<boolean>;
  tell: (key: string, notice: Notice | null) => void;
  /** Forgets what was typed, and leaves the answer. */
  drop: (key: string) => void;
  /** Adds to the answer shown. */
  also: (key: string, text: string) => void;
  /** A whole change is in: the row's tick for a few seconds, and said aloud. `row` "*" is every row. */
  saved: string | null;
  done: (row: string, name: string) => void;
  login: () => void;
  check: (key: string) => Promise<void>;
  reload: () => void;
};

const Settings = createContext<Ctx | null>(null);

const POLL_MS = 4_000;
const POLLS = 3;
/** Longer than the bot's own limit for a change, so this only ends a wait for a lost answer. */
const SAVE_MS = 45_000;
const READ_MS = 12_000;
const OFFLINE = "You’re offline. Nothing was sent, and what you typed is kept. Save again once you’re back online.";
const TICK_MS = 4_000;
const KEPT_MS = 15 * 60_000;
/** Cards whose typed values are lost by leaving. */
const TYPED = /^(section|ping|deals)(:|$)/;

const without = <T,>(all: Record<string, T>, key: string): Record<string, T> => Object.fromEntries(Object.entries(all).filter(([k]) => k !== key));
const wait = (ms: number) => new Promise<void>((done) => setTimeout(done, ms));
const shape = (f: unknown) => (f !== null && typeof f === "object" ? Object.keys(f).sort().join() : typeof f);

function tryAgainAt(seconds: number): string {
  const at = new Date(Date.now() + seconds * 1000).toLocaleTimeString([], { hour: "numeric", minute: "2-digit", second: "2-digit" });
  return `Too many changes in a short time. Try again at ${at}.`;
}

/** What was typed before logging in again, when it is this person's, recent and still fits the forms. */
function kept(store: string, userId: string, guild: Guild): { key: string | null; login: boolean; drafts: Record<string, Entry> } | null {
  try {
    const k = JSON.parse(sessionStorage.getItem(store) ?? "null") as { userId?: unknown; at?: unknown; key?: unknown; login?: unknown; drafts?: Record<string, Entry> } | null;
    sessionStorage.removeItem(store);
    if (!k || k.userId !== userId || typeof k.at !== "number" || Date.now() - k.at > KEPT_MS || !k.drafts) return null;
    const fits = Object.entries(k.drafts).filter(([key, e]) => {
      const want = shape(savedForm(guild, key));
      return shape(e?.draft) === want && shape(e?.base) === want;
    });
    return { key: typeof k.key === "string" ? k.key : null, login: k.login !== false, drafts: Object.fromEntries(fits) };
  } catch {
    return null;
  }
}

export function SettingsProvider({ initial, csrf, userId, paused, path, children }: { initial: Guild; csrf: string; userId: string; paused: string | null; path: string; children: ReactNode }) {
  const [guild, setGuild] = useState(initial);
  const [drafts, setDrafts] = useState<Record<string, Entry>>({});
  const [notices, setNotices] = useState<Record<string, Notice>>({});
  const [locked, setLocked] = useState<string | null>(paused);
  const [restarting, setRestarting] = useState(false);
  const [busy, setBusy] = useState<string | null>(null);
  const [resumed, setResumed] = useState<string | null>(null);
  const [tick, setTick] = useState<{ row: string; name: string; at: number } | null>(null);
  // The settings as last confirmed, for a change that follows another at once.
  const latest = useRef(initial);
  const show = useCallback((g: Guild) => {
    latest.current = g;
    setGuild(g);
  }, []);
  // Set at once, before React renders, so a second click in the same moment does nothing.
  const lock = useRef(false);
  const leaving = useRef(false);
  const lastAsked = useRef<string | null>(null);
  const store = `bn:draft:${path}`;

  const tell = useCallback((key: string, notice: Notice | null) => setNotices((n) => (notice ? { ...n, [key]: notice } : without(n, key))), []);

  const also = useCallback((key: string, text: string) => {
    setNotices((n) => {
      const at = n[key] ?? { tone: "info" as const, text: "" };
      return { ...n, [key]: { ...at, tone: at.tone === "good" ? "info" : at.tone, also: text } };
    });
  }, []);
  const drop = useCallback((key: string) => setDrafts((d) => without(d, key)), []);
  const done = useCallback((row: string, name: string) => setTick({ row, name, at: Date.now() }), []);
  useEffect(() => {
    if (!tick) return;
    const t = setTimeout(() => setTick(null), TICK_MS);
    return () => clearTimeout(t);
  }, [tick]);

  const dirty = Object.entries(drafts).some(([k, e]) => TYPED.test(k) && !same(e.draft, savedForm(guild, k)));
  useEffect(() => {
    if (!dirty) return;
    const root = document.documentElement;
    root.dataset.unsaved = "";
    const warn = (e: BeforeUnloadEvent) => {
      if (!leaving.current) e.preventDefault();
    };
    window.addEventListener("beforeunload", warn);
    return () => {
      delete root.dataset.unsaved;
      window.removeEventListener("beforeunload", warn);
    };
  }, [dirty]);

  useEffect(() => {
    // The browser's Back button may bring back an old copy of the page: show the settings as they are now.
    const back = (e: PageTransitionEvent) => {
      if (e.persisted) window.location.reload();
    };
    window.addEventListener("pageshow", back);
    return () => window.removeEventListener("pageshow", back);
  }, []);

  useEffect(() => {
    // Back from logging in again: the form as it was, and nothing is sent.
    const t = setTimeout(() => {
      const k = kept(store, userId, initial);
      if (!k) return;
      setDrafts(k.drafts);
      setResumed(k.key ?? Object.keys(k.drafts)[0] ?? null);
      if (k.key) setNotices({ [k.key]: { tone: "info", text: k.login ? "You’re logged in again. Nothing was sent: check it and confirm." : "What you typed is back. Check the settings before you save." } });
    }, 0);
    return () => clearTimeout(t);
  }, [store, userId, initial]);

  const set = useCallback(
    (key: string, value: Form) => {
      const now = savedForm(guild, key);
      setDrafts((d) => (same(value, now) ? without(d, key) : { ...d, [key]: { draft: value, base: d[key]?.base ?? now } }));
      tell(key, null);
    },
    [guild, tell],
  );

  const discard = useCallback(
    (key: string) => {
      setDrafts((d) => without(d, key));
      tell(key, null);
    },
    [tell],
  );

  const keep = useCallback(
    (login: boolean) => {
      try {
        sessionStorage.setItem(store, JSON.stringify({ userId, at: Date.now(), key: lastAsked.current, login, drafts }));
      } catch {
        // Storage blocked: the form can't be kept, the rest still works.
      }
      leaving.current = true;
    },
    [drafts, store, userId],
  );

  const reload = useCallback(() => {
    keep(false);
    window.location.reload();
  }, [keep]);

  const login = useCallback(() => {
    keep(true);
    window.location.assign(new URL(`/auth/login?quiet=1&next=${encodeURIComponent(path)}`, window.location.origin));
  }, [keep, path]);

  /** The real settings, read again. Null when they couldn't be read. */
  const read = useCallback(async (): Promise<Guild | null> => {
    try {
      const r = await fetch(`/dashboard/${initial.id}/state`, { cache: "no-store", redirect: "error", signal: AbortSignal.timeout(READ_MS) });
      if (!r.ok) return null;
      const g = (await r.json()) as Guild;
      return g.id === initial.id ? g : null;
    } catch {
      return null;
    }
  }, [initial.id]);

  /** Shows the real settings for a card whose change may or may not have been saved. Reads only. */
  const settle = useCallback(
    async (key: string, before: Guild, draft: Form | undefined, polls: number) => {
      let seen: Guild | null = null;
      for (let i = 0; i < polls; i++) {
        if (polls > 1) await wait(POLL_MS);
        const now = await read();
        if (!now) continue;
        seen = now;
        show(now);
        if (now.v !== before.v) break;
      }
      if (!seen) return tell(key, { tone: "bad", text: "The settings couldn’t be read; the connection may be bad. Nothing was sent again.", action: "check" });
      if (draft !== undefined && TYPED.test(key) && same(withoutPost(draft), withoutPost(savedForm(seen, key)))) {
        setDrafts((d) => without(d, key));
        return tell(key, { tone: "good", text: "Your change is saved." });
      }
      if (seen.v !== before.v) return tell(key, { tone: "info", text: "The settings changed. These are the settings now; check that yours is there before you save again." });
      tell(key, { tone: "info", text: "No change is saved yet. It may still be finishing, so check again before you save again.", action: "check" });
    },
    [read, show, tell],
  );

  const check = useCallback(
    async (key: string) => {
      if (lock.current) return;
      lock.current = true;
      setBusy(key);
      try {
        await settle(key, latest.current, drafts[key]?.draft, 1);
      } finally {
        lock.current = false;
        setBusy(null);
      }
    },
    [drafts, settle],
  );

  const run = useCallback(
    async (key: string, change: Change, draft?: Form): Promise<boolean> => {
      const bad = (notice: Notice): false => (tell(key, notice), false);
      if (lock.current || locked) return false;
      if (isOffline()) return bad({ tone: "bad", text: OFFLINE });
      lock.current = true;
      lastAsked.current = key;
      setBusy(key);
      tell(key, null);
      setRestarting(false);
      const now = latest.current;
      const mine = drafts[key] ?? (draft === undefined ? undefined : { draft, base: savedForm(now, key) });
      if (mine) setDrafts((d) => ({ ...d, [key]: mine }));
      try {
        let out: Outcome | null;
        try {
          out = await Promise.race([save({ guildId: now.id, v: now.v, csrf, submit: crypto.randomUUID(), change }), wait(SAVE_MS).then(() => null)]);
        } catch {
          out = { kind: "unknown" };
        }
        if (!out) {
          // The request may still be on its way, and a later save would wait behind it: only a reload is safe.
          setLocked("A save got no answer. Reload the page to see the settings as they are.");
          return bad({ tone: "bad", text: "The connection is too slow or was lost, so this may or may not have been saved. What you typed is kept when you reload.", action: "reload" });
        }
        switch (out.kind) {
          case "saved":
            show(out.guild);
            setDrafts((d) => without(d, key));
            // Said only when it adds something. An older answer may describe settings this change replaced.
            setNotices((n) => {
              const rest = Object.fromEntries(Object.entries(n).filter(([, x]) => x.tone !== "good"));
              const text = worthSaying(out.message);
              return text ? { ...rest, [key]: { tone: "info", text } } : without(rest, key);
            });
            return true;
          case "conflict": {
            const now = savedForm(out.guild, key);
            show(out.guild);
            if (mine && TYPED.test(key) && same(withoutPost(mine.draft), withoutPost(now))) {
              setDrafts((d) => without(d, key));
              return bad({ tone: "info", text: "The settings changed since you opened this page, and they are now the same as yours." });
            }
            if (mine && TYPED.test(key) && !same(mine.base, now)) return bad({ tone: "bad", text: "Not saved. Choose which settings to keep." });
            return bad({
              tone: "bad",
              text: mine ? "Not saved: other settings in this server changed since you opened this page. Yours are kept; save again if they’re still right." : "Nothing was done: the settings changed since you opened this page. They’re shown now; check them and try again.",
            });
          }
          case "partial":
            if (out.guild) show(out.guild);
            return bad({ tone: "bad", text: fromBot(out.message), action: "continue", parts: partsOf(out.message) });
          case "refused":
          case "blocked":
          case "later":
            return bad({ tone: "bad", text: fromBot(out.message) });
          case "limited":
            return bad({ tone: "bad", text: tryAgainAt(out.retryAfter) });
          case "paused":
          case "forbidden":
            setLocked(fromBot(out.message));
            return bad({ tone: "bad", text: fromBot(out.message) });
          case "restarting":
            setRestarting(true);
            return false;
          case "reauth":
            return bad({ tone: "info", text: "Log in with Discord again to confirm it’s you. You’ll come back here and confirm once more.", action: "login" });
          case "login":
            return bad({ tone: "info", text: "You’re logged out. Log in again; what you typed is kept.", action: "login" });
          case "duplicate":
            return bad({ tone: "info", text: "That was already sent. Check the settings before you save again.", action: "check" });
          default:
            tell(key, {
              tone: "info",
              text: out.kind === "still_saving" ? "Still saving. The settings will be read again in a few seconds." : "No answer came back, so it may or may not have been saved. Reading the settings again…",
            });
            await settle(key, now, mine?.draft, POLLS);
            return false;
        }
      } finally {
        lock.current = false;
        setBusy(null);
      }
    },
    [csrf, drafts, locked, settle, show, tell],
  );

  const value = useMemo<Ctx>(() => ({ guild, locked, busy, drafts, notices, resumed, restarting, saved: tick?.row ?? null, done, set, discard, drop, run, tell, also, login, check, reload }), [guild, locked, busy, drafts, notices, resumed, restarting, tick, done, set, discard, drop, run, tell, also, login, check, reload]);
  return (
    <Settings.Provider value={value}>
      {children}
      <p role="status" className="sr-only">
        {tick && `${tick.name}: saved`}
      </p>
    </Settings.Provider>
  );
}

/** Why nothing can be changed now, for a page or a panel. */
export function Blocked({ sticky = false }: { sticky?: boolean }) {
  const { locked, restarting } = useSettings();
  return (
    <>
      {locked && (
        <p role="status" className="mb-6 rounded-lg border border-border-strong bg-surface p-5">
          <span className="font-semibold">Read only.</span> {locked}
        </p>
      )}
      {restarting && (
        <div className={sticky ? "sticky top-20 z-10 mb-6" : "mb-6"}>
          <Restarting />
        </div>
      )}
    </>
  );
}

export function useSettings(): Ctx {
  const c = useContext(Settings);
  if (!c) throw new Error("outside SettingsProvider");
  return c;
}

