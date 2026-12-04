"use client";

import { useSyncExternalStore } from "react";
import { utcDate, utcDay } from "@/lib/free-game";

const noop = () => () => {};

/**
 * An exact date in the visitor's own time zone. The server doesn't know that zone, so it renders the UTC date,
 * labelled UTC; the browser then shows its own.
 */
export function LocalTime({ iso, day = false }: { iso: string; day?: boolean }) {
  const local = useSyncExternalStore(
    noop,
    () => format(iso, day),
    () => null,
  );
  return (
    <time dateTime={iso} suppressHydrationWarning>
      {local ?? (day ? utcDay(iso) : utcDate(iso))}
    </time>
  );
}

function format(iso: string, day: boolean): string {
  const d = new Date(iso);
  if (day) return new Intl.DateTimeFormat(undefined, { day: "numeric", month: "long", year: "numeric" }).format(d);
  const date = new Intl.DateTimeFormat(undefined, { weekday: "long", day: "numeric", month: "long", year: "numeric" }).format(d);
  const time = new Intl.DateTimeFormat(undefined, { hour: "numeric", minute: "2-digit", timeZoneName: "short" }).format(d);
  return `${date}, ${time}`;
}
