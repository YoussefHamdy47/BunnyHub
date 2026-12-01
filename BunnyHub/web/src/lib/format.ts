/** Small formatting helpers for the public pages; `now` is passed in so they can be tested. */

export type EndsIn = { text: string; soon: boolean };

/** "Ends in 3 days", "Ends in 5 h", "Ends in about 2 days" (an estimate), "No end date" when the store gives none. */
export function endsIn(endsAt: string | null, estimated: boolean, now: number): EndsIn {
  if (!endsAt) return { text: "No end date given", soon: false };
  const ms = Date.parse(endsAt) - now;
  if (Number.isNaN(ms)) return { text: "No end date given", soon: false };
  if (ms <= 0) return { text: "Ending now", soon: true };
  const about = estimated ? "about " : "";
  const minutes = Math.round(ms / 60_000);
  if (minutes < 60) return { text: `Ends in ${about}${Math.max(1, minutes)} min`, soon: true };
  const hours = Math.round(ms / 3_600_000);
  if (hours < 48) return { text: `Ends in ${about}${hours} h`, soon: hours < 24 };
  const days = Math.round(ms / 86_400_000);
  return { text: `Ends in ${about}${days} days`, soon: false };
}

/** "just now", "4 min ago", "2 h ago". */
export function ago(at: number, now: number): string {
  const minutes = Math.round((now - at) / 60_000);
  if (minutes < 1) return "just now";
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.round(minutes / 60);
  if (hours < 48) return `${hours} h ago`;
  return `${Math.round(hours / 24)} days ago`;
}

export function compact(n: number): string {
  return new Intl.NumberFormat("en", { notation: n >= 10_000 ? "compact" : "standard", maximumFractionDigits: 1 }).format(n);
}

/** "$19.99" → 1999; null for anything that isn't a plain dollar amount. */
export function dollarsToCents(worth: string | null): number | null {
  const m = worth ? /^\$(\d{1,6})(?:\.(\d{2}))?$/.exec(worth.trim()) : null;
  return m ? Number(m[1]) * 100 + Number(m[2] ?? 0) : null;
}

export function centsToDollars(cents: number): string {
  return `$${(cents / 100).toFixed(2)}`;
}

/** Short time left for a chip on the art: "26h left", "3d left", "40m left"; null without an end date. */
export function timeLeft(endsAt: string | null, now: number): string | null {
  if (!endsAt) return null;
  const ms = Date.parse(endsAt) - now;
  if (Number.isNaN(ms)) return null;
  if (ms <= 0) return "Ending";
  const minutes = Math.round(ms / 60_000);
  if (minutes < 60) return `${Math.max(1, minutes)}m left`;
  const hours = Math.round(ms / 3_600_000);
  if (hours < 48) return `${hours}h left`;
  return `${Math.round(ms / 86_400_000)}d left`;
}
