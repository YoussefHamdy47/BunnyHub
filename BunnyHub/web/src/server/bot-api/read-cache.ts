import "server-only";
import type { Result } from "./client";

/**
 * Section 8.4 for public reads: each answer is kept 60 s, then served stale while one refresh runs in the
 * background. When the bot can't answer (restarting, down, retried once already), the last good answer keeps being
 * served, however old, with its age, so public pages stay up while the bot restarts (section 2.4).
 * An answer the bot marks as still loading (it has just started) never replaces a good one and is asked for again
 * after a few seconds, so a bot restart can't empty a page for a minute. A burst of
 * visitors costs the bot about one call per minute per key. Bounded: at most `maxEntries` keys.
 */
export type Cached<T> = { data: T; fetchedAt: number; stale: boolean };

type Entry<T> = { data: T; fetchedAt: number; loading: boolean };
/** How soon a "still loading" answer is asked for again. */
export const LOADING_MS = 5_000;

export class ReadCache {
  private readonly entries = new Map<string, Entry<unknown>>();
  private readonly loading = new Map<string, Promise<Entry<unknown> | null>>();

  constructor(
    private readonly freshMs = 60_000,
    private readonly maxEntries = 200,
    private readonly now: () => number = Date.now,
  ) {}

  /** The cached answer, refreshing as above; null only when the bot has never answered for this key. */
  async get<T>(key: string, load: () => Promise<Result<T>>, loading: (data: T) => boolean = () => false): Promise<Cached<T> | null> {
    const entry = this.entries.get(key) as Entry<T> | undefined;
    if (entry && this.now() - entry.fetchedAt < (entry.loading ? LOADING_MS : this.freshMs)) return cached(entry, false);
    const refresh = this.refresh(key, load, loading);
    // A loading answer isn't worth showing again: wait for the new one.
    if (entry && !entry.loading) {
      // Serve stale now; the refresh lands for the next visitor.
      refresh.catch(() => undefined);
      return cached(entry, true);
    }
    const loaded = (await refresh) ?? entry;
    return loaded ? cached(loaded, false) : null;
  }

  private refresh<T>(key: string, load: () => Promise<Result<T>>, loading: (data: T) => boolean): Promise<Entry<T> | null> {
    const running = this.loading.get(key) as Promise<Entry<T> | null> | undefined;
    if (running) return running;
    const p = load()
      .then((r) => {
        if (!r.ok) return null;
        const e: Entry<T> = { data: r.data, fetchedAt: this.now(), loading: loading(r.data) };
        const before = this.entries.get(key) as Entry<T> | undefined;
        if (e.loading && before && !before.loading) return before;
        this.entries.delete(key);
        this.entries.set(key, e);
        while (this.entries.size > this.maxEntries) {
          const oldest = this.entries.keys().next().value;
          if (oldest === undefined) break;
          this.entries.delete(oldest);
        }
        return e;
      })
      .catch(() => null)
      .finally(() => this.loading.delete(key));
    this.loading.set(key, p);
    return p;
  }
}

function cached<T>(e: Entry<T>, stale: boolean): Cached<T> {
  return { data: e.data, fetchedAt: e.fetchedAt, stale };
}
