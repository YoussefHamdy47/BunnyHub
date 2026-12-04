"use client";

import { Check, Link2 } from "lucide-react";
import { useEffect, useState } from "react";
import { Button } from "@/components/ui/button";

/** Copies the page's own address (its canonical one). Says so for a moment, out loud for screen readers too. */
export function CopyLink({ url, size }: { url: string; size?: "lg" }) {
  const [state, setState] = useState<"idle" | "copied" | "failed">("idle");
  useEffect(() => {
    if (state === "idle") return;
    const t = setTimeout(() => setState("idle"), 2_500);
    return () => clearTimeout(t);
  }, [state]);
  async function copy() {
    try {
      await navigator.clipboard.writeText(url);
      setState("copied");
    } catch {
      setState("failed");
    }
  }
  return (
    <>
      <Button variant="secondary" size={size} onClick={copy}>
        {state === "copied" ? <Check className="size-4" aria-hidden /> : <Link2 className="size-4" aria-hidden />}
        {state === "copied" ? "Copied" : state === "failed" ? "Couldn't copy" : "Copy Link"}
      </Button>
      <span className="sr-only" role="status">
        {state === "copied" ? "Link copied" : state === "failed" ? "The link could not be copied" : ""}
      </span>
    </>
  );
}
