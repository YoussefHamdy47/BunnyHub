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
