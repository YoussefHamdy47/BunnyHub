"use client";

import { useEffect, useRef, type ReactNode } from "react";

/**
 * Fades a section in the first time it scrolls into view. Anything already on screen is left alone, and without
 * JavaScript or with reduced motion everything is simply there.
 */
export function FadeIn({ children, className }: { children: ReactNode; className?: string }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = ref.current;
    if (!el || window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    if (el.getBoundingClientRect().top < window.innerHeight * 0.9) return;
    el.classList.add("fade-wait");
    const seen = new IntersectionObserver(
      ([entry]) => {
        if (!entry?.isIntersecting) return;
        el.classList.add("fade-go");
        el.classList.remove("fade-wait");
        seen.disconnect();
      },
      { rootMargin: "0px 0px -8% 0px" },
    );
    seen.observe(el);
    return () => {
      seen.disconnect();
      el.classList.remove("fade-wait");
    };
  }, []);
  return (
    <div ref={ref} className={className}>
      {children}
    </div>
  );
}
