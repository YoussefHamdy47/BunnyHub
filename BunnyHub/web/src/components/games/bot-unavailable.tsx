import { Rabbit } from "@/components/dash/doodles";
import { TryAgain } from "@/components/ui/try-again";

/** Shown when the bot has never answered since this server started (otherwise the last good data is shown). */
export function BotUnavailable({ what }: { what: string }) {
  return (
    <div className="flex flex-col items-center px-4 py-12 text-center">
      <Rabbit className="mb-3 size-20 text-muted-foreground/60" />
      <p className="text-lg font-semibold">BunnyNexus is restarting.</p>
      <p className="mt-1 mb-5 text-muted-foreground">{what} will be back in a moment.</p>
      <TryAgain />
    </div>
  );
}
