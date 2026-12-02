"use client";

import { Check, ChevronDown, Search } from "lucide-react";
import { useEffect, useId, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import { cn } from "@/lib/utils";
import { RoleName } from "./role-name";

export type PickerOption = { value: string; label: string; color?: number; note?: string; disabled?: boolean; group: string };

type Props = {
  label: string;
  value: string;
  onChange: (v: string) => void;
  options: PickerOption[];
  placeholder: string;
  /** Shown when there is nothing to choose from. */
  none: string;
  startOpen?: boolean;
  disabled?: boolean;
};

/**
 * A searchable list that opens in place, under its button: an ARIA combobox with a listbox. What can't be chosen is
 * at the end, with the reason.
 */
export function Picker({ label, value, onChange, options, placeholder, none, startOpen = false, disabled }: Props) {
  const id = useId();
  const [open, setOpen] = useState(startOpen);
  const [query, setQuery] = useState("");
  const [active, setActive] = useState(-1);
  const button = useRef<HTMLButtonElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const list = useRef<HTMLUListElement>(null);
  const box = useRef<HTMLDivElement>(null);
  const chosen = options.find((o) => o.value === value);
  const q = query.trim().replace(/^[#@]/, "").toLowerCase();
  const shown = q ? options.filter((o) => o.label.toLowerCase().includes(q)) : options;

  useEffect(() => {
    if (!open) return;
    input.current?.focus({ preventScroll: true });
    // All of it in view, whatever is left of the panel: at 200% zoom and over a phone's keyboard too.
    const area = box.current?.closest<HTMLElement>("[data-scroll]");
    if (!area) return;
    const fit = () => {
      const head = button.current!.offsetHeight + input.current!.offsetHeight;
      const room = area.clientHeight - head - 20;
      if (list.current) list.current.style.maxHeight = `${Math.max(72, Math.min(240, room))}px`;
      box.current?.scrollIntoView({ block: "nearest" });
    };
    fit();
    const watch = new ResizeObserver(fit);
    watch.observe(area);
    return () => watch.disconnect();
  }, [open]);

  useEffect(() => {
    const ul = list.current;
    const li = ul?.querySelector<HTMLElement>("[data-active]");
    if (!ul || !li) return;
    // Only the list scrolls, never the page.
    if (li.offsetTop < ul.scrollTop + 6) ul.scrollTop = li.offsetTop - 40;
    else if (li.offsetTop + li.offsetHeight > ul.scrollTop + ul.clientHeight) ul.scrollTop = li.offsetTop + li.offsetHeight - ul.clientHeight + 6;
  }, [active, open]);

  function show() {
    setQuery("");
    setActive(options.findIndex((o) => o.value === value));
    setOpen(true);
  }
  function hide() {
    setOpen(false);
    setTimeout(() => button.current?.focus(), 0);
  }
  function choose(o: PickerOption | undefined) {
    if (!o || o.disabled) return;
    hide();
    if (o.value !== value) onChange(o.value);
  }
  function onKey(e: KeyboardEvent) {
    const to = (i: number) => setActive(Math.max(0, Math.min(shown.length - 1, i)));
    if (e.key === "ArrowDown") to(active + 1);
    else if (e.key === "ArrowUp") to(active - 1);
    else if (e.key === "PageDown") to(active + 6);
    else if (e.key === "PageUp") to(active - 6);
    else if (e.key === "Enter") choose(shown[active]);
    // Only the list closes, not the panel it is in.
    else if (e.key === "Escape") hide();
    else return;
    e.preventDefault();
    e.stopPropagation();
  }

  return (
    <div ref={box} className="min-w-0 scroll-my-2">
      <button
        ref={button}
        type="button"
        disabled={disabled}
        aria-label={`${label}: ${chosen?.label ?? placeholder}`}
        aria-expanded={open}
        aria-controls={open ? `${id}-list` : undefined}
        onClick={() => (open ? hide() : show())}
        className={cn("flex h-12 w-full min-w-0 items-center gap-2 rounded-lg border border-border-strong bg-surface px-3.5 text-left font-medium transition-colors hover:bg-surface-2 disabled:opacity-60", open && "rounded-b-none border-ring")}
      >
        <span className="min-w-0 flex-1 truncate">{chosen ? <Name option={chosen} /> : <span className="text-muted-foreground">{placeholder}</span>}</span>
        <ChevronDown className={cn("size-4 shrink-0 text-muted-foreground transition-transform", open && "rotate-180")} aria-hidden />
      </button>
      {open && !disabled && (
        <div className="pop-in overflow-hidden rounded-b-lg border border-t-0 border-ring bg-surface">
          <div className="flex items-center gap-2.5 border-b px-3.5">
            <Search className="size-4 shrink-0 text-muted-foreground" aria-hidden />
            <input
              ref={input}
              type="text"
              role="combobox"
              aria-label={`Search: ${label}`}
              aria-expanded
              aria-controls={`${id}-list`}
              aria-autocomplete="list"
              aria-activedescendant={shown[active] ? `${id}-${active}` : undefined}
              autoComplete="off"
              spellCheck={false}
              placeholder="Search"
              value={query}
              onChange={(e) => {
                setQuery(e.target.value);
                setActive(0);
              }}
              onKeyDown={onKey}
              className="h-11 min-w-0 flex-1 bg-transparent outline-none placeholder:text-muted-foreground"
            />
          </div>
          <ul ref={list} id={`${id}-list`} role="listbox" aria-label={label} onMouseDown={(e) => e.preventDefault()} className="relative max-h-60 overflow-y-auto overscroll-contain p-1.5 empty:hidden">
            {shown.map((o, i) => (
              <Row key={o.value} head={o.group !== shown[i - 1]?.group ? o.group : undefined}>
                <li
                  id={`${id}-${i}`}
                  role="option"
                  aria-selected={o.value === value}
                  aria-disabled={o.disabled || undefined}
                  data-active={i === active ? "" : undefined}
                  data-value={o.value}
                  onClick={() => choose(o)}
                  onPointerMove={() => i !== active && setActive(i)}
                  className={cn("flex min-h-10 items-center gap-3 rounded-md px-2.5 py-1.5", o.disabled ? "cursor-not-allowed" : "cursor-pointer", i === active && "bg-foreground/10")}
                >
                  <span className={cn("min-w-0 flex-1 wrap-anywhere", o.disabled && "text-muted-foreground")}>
                    <Name option={o} />
                    {o.note && <span className="block text-sm text-muted-foreground">{o.note}</span>}
                  </span>
                  <Check className={cn("size-4 shrink-0 text-primary-text", o.value !== value && "invisible")} aria-hidden />
                </li>
              </Row>
            ))}
          </ul>
          <p role="status" className="px-4 py-3 text-muted-foreground empty:hidden">
            {shown.length > 0 ? null : options.length === 0 ? none : "Nothing matches."}
          </p>
        </div>
      )}
    </div>
  );
}

function Row({ head, children }: { head?: string; children: ReactNode }) {
  return (
    <>
      {head && (
        <li role="presentation" className="px-2.5 pt-2.5 pb-1 text-sm font-semibold text-muted-foreground">
          {head}
        </li>
      )}
      {children}
    </>
  );
}

function Name({ option: o }: { option: PickerOption }) {
  if (o.color !== undefined && !o.disabled) return <RoleName name={o.label} color={o.color} />;
  return <bdi>{o.label}</bdi>;
}
