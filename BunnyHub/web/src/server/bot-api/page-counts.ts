import "server-only";
import type { Result } from "./client";

/**
 * Page counts for POST /internal/v1/stats (sections 5.4, 6.4): views, ref counts and clicks per hour and path,
 * counts only, no visitor data. Sent once a minute.
 *
 * Resend rule (section 17, phase 4.1): when the bot can't take a batch (503 unavailable during a MongoDB outage,
 * busy, rate limited, unreachable), the rows are kept and sent again with the next batch. Rows older than 2 hours
 * are dropped here as the bot would drop them, so a long outage loses at most those. A 400 means the rows
 * themselves are wrong; they are dropped so they can't block later batches.
 */
export const MAX_AGE_MS = 2 * 60 * 60_000;
export const MAX_COUNT = 10_000;
export const MAX_ROWS = 1_000;
export const REFS = ["discord", "topgg"] as const;
export type Ref = (typeof REFS)[number];
const PATH = /^\/[a-z0-9/_:.-]{0,100}$/;

export type Row = { hour: string; path: string; views: number; refs: Partial<Record<Ref, number>>; clicks: number };

function hourOf(ms: number): string {
  const d = new Date(ms);
  d.setUTCMinutes(0, 0, 0);
  return d.toISOString().replace(".000Z", "Z");
}

const add = (a: number, b: number) => Math.min(MAX_COUNT, a + b);

export class PageCounts {
  private rows = new Map<string, Row>();
  private sending = false;

  constructor(private readonly now: () => number = Date.now) {}

  /** Count one page view (with its ?ref= when it is a known one) or one click. Unknown paths are ignored. */
  record(path: string, what: { view?: boolean; ref?: string | null; click?: boolean }): void {
    if (!PATH.test(path)) return;
    const hour = hourOf(this.now());
    const key = `${hour}|${path}`;
    let row = this.rows.get(key);
    if (!row) {
      if (this.rows.size >= MAX_ROWS) return;
      row = { hour, path, views: 0, refs: {}, clicks: 0 };
      this.rows.set(key, row);
    }
    if (what.view) row.views = add(row.views, 1);
    if (what.click) row.clicks = add(row.clicks, 1);
    const ref = what.ref as Ref | undefined;
    if (ref && REFS.includes(ref)) row.refs[ref] = add(row.refs[ref] ?? 0, 1);
  }

  /** Rows waiting to be sent, without any older than 2 hours. */
  pending(): Row[] {
    const cutoff = this.now() - MAX_AGE_MS;
    for (const [key, row] of this.rows) if (Date.parse(row.hour) < cutoff) this.rows.delete(key);
    return [...this.rows.values()].map((r) => ({ ...r, refs: { ...r.refs } }));
  }

  /** Send everything pending; keep it when the bot can't take it now. */
  async flush(send: (rows: Row[]) => Promise<Result<undefined>>): Promise<"sent" | "kept" | "dropped" | "empty"> {
    if (this.sending) return "kept";
    const batch = this.pending();
    if (batch.length === 0) return "empty";
    this.sending = true;
    // Counting goes on while the batch is out: take the batch's rows away now and merge them back if it fails.
    for (const r of batch) this.rows.delete(`${r.hour}|${r.path}`);
    try {
      const result = await send(batch);
      if (result.ok) return "sent";
      const f = result.failure;
      if (f.kind === "api" && f.status === 400) return "dropped";
      this.merge(batch);
      return "kept";
    } catch {
      this.merge(batch);
      return "kept";
    } finally {
      this.sending = false;
    }
  }

  private merge(batch: Row[]) {
    for (const r of batch) {
      const key = `${r.hour}|${r.path}`;
      const now = this.rows.get(key);
      if (!now) {
        if (this.rows.size < MAX_ROWS) this.rows.set(key, r);
        continue;
      }
      now.views = add(now.views, r.views);
      now.clicks = add(now.clicks, r.clicks);
      for (const ref of REFS) if (r.refs[ref]) now.refs[ref] = add(now.refs[ref] ?? 0, r.refs[ref]!);
    }
  }
}
