"use client";

import { useEffect } from "react";

const RETRY_MS = 3_000;

/**
 * Pictures on a bad connection, for the whole page: while one loads its box shimmers (globals.css .art), one that
 * fails is hidden so its box's own fallback shows. A failed one is tried again once by itself, and once the browser is
 * back online.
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
    const tried = new WeakSet<HTMLImageElement>();
    const load = (img: HTMLImageElement) => {
      const { srcset, src } = img;
      if (srcset) img.srcset = srcset;
      img.src = src;
    };
    const heard = (e: Event) => {
      const img = e.target;
      if (!(img instanceof HTMLImageElement)) return;
      done(img, e.type === "load");
      if (e.type === "load" || tried.has(img)) return;
      tried.add(img);
      setTimeout(() => img.isConnected && img.dataset.failed !== undefined && load(img), RETRY_MS);
    };
    const retry = () => {
      for (const img of document.querySelectorAll<HTMLImageElement>("img[data-failed]")) load(img);
    };
    // Neither event bubbles; pictures finished before this ran are looked at now.
    document.addEventListener("load", heard, true);
    document.addEventListener("error", heard, true);
    window.addEventListener("online", retry);
    for (const img of document.images) {
      if (!img.complete || !img.currentSrc) continue;
      done(img, img.naturalWidth > 0);
      if (img.naturalWidth === 0 && !tried.has(img)) {
        tried.add(img);
        setTimeout(() => img.isConnected && img.dataset.failed !== undefined && load(img), RETRY_MS);
      }
    }
    return () => {
      document.removeEventListener("load", heard, true);
      document.removeEventListener("error", heard, true);
      window.removeEventListener("online", retry);
    };
  }, []);
  return null;
}
