import type { Form } from "./settings";
import type { Change } from "./write-input";

/** One save of several that belong together. `what`: its name in a sentence. */
export type Step = { key: string; what: string; change: Change; draft?: Form };
export type Chained = { ok: boolean; done: Step[]; left: Step[] };

/**
 * Saves that follow each other: each waits for the bot to confirm the one before, and the first that isn't confirmed
 * ends it. Nothing is sent twice, and the whole counts as saved only when every one was.
 */
export async function runChain(steps: readonly Step[], run: (s: Step) => Promise<boolean>): Promise<Chained> {
  for (let i = 0; i < steps.length; i++) if (!(await run(steps[i]!))) return { ok: false, done: steps.slice(0, i), left: steps.slice(i) };
  return { ok: true, done: [...steps], left: [] };
}

/** What a chain that stopped has saved and not saved; null when its own answer says it all. */
export function partText({ done, left }: Pick<Chained, "done" | "left">): string | null {
  const list = (s: Step[]) => s.map((x) => x.what).join(", ");
  if (done.length > 0) return `Saved: ${list(done)}. Not confirmed: ${list(left)}.`;
  return left.length > 1 ? `Not sent: ${list(left.slice(1))}.` : null;
}
