"use client";

import { Search } from "lucide-react";
import { useMemo, useState } from "react";

type Command = { usage: string; description: string };

export function CommandList({ commands }: { commands: Command[] }) {
  const [text, setText] = useState("");
  const groups = useMemo(() => {
    const q = text.trim().toLowerCase();
    const out = new Map<string, Command[]>();
    for (const c of commands) {
      if (q && !`${c.usage} ${c.description}`.toLowerCase().includes(q)) continue;
      const name = c.usage.split(" ")[0]!;
      out.set(name, [...(out.get(name) ?? []), c]);
    }
    return [...out.entries()];
  }, [commands, text]);
  const count = groups.reduce((n, [, list]) => n + list.length, 0);
  return (
    <>
      <label className="relative mb-8 block max-w-md">
        <span className="sr-only">Search commands</span>
        <Search className="pointer-events-none absolute top-1/2 left-3.5 size-5 -translate-y-1/2 text-muted-foreground" aria-hidden />
        <input type="search" value={text} onChange={(e) => setText(e.target.value)} placeholder="Search" className="h-12 w-full rounded-md border border-border-strong bg-surface pr-4 pl-11 text-lg" />
      </label>
      <p className="sr-only" aria-live="polite">{`${count} commands shown`}</p>
      {count === 0 && <p className="text-muted-foreground">No command matches “{text}”.</p>}
      <div className="space-y-10">
        {groups.map(([name, list]) => (
          <section key={name} aria-labelledby={`c${name.slice(1)}`}>
            <h2 id={`c${name.slice(1)}`} className="heading mb-2 text-2xl">
              {name}
            </h2>
            <dl className="border-b">
              {list.map((c) => (
                <div key={c.usage} className="grid gap-1 border-t py-3 md:grid-cols-[18rem_1fr] md:gap-6">
                  <dt className="font-semibold">{c.usage}</dt>
                  <dd className="text-muted-foreground">{c.description}</dd>
                </div>
              ))}
            </dl>
          </section>
        ))}
      </div>
    </>
  );
}
