import { TryAgain } from "@/components/ui/try-again";

/** The dashboard's banner while the bot can't answer (section 2.4). `again`: nothing is typed on this page, so it can be loaded again. */
export function Restarting({ again = false }: { again?: boolean }) {
  return (
    <div className="flex flex-wrap items-center justify-between gap-4 rounded-lg border border-border-strong bg-surface p-5">
      <p role="status">BunnyNexus is restarting, try again in a moment.</p>
      {again && <TryAgain />}
    </div>
  );
}
