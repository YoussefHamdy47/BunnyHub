"use client";

import { useEffect } from "react";

/**
 * Pictures on a bad connection, for the whole page: while one loads its box shimmers (globals.css .art), one that
 * fails is hidden so its box's own fallback shows, and failed ones are tried again once the browser is back online.
 */
export function Images() {
  useEffect(() => {
    const done = (img: HTMLImageElement, ok: boolean) => {
      const art = img.closest<HTMLElement>(".art");
      if (ok) delete img.dataset.failed;
      else img.dataset.failed = "";
      if (!art || img.hasAttribute("data-backdrop")) return;
      art.dataset.ready = "";
      if (ok) delete art.dataset.failed;
      else art.dataset.failed = "";
    };
    const heard = (e: Event) => {
      if (e.target instanceof HTMLImageElement) done(e.target, e.type === "load");
    };
    const retry = () => {
      for (const img of document.querySelectorAll<HTMLImageElement>("img[data-failed]")) {
        const { srcset, src } = img;
        if (srcset) img.srcset = srcset;
        img.src = src;
      }
    };
    // Neither event bubbles; pictures finished before this ran are looked at now.
    document.addEventListener("load", heard, true);
    document.addEventListener("error", heard, true);
    window.addEventListener("online", retry);
    for (const img of document.images) if (img.complete && img.currentSrc) done(img, img.naturalWidth > 0);
    return () => {
      document.removeEventListener("load", heard, true);
      document.removeEventListener("error", heard, true);
      window.removeEventListener("online", retry);
    };
  }, []);
  return null;
}
