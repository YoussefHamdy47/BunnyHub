"use client";

import { Pause, Play } from "lucide-react";
import { useEffect, useRef, useState, useSyncExternalStore, type PointerEvent } from "react";
import { Img } from "@/components/ui/img";
import { cn } from "@/lib/utils";

export type Tick = { id: string; title: string; art: string; was: string; price: string; off: number; url: string; store: string };

/** Pixels a second: slow enough to read. */
const SPEED = 28;
const QUERY = "(prefers-reduced-motion: reduce)";
function subscribe(onChange: () => void) {
  const q = window.matchMedia(QUERY);
  q.addEventListener("change", onChange);
  return () => q.removeEventListener("change", onChange);
}

/**
 * Deals running past like a stock ticker, best first. It pauses while hovered, focused, touched or dragged and has a
 * pause button; it is a real scroll row, so it can be swiped, dragged with the mouse and reached with the keyboard.
 * With reduced motion (or without JavaScript) it is just that row: nothing moves and nothing is repeated.
 */
export function Ticker({ items }: { items: Tick[] }) {
  const row = useRef<HTMLDivElement>(null);
  const set = useRef<HTMLUListElement>(null);
  const reduced = useSyncExternalStore(subscribe, () => window.matchMedia(QUERY).matches, () => true);
  const [stopped, setStopped] = useState(false);
  const held = useRef({ hover: false, focus: false, touch: false, drag: false });
  const drag = useRef({ x: 0, from: 0, moved: false });
  const [dragging, setDragging] = useState(false);

  useEffect(() => {
    const el = row.current;
    const first = set.current;
    if (!el || !first || reduced || stopped) return;
    let frame = 0;
    let last = performance.now();
    // The browser rounds scrollLeft, so the exact position is kept here and re-read whenever someone else moved it.
    let at = el.scrollLeft;
    const step = (now: number) => {
      const dt = Math.min(64, now - last) / 1000;
      last = now;
      if (Math.abs(el.scrollLeft - at) > 2) at = el.scrollLeft;
      const h = held.current;
      if (!h.hover && !h.focus && !h.touch && !h.drag) {
        at += SPEED * dt;
        const width = first.offsetWidth;
        if (width > 0 && at >= width) at -= width;
        el.scrollLeft = at;
      }
      frame = requestAnimationFrame(step);
    };
    frame = requestAnimationFrame(step);
    return () => cancelAnimationFrame(frame);
  }, [reduced, stopped]);

  function down(e: PointerEvent) {
    if (e.pointerType !== "mouse" || e.button !== 0 || !row.current) return;
    drag.current = { x: e.clientX, from: row.current.scrollLeft, moved: false };
    held.current.drag = true;
  }
  function move(e: PointerEvent) {
    const el = row.current;
    if (!held.current.drag || !el) return;
    const dx = e.clientX - drag.current.x;
    if (!drag.current.moved && Math.abs(dx) < 5) return;
    if (!drag.current.moved) {
      drag.current.moved = true;
      setDragging(true);
      el.setPointerCapture(e.pointerId);
    }
    let to = drag.current.from - dx;
    const width = reduced ? 0 : (set.current?.offsetWidth ?? 0);
    // Dragging past either end carries on around the loop.
    if (width > 0) to = ((to % width) + width) % width;
    el.scrollLeft = to;
  }
  function up() {
    held.current.drag = false;
    setDragging(false);
  }

  return (
    <section className="relative border-y bg-surface/60" aria-label="Deals">
      <div className="mx-auto flex max-w-[100rem] items-stretch">
        {!reduced && (
          <button
            type="button"
            onClick={() => setStopped((s) => !s)}
            aria-pressed={stopped}
            aria-label={stopped ? "Play the deals ticker" : "Pause the deals ticker"}
            className="grid w-12 shrink-0 place-items-center border-r text-muted-foreground transition-colors hover:bg-foreground/5 hover:text-foreground"
          >
            {stopped ? <Play className="size-4" aria-hidden /> : <Pause className="size-4" aria-hidden />}
          </button>
        )}
        <div
          ref={row}
          data-ticker
          className={cn("scroll-row ticker-fade flex min-w-0 flex-1 overflow-x-auto", dragging ? "cursor-grabbing select-none" : "cursor-grab")}
          onPointerEnter={(e) => (held.current.hover = e.pointerType === "mouse")}
          onPointerLeave={() => (held.current.hover = false)}
          onFocus={(e) => (held.current.focus = e.target.matches(":focus-visible"))}
          onBlur={() => (held.current.focus = false)}
          onTouchStart={() => (held.current.touch = true)}
          onTouchEnd={() => (held.current.touch = false)}
          onTouchCancel={() => (held.current.touch = false)}
          onPointerDown={down}
          onPointerMove={move}
          onPointerUp={up}
          onPointerCancel={up}
          onClickCapture={(e) => {
            // The click that ends a drag must not open a deal.
            if (drag.current.moved) e.preventDefault();
            drag.current.moved = false;
          }}
          onDragStart={(e) => e.preventDefault()}
        >
          <Row items={items} ref={set} />
          {!reduced && <Row items={items} copy />}
        </div>
      </div>
    </section>
  );
}

function Row({ items, copy = false, ref }: { items: Tick[]; copy?: boolean; ref?: React.Ref<HTMLUListElement> }) {
  return (
    <ul ref={ref} className="flex shrink-0" aria-hidden={copy || undefined} inert={copy}>
      {items.map((d) => (
        <li key={d.id} className="shrink-0">
          <a href={d.url} target="_blank" rel="noopener noreferrer nofollow" draggable={false} className="relative flex h-17 items-center gap-3 border-r px-4 transition-colors hover:bg-foreground/5 focus-visible:-outline-offset-3">
            <span className="relative block h-11 w-[4.9rem] shrink-0 overflow-hidden rounded-sm bg-surface-2">
              <Img src={d.art} alt="" fill sizes="80px" draggable={false} className="absolute inset-0 h-full w-full object-cover" />
            </span>
            <span className="min-w-0">
              <span className="block max-w-52 truncate leading-tight font-medium">{d.title}</span>
              <span className="mt-0.5 flex items-baseline gap-2 text-sm">
                <s className="text-muted-foreground">{d.was}</s>
                <span className="font-cond text-lg leading-none font-bold">{d.price}</span>
                <span className="font-cond font-bold text-primary-text">−{d.off}%</span>
                <span className="sr-only">on {d.store}</span>
              </span>
            </span>
          </a>
        </li>
      ))}
    </ul>
  );
}
