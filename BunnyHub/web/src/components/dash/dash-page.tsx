import { cn } from "@/lib/utils";
import { Doodles } from "./doodles";

/** Every dashboard page: the drawings behind, and its name centred at the top. */
export function DashPage({ title, note, action, children }: { title?: string; note?: string; action?: React.ReactNode; children: React.ReactNode }) {
  return (
    <div className="relative isolate -mb-24 min-h-[calc(100dvh-8rem)] pb-28">
      <Doodles />
      <div className="mx-auto max-w-6xl px-4 pt-26 sm:px-6 md:pt-30">
        {title && (
          <header className="mb-10 text-center">
            <div className="flex flex-wrap items-center justify-center gap-x-4 gap-y-3">
              <h1 className="heading text-5xl sm:text-6xl">{title}</h1>
              {action}
            </div>
            {note && <p className="mt-3 text-lg text-balance text-muted-foreground">{note}</p>}
          </header>
        )}
        {children}
      </div>
    </div>
  );
}

/** A centred panel with the dashboard's lit edge. */
export function DashPanel({ className, children }: { className?: string; children: React.ReactNode }) {
  return (
    <div data-tint="" className={cn("dash-panel mx-auto w-full max-w-2xl rounded-xl border px-5 sm:px-8", className)}>
      {children}
    </div>
  );
}

/** One fact in a panel's list. */
export function Fact({ term, children }: { term: string; children: React.ReactNode }) {
  return (
    <div className="grid gap-1 border-b py-4 last:border-b-0 sm:grid-cols-[10rem_1fr]">
      <dt className="text-muted-foreground">{term}</dt>
      <dd>{children}</dd>
    </div>
  );
}
