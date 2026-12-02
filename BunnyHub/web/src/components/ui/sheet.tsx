"use client";

import { X } from "lucide-react";
import { useId, useLayoutEffect, useRef, type ReactNode } from "react";
import { cn } from "@/lib/utils";

/**
 * A panel on the right on a desktop, the whole page on a phone. A modal dialog: the page behind can't be reached, and
 * focus goes back where it was. `onAsk` is every way of leaving it (Escape, the cross, a click beside it).
 */
export function Sheet({ title, icon, hue, wide, footer, onAsk, children }: { title: string; icon?: ReactNode; hue?: string; wide?: boolean; footer: ReactNode; onAsk: () => void; children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const id = useId();
  useLayoutEffect(() => {
    const d = dialog.current!;
    // The page behind can't scroll; it keeps its place when its scrollbar goes.
    document.body.style.paddingRight = `${window.innerWidth - document.documentElement.clientWidth}px`;
    d.showModal();
    // A phone's keyboard covers the page without changing its size: the panel keeps to the part that's left.
    const view = window.visualViewport;
    const fit = () => {
      const keys = !!view && view.scale < 1.02 && window.innerHeight - view.height > 120;
      d.toggleAttribute("data-keys", keys);
      d.style.height = keys ? `${view.height}px` : "";
      d.style.top = keys ? `${view.offsetTop}px` : "";
    };
    view?.addEventListener("resize", fit);
    view?.addEventListener("scroll", fit);
    return () => {
      view?.removeEventListener("resize", fit);
      view?.removeEventListener("scroll", fit);
      // Before it leaves the page, so the browser puts focus back.
      d.close();
      document.body.style.paddingRight = "";
    };
  }, []);
  return (
    <dialog
      ref={dialog}
      aria-labelledby={id}
      data-hue={hue}
      onCancel={(e) => {
        e.preventDefault();
        onAsk();
      }}
      onClose={(e) => {
        // The browser may close it on a second Escape without asking.
        if (!e.currentTarget.isConnected || e.target !== e.currentTarget) return;
        e.currentTarget.showModal();
        onAsk();
      }}
      onMouseDown={(e) => e.target === e.currentTarget && onAsk()}
      className={cn("sheet flex-col bg-background text-foreground open:flex", wide ? "sheet-wide" : "sheet-narrow")}
    >
      <header className="sheet-head flex shrink-0 items-center gap-3 border-b px-4 py-3.5 sm:px-6">
        {icon}
        <h2 id={id} className="heading min-w-0 flex-1 text-3xl wrap-anywhere">
          {title}
        </h2>
        <button type="button" onClick={onAsk} aria-label="Close" className="grid size-11 shrink-0 place-items-center rounded-md transition-colors hover:bg-foreground/10">
          <X className="size-5" aria-hidden />
        </button>
      </header>
      <div data-scroll="" className="min-h-0 flex-1 overflow-y-auto overscroll-contain px-4 py-6 sm:px-6">{children}</div>
      <footer className="max-h-[55%] shrink-0 overflow-y-auto border-t bg-surface px-4 pt-3.5 pb-4 sm:px-6">{footer}</footer>
    </dialog>
  );
}
