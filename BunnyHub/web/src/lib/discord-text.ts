/** Texts as Discord and the bot write them, for the post preview. Times are shown in UTC (the server's clock). */

const DAY = 86_400_000;
const day = (ms: number) => Math.floor(ms / DAY);

/** A message's time ("Today at 9:17 AM", "12/1/26, 9:17 AM"), or a `<t:…:f>` ("December 3, 2026 at 4:00 PM"). */
export function postTime(at: string, now: number, long = false): string {
  const d = new Date(at);
  const time = d.toLocaleTimeString("en-US", { hour: "numeric", minute: "2-digit", timeZone: "UTC" });
  if (long) return `${d.toLocaleDateString("en-US", { month: "long", day: "numeric", year: "numeric", timeZone: "UTC" })} at ${time}`;
  const ago = day(now) - day(d.getTime());
  if (ago === 0) return time;
  if (ago === 1) return `Yesterday at ${time}`;
  return `${d.toLocaleDateString("en-US", { month: "numeric", day: "numeric", year: "2-digit", timeZone: "UTC" })}, ${time}`;
}

/** `<t:…:D>`: "March 13, 2025". */
export function postDay(at: string): string {
  return new Date(at).toLocaleDateString("en-US", { month: "long", day: "numeric", year: "numeric", timeZone: "UTC" });
}

/** `<t:…:R>`: "in 14 hours", "in 3 days", "2 hours ago". */
export function relative(at: string, now: number): string {
  const ms = Date.parse(at) - now;
  const abs = Math.abs(ms);
  const unit = (n: number, name: string) => `${n === 1 ? (name === "hour" ? "an" : "a") : n} ${name}${n === 1 ? "" : "s"}`;
  const text =
    abs < 45_000
      ? "a few seconds"
      : abs < 45 * 60_000
        ? unit(Math.max(1, Math.round(abs / 60_000)), "minute")
        : abs < 22 * 3_600_000
          ? unit(Math.max(1, Math.round(abs / 3_600_000)), "hour")
          : abs < 26 * DAY
            ? unit(Math.max(1, Math.round(abs / DAY)), "day")
            : unit(Math.max(1, Math.round(abs / (30.4 * DAY))), "month");
  return ms >= 0 ? `in ${text}` : `${text} ago`;
}

/** Quarters filled per star, as the bot's Stars: 78% is 3.9 stars, to the nearest quarter. */
export function starQuarters(percent: number): number[] {
  const total = Math.round(Math.min(5, Math.max(0, percent / 20)) * 4);
  return [0, 1, 2, 3, 4].map((i) => Math.min(4, Math.max(0, total - i * 4)));
}

/** 950, 1.2K, 12K, 1.3M, as the bot's Stars.count. */
export function starCount(n: number): string {
  const trim = (v: number) => (Number.isInteger(v) ? String(v) : v.toFixed(1));
  if (n < 1_000) return String(n);
  if (n < 10_000) return `${trim(Math.floor(n / 100) / 10)}K`;
  if (n < 1_000_000) return `${Math.floor(n / 1_000)}K`;
  return `${trim(Math.floor(n / 100_000) / 10)}M`;
}
