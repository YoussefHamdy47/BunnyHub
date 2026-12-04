"use client";

import { useRouter } from "next/navigation";
import { useEffect, useRef } from "react";

const EVERY_MS = 3_000;

/**
 * Reads a server-rendered page again when its tab is looked at again, so a change made elsewhere (Subscribe or
 * Unsubscribe in a Discord DM, another tab) shows. Only for pages with nothing typed on them: a refresh keeps client
 * state, but the server's answer replaces what is shown.
 */
export function ReadAgainOnFocus() {
  const router = useRouter();
  const at = useRef(0);
  useEffect(() => {
    at.current = Date.now();
    const look = () => {
      if (document.visibilityState !== "visible" || Date.now() - at.current < EVERY_MS) return;
      at.current = Date.now();
      router.refresh();
    };
    window.addEventListener("focus", look);
    document.addEventListener("visibilitychange", look);
    return () => {
      window.removeEventListener("focus", look);
      document.removeEventListener("visibilitychange", look);
    };
  }, [router]);
  return null;
}
