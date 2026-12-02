"use client";

import { WifiOff } from "lucide-react";
import { usePathname } from "next/navigation";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { Bunny } from "@/components/ui/bunny";
import { isOffline } from "@/lib/online";
import { loadingText, skeletonFor, sameServer, type SkeletonKind } from "@/lib/skeleton";

/** Quick pages open without a flash of skeleton. */
const SHOW_MS = 180;
const BUNNY_MS = 900;
const SLOW_MS = 10_000;
const NOTE_MS = 6_000;

type Going = { url: string; kind: SkeletonKind; text: string; slot: HTMLElement | null; bunny: boolean; slow: boolean };

/**
 * What happens between a click on one of our links and the next page: a skeleton of that page, a way out when it is
 * slow, and nothing at all while offline (the page that's open stays open). Pages are whole page loads, so the
 * server's status codes, redirects and no-store stay as they are.
 */
export function PageLoading({ hosts }: { hosts: string[] }) {
  const path = usePathname();
  const [going, setGoing] = useState<Going | null>(null);
  const [offline, setOffline] = useState(false);
  const timers = useRef<ReturnType<typeof setTimeout>[]>([]);
  const hidden = useRef<HTMLElement | null>(null);
  const scroll = useRef(0);
  const from = useRef<HTMLAnchorElement | null>(null);

  useEffect(() => {
    const clear = () => {
      timers.current.forEach(clearTimeout);
      timers.current = [];
      if (hidden.current) {
        hidden.current.hidden = false;
        hidden.current = null;
        window.scrollTo(0, scroll.current);
      }
      setGoing(null);
    };
    /** The visitor stays: keyboard focus goes back to the link, or to what opened the list it was in. */
    const stay = () => {
      clear();
      const a = from.current;
      if (!a) return;
      const list = a.closest("details");
      const to = list && !list.open ? list.querySelector("summary") : a;
      if (to?.getClientRects().length) to.focus({ preventScroll: true });
    };
    const stop = (e: Event) => {
      e.preventDefault();
      e.stopPropagation();
      setOffline(true);
    };
    const click = (e: MouseEvent) => {
      if (e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
      const a = (e.target as Element | null)?.closest?.("a");
      if (!a || !a.href || a.target === "_blank" || a.hasAttribute("download")) return;
      const to = new URL(a.href, location.href);
      if (!/^https?:$/.test(to.protocol)) return;
      if (to.origin === location.origin && to.pathname === location.pathname && to.search === location.search && to.hash) return;
      // The menu and the server list would cover what happens next.
      a.closest("dialog")?.close();
      a.closest("details")?.removeAttribute("open");
      if (isOffline()) return stop(e);
      if (to.origin !== location.origin && !hosts.includes(to.origin)) return;
      const kind = skeletonFor(to.pathname);
      // With unsaved changes the browser asks first, and the answer may be to stay.
      if (!kind || document.documentElement.dataset.unsaved !== undefined) return;
      clear();
      from.current = a;
      timers.current.push(
        setTimeout(() => {
          // Something on the page took the click for itself, such as dragging the ticker.
          if (e.defaultPrevented) return clear();
          const slot = to.origin === location.origin && sameServer(location.pathname, to.pathname) ? document.getElementById("server-body") : null;
          const hide = slot ?? document.getElementById("main");
          if (!hide) return;
          scroll.current = window.scrollY;
          hide.hidden = true;
          hidden.current = hide;
          window.scrollTo(0, 0);
          setGoing({ url: to.href, kind, text: loadingText(to.pathname), slot: slot?.parentElement ?? null, bunny: false, slow: false });
        }, SHOW_MS),
        setTimeout(() => setGoing((g) => g && { ...g, bunny: true }), BUNNY_MS),
        setTimeout(() => setGoing((g) => g && { ...g, slow: true }), SLOW_MS),
      );
    };
    const submit = (e: Event) => {
      if (isOffline()) stop(e);
    };
    // Escape stops the page load in browsers, and here too.
    const key = (e: KeyboardEvent) => {
      if (e.key !== "Escape" || timers.current.length === 0) return;
      window.stop();
      window.dispatchEvent(new Event("bn:stay"));
    };
    // In the capture phase, so an offline click doesn't start a button's spinner first.
    window.addEventListener("click", click, true);
    window.addEventListener("submit", submit, true);
    window.addEventListener("keydown", key);
    window.addEventListener("pageshow", clear);
    window.addEventListener("bn:stay", stay);
    return () => {
      window.removeEventListener("click", click, true);
      window.removeEventListener("submit", submit, true);
      window.removeEventListener("keydown", key);
      window.removeEventListener("pageshow", clear);
      window.removeEventListener("bn:stay", stay);
      clear();
    };
  }, [hosts, path]);

  useEffect(() => {
    if (!offline) return;
    const t = setTimeout(() => setOffline(false), NOTE_MS);
    return () => clearTimeout(t);
  }, [offline]);

  const body = going && (
    <div className={going.slot ? "min-w-0" : "flex-1"}>
      <p role="status" className="sr-only">
        {going.text}
      </p>
      {going.bunny && (
        <div className="pop-in fixed inset-x-4 top-1/2 z-30 mx-auto flex w-fit max-w-full -translate-y-1/2 flex-col items-center gap-5 rounded-2xl border border-border-strong bg-surface p-7 text-center shadow-2xl">
          <Bunny className="w-40" />
          <p className="heading text-2xl" aria-hidden>
            {going.text}
          </p>
          {going.slow && (
            <div role="alert">
              <p className="mb-4">This is taking longer than usual.</p>
              <div className="flex flex-wrap justify-center gap-3">
                <Button size="sm" onClick={() => window.location.assign(going.url)}>
                  Try again
                </Button>
                <Button
                  size="sm"
                  variant="secondary"
                  onClick={() => {
                    window.stop();
                    window.dispatchEvent(new Event("bn:stay"));
                  }}
                >
                  Stay here
                </Button>
              </div>
            </div>
          )}
        </div>
      )}
      <div aria-hidden>{going.slot ? <Cards /> : <Skeleton kind={going.kind} />}</div>
    </div>
  );
  return (
    <>
      {body && (going.slot ? createPortal(body, going.slot) : body)}
      <div role="alert" className="pointer-events-none fixed inset-x-4 bottom-20 z-50 flex justify-center">
        {offline && (
          <p className="flex items-center gap-2.5 rounded-lg border border-border-strong bg-surface px-4 py-3 font-semibold shadow-xl">
            <WifiOff className="size-5 shrink-0" aria-hidden /> You’re offline, so that can’t open. This page stays as it is.
          </p>
        )}
      </div>
    </>
  );
}

const times = (n: number, draw: (i: number) => ReactNode) => Array.from({ length: n }, (_, i) => draw(i));

function Bone({ className }: { className?: string }) {
  return <div className={cn("skeleton rounded-md", className)} />;
}

function Skeleton({ kind }: { kind: SkeletonKind }) {
  if (kind === "server")
    return (
      <div className="mx-auto max-w-6xl px-4 pt-26 sm:px-6 md:pt-30">
        <div className="mx-auto max-w-5xl">
          <Bone className="h-32 rounded-2xl" />
          <div className="mt-4 mb-8 grid grid-cols-4 gap-2 sm:flex">
            {times(4, (i) => (
              <Bone key={i} className="h-11 sm:w-32" />
            ))}
          </div>
          <Cards />
        </div>
      </div>
    );
  if (kind === "servers")
    return (
      <div className="mx-auto flex max-w-6xl flex-col items-center px-4 pt-26 sm:px-6 md:pt-30">
        <Bone className="mb-12 h-14 w-64" />
        <div className="flex w-full flex-wrap justify-center gap-3 sm:gap-5">
          {times(4, (i) => (
            <Bone key={i} className="h-72 w-[calc(50%-0.375rem)] rounded-xl sm:w-60" />
          ))}
        </div>
      </div>
    );
  if (kind === "panel")
    return (
      <div className="mx-auto flex max-w-2xl flex-col items-center px-4 pt-26 sm:px-6 md:pt-30">
        <Bone className="mb-10 h-14 w-56" />
        <Bone className="h-96 w-full rounded-xl" />
      </div>
    );
  return (
    <div className="mx-auto max-w-7xl px-4 pt-26 sm:px-6 md:pt-30">
      {kind === "home" ? <Bone className="mb-10 aspect-[16/10] w-full rounded-xl sm:aspect-[21/8]" /> : <Bone className="mb-4 h-14 w-72 max-w-full" />}
      {kind !== "home" && <Bone className="mb-10 h-5 w-96 max-w-full" />}
      {kind === "text" ? (
        <div className="max-w-3xl space-y-4">
          {times(7, (i) => (
            <Bone key={i} className={cn("h-5", i % 3 === 2 ? "w-2/3" : "w-full")} />
          ))}
        </div>
      ) : (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
          {times(8, (i) => (
            <div key={i} className="overflow-hidden rounded-lg border bg-surface">
              <div className="skeleton aspect-[16/9]" />
              <div className="p-4">
                <Bone className="h-6 w-3/4" />
                <Bone className="mt-2.5 h-4 w-1/2" />
                <div className="mt-6 flex justify-between">
                  <Bone className="h-8 w-20" />
                  <Bone className="h-10 w-24" />
                </div>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

function Cards() {
  return (
    <div className="min-w-0">
      <div className="divide-y overflow-hidden rounded-xl border bg-surface">
        {times(6, (i) => (
          <div key={i} className="flex items-center gap-4 p-5">
            <Bone className="size-13 shrink-0 rounded-xl" />
            <div className="min-w-0 flex-1">
              <Bone className="h-6 w-40 max-w-full" />
              <Bone className="mt-2 h-4 w-72 max-w-full" />
            </div>
            <Bone className="h-8 w-14 shrink-0 rounded-full" />
          </div>
        ))}
      </div>
    </div>
  );
}
