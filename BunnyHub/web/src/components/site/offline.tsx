"use client";

import { WifiOff } from "lucide-react";
import { useEffect, useSyncExternalStore } from "react";
import { isOffline, watchOnline } from "@/lib/online";

/** Says when the browser has no connection; the page stays as it is. Also installs the page shown instead of one that can't be reached (public/sw.js). */
export function Offline() {
  const offline = useSyncExternalStore(watchOnline, isOffline, () => false);
  useEffect(() => {
    // Not on a local http address: other projects use the same one.
    if (window.location.protocol === "https:" && "serviceWorker" in navigator) navigator.serviceWorker.register("/sw.js").catch(() => {});
  }, []);
  return (
    <div role="status" className="pointer-events-none fixed inset-x-4 bottom-4 z-50 flex justify-center">
      {offline && (
        <p className="flex items-center gap-2.5 rounded-lg border border-border-strong bg-surface px-4 py-3 font-semibold shadow-xl">
          <WifiOff className="size-5 shrink-0" aria-hidden /> You’re offline. This page may be out of date.
        </p>
      )}
    </div>
  );
}
