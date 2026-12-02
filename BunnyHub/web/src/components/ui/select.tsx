"use client";

import { Check, ChevronDown } from "lucide-react";
import { useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import { cn } from "@/lib/utils";
import { RoleName } from "./role-name";

export type Option = {
  value: string;
  label: string;
  /** A Discord role's colour: the name is shown in it. 0 is Discord's "no colour". */
  color?: number;
  /** Names written by people keep their own direction. */
  person?: boolean;
  /** Shown but can't be chosen, with why. */
  disabled?: boolean;
  note?: string;
};

/**
 * The site's select: a listbox opened by a button (the ARIA select-only combobox). Arrows, Home, End, Page Up and
 * Down, typing a name, Enter, Space, Tab and Escape work as in the browser's own.
 */
export function Select({
  id,
  label,
  describedBy,
  value,
  onChange,
  options,
  placeholder = "",
  size = "md",
  align = "start",
  className,
}: {
  id?: string;
  label?: string;
  describedBy?: string;
  value: string;
  onChange: (value: string) => void;
  options: Option[];
  placeholder?: string;
  size?: "sm" | "md";
  align?: "start" | "end";
  className?: string;
}) {
  const own = useId();
  const base = id ?? own;
  const [open, setOpen] = useState(false);
  const [up, setUp] = useState(false);
  const [room, setRoom] = useState(288);
  const [active, setActive] = useState(-1);
  const root = useRef<HTMLDivElement>(null);
  const list = useRef<HTMLUListElement>(null);
  const typed = useRef({ text: "", at: 0 });
  const chosen = options.find((o) => o.value === value);

  useEffect(() => {
    if (!open) return;
    const outside = (e: PointerEvent) => {
      if (!root.current?.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener("pointerdown", outside);
    return () => document.removeEventListener("pointerdown", outside);
  }, [open]);

  useEffect(() => {
    const ul = list.current;
    if (!open || !ul) return;
    ul.style.maxHeight = `${room}px`;
    if (ul.closest("[data-scroll]")) ul.scrollIntoView({ block: "nearest" });
  }, [open, room]);

  useEffect(() => {
    const ul = list.current;
    const li = open ? (ul?.children[active] as HTMLElement | undefined) : undefined;
    if (!ul || !li) return;
    // Only the list scrolls, never the page.
    if (li.offsetTop < ul.scrollTop) ul.scrollTop = li.offsetTop - 6;
    else if (li.offsetTop + li.offsetHeight > ul.scrollTop + ul.clientHeight) ul.scrollTop = li.offsetTop + li.offsetHeight - ul.clientHeight + 6;
  }, [open, active]);

  function show() {
    const box = root.current?.getBoundingClientRect();
    if (box) {
      // Inside a panel, the panel's own edges count.
      const area = root.current?.closest("[data-scroll]")?.getBoundingClientRect();
      const below = (area?.bottom ?? window.innerHeight) - box.bottom;
      const above = box.top - (area?.top ?? 0);
      setUp(below < Math.min(300, options.length * 44 + 20) && above > below);
      setRoom(Math.max(120, Math.min(288, Math.max(below, above) - 14)));
    }
    setActive(Math.max(0, options.findIndex((o) => o.value === value)));
    setOpen(true);
  }

  function choose(i: number) {
    const o = options[i];
    if (!o || o.disabled) return;
    setOpen(false);
    if (o.value !== value) onChange(o.value);
  }

  function find(char: string): number {
    const now = Date.now();
    typed.current = { text: now - typed.current.at > 700 ? char : typed.current.text + char, at: now };
    const t = typed.current.text.toLowerCase();
    const repeat = new Set(t).size === 1;
    const from = repeat ? active + 1 : Math.max(0, active);
    const want = repeat ? t[0]! : t;
    for (let n = 0; n < options.length; n++) {
      const i = (from + n) % options.length;
      if (options[i]!.label.replace(/^[#@]/, "").toLowerCase().startsWith(want)) return i;
    }
    return active;
  }

  function onKey(e: KeyboardEvent) {
    if (e.ctrlKey || e.metaKey) return;
    const last = options.length - 1;
    if (!open) {
      if (["ArrowDown", "ArrowUp", "Enter", " "].includes(e.key)) {
        e.preventDefault();
        show();
      }
      return;
    }
    const to = (i: number) => setActive(Math.max(0, Math.min(last, i)));
    switch (e.key) {
      case "ArrowDown":
        to(active + 1);
        break;
      case "ArrowUp":
        if (e.altKey) choose(active);
        else to(active - 1);
        break;
      case "PageDown":
        to(active + 8);
        break;
      case "PageUp":
        to(active - 8);
        break;
      case "Home":
        to(0);
        break;
      case "End":
        to(last);
        break;
      case "Enter":
        choose(active);
        break;
      case " ":
        if (Date.now() - typed.current.at < 700) to(find(" "));
        else choose(active);
        break;
      case "Escape":
        setOpen(false);
        break;
      case "Tab":
        choose(active);
        setOpen(false);
        return;
      default:
        if (e.key.length !== 1) return;
        to(find(e.key));
    }
    e.preventDefault();
    e.stopPropagation();
  }

  return (
    <div ref={root} className={cn("relative min-w-0", className)}>
      <button
        type="button"
        id={base}
        role="combobox"
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={`${base}-list`}
        aria-activedescendant={open && active >= 0 ? `${base}-o${active}` : undefined}
        aria-label={label}
        aria-describedby={describedBy}
        onClick={() => (open ? setOpen(false) : show())}
        onKeyDown={onKey}
        onBlur={(e) => {
          if (!root.current?.contains(e.relatedTarget)) setOpen(false);
        }}
        className={cn(
          "flex w-full min-w-0 items-center gap-2 rounded-md border border-border-strong bg-surface px-3 text-left font-medium text-foreground transition-colors hover:bg-surface-2 disabled:pointer-events-none disabled:opacity-60 aria-expanded:border-ring",
          size === "sm" ? "h-9" : "h-11",
        )}
      >
        <span className="min-w-0 flex-1 truncate">{chosen ? <Text option={chosen} /> : <span className="text-muted-foreground">{placeholder}</span>}</span>
        <ChevronDown className={cn("size-4 shrink-0 text-muted-foreground transition-transform", open && "rotate-180")} aria-hidden />
      </button>
      <ul
        ref={list}
        id={`${base}-list`}
        role="listbox"
        aria-label={label}
        aria-labelledby={label ? undefined : base}
        hidden={!open}
        // Keeps focus on the button, so a press inside the list doesn't close it first.
        onPointerDown={(e) => e.preventDefault()}
        onMouseDown={(e) => e.preventDefault()}
        className={cn(
          "absolute z-40 max-h-72 w-max max-w-[min(24rem,calc(100vw-3rem))] min-w-full overflow-x-hidden overflow-y-auto overscroll-contain rounded-lg border border-border-strong bg-surface p-1.5 shadow-xl",
          up ? "bottom-full mb-1.5" : "top-full mt-1.5",
          align === "end" ? "right-0" : "left-0",
        )}
      >
        {options.map((o, i) => (
          <li
            key={o.value}
            data-value={o.value}
            id={`${base}-o${i}`}
            role="option"
            aria-selected={o.value === value}
            aria-disabled={o.disabled || undefined}
            onClick={() => choose(i)}
            onPointerMove={() => i !== active && setActive(i)}
            className={cn("flex items-center gap-3 rounded-md px-2.5 py-2", o.disabled ? "cursor-not-allowed" : "cursor-pointer", i === active && "bg-foreground/10")}
          >
            <span className={cn("min-w-0 flex-1 wrap-anywhere", o.disabled && "text-muted-foreground")}>
              <Text option={o} />
              {o.note && <span className="block text-sm text-muted-foreground">{o.note}</span>}
            </span>
            <Check className={cn("size-4 shrink-0 text-primary-text", o.value !== value && "invisible")} aria-hidden />
          </li>
        ))}
      </ul>
    </div>
  );
}

function Text({ option: o }: { option: Option }) {
  if (o.color !== undefined && !o.disabled) return <RoleName name={o.label} color={o.color} />;
  return o.person ? <bdi>{o.label}</bdi> : o.label;
}
