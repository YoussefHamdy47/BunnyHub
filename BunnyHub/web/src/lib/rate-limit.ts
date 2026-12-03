/**
 * Section 10.1: the website's own token buckets, per visitor. In memory (one instance), bounded LRU, a bucket
 * forgotten after 10 idle minutes. "Rate" is tokens per minute, refilled continuously; "burst" is the bucket size.
 */
export type LimitClass = "page" | "api" | "auth" | "auth-global" | "dash-read" | "dash-write" | "alerts-off";

export const LIMITS: Record<LimitClass, { perMinute: number; burst: number }> = {
  page: { perMinute: 120, burst: 40 },
  api: { perMinute: 60, burst: 20 },
  auth: { perMinute: 10, burst: 5 },
  "auth-global": { perMinute: 60, burst: 30 },
  "dash-read": { perMinute: 60, burst: 20 },
  "dash-write": { perMinute: 10, burst: 5 },
  /** Turning your own DMs off; nothing else uses it up. */
  "alerts-off": { perMinute: 10, burst: 10 },
};

export const IDLE_MS = 10 * 60_000;
export const MAX_KEYS = 20_000;

export type Decision = { allowed: true } | { allowed: false; retryAfter: number };

type Bucket = { tokens: number; at: number };

export class RateLimiter {
  private readonly buckets = new Map<string, Bucket>();

  constructor(
    private readonly now: () => number = Date.now,
    private readonly maxKeys = MAX_KEYS,
  ) {}

  take(cls: LimitClass, key: string): Decision {
    const { perMinute, burst } = LIMITS[cls];
    const id = `${cls}|${key}`;
    const now = this.now();
    let b = this.buckets.get(id);
    if (b && now - b.at > IDLE_MS) b = undefined;
    const perMs = perMinute / 60_000;
    const tokens = b ? Math.min(burst, b.tokens + (now - b.at) * perMs) : burst;
    // Re-insert so the Map's order is least recently used first.
    this.buckets.delete(id);
    if (tokens >= 1) {
      this.buckets.set(id, { tokens: tokens - 1, at: now });
      this.evict();
      return { allowed: true };
    }
    this.buckets.set(id, { tokens, at: now });
    this.evict();
    return { allowed: false, retryAfter: Math.max(1, Math.ceil((1 - tokens) / perMs / 1000)) };
  }

  get size(): number {
    return this.buckets.size;
  }

  private evict() {
    while (this.buckets.size > this.maxKeys) {
      const oldest = this.buckets.keys().next().value;
      if (oldest === undefined) break;
      this.buckets.delete(oldest);
    }
  }
}
