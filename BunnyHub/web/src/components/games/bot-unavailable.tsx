import { RefreshCw } from "lucide-react";

/** Shown when the bot has never answered since this server started (otherwise the last good data is shown). */
export function BotUnavailable({ what }: { what: string }) {
  return (
    <div className="rounded-lg border border-dashed p-10 text-center">
      <RefreshCw className="mx-auto mb-3 size-6 text-muted-foreground" aria-hidden />
      <p className="font-semibold">BunnyNexus is restarting.</p>
      <p className="mt-1 text-sm text-muted-foreground">{what} will be back in a moment. Try reloading the page.</p>
    </div>
  );
}
