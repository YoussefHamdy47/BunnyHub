"use client";

import { useEffect, useState } from "react";
import { isOffline } from "@/lib/online";
import { Button, Spinner } from "./button";

/** Loads the page again. */
export function TryAgain() {
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    // Kept by the browser's Back button, or stopped: let the key up again.
    if (!busy) return;
    const up = () => setBusy(false);
    const t = setTimeout(up, 8_000);
    window.addEventListener("pageshow", up);
    return () => {
      clearTimeout(t);
      window.removeEventListener("pageshow", up);
    };
  }, [busy]);
  return (
    <Button
      size="sm"
      variant="secondary"
      aria-busy={busy}
      onClick={() => {
        if (isOffline()) return;
        setBusy(true);
        window.location.reload();
      }}
    >
      {busy && <Spinner />} Try again
    </Button>
  );
}
