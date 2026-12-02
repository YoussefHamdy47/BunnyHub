"use client";

import { Search } from "lucide-react";
import { useState } from "react";
import type { Permission } from "@/lib/servers";
import { findServers, SEARCH_FROM } from "@/lib/servers";
import { AddCard, ManageCard } from "./server-card";

type Server = { id: string; name: string; icon: string | null; permission: Permission; botPresent: boolean };

/** The servers, with a search when there are many. */
export function ServerLists({ servers, invite }: { servers: Server[]; invite: string | null }) {
  const [query, setQuery] = useState("");
  const shown = findServers(servers, query);
  return (
    <>
      {servers.length >= SEARCH_FROM && (
        <div className="mx-auto mb-12 max-w-md">
          <label className="flex h-12 items-center gap-3 rounded-lg border border-border-strong bg-surface px-4 focus-within:border-ring focus-within:outline-2 focus-within:outline-ring">
            <Search className="size-5 shrink-0 text-muted-foreground" aria-hidden />
            <input type="search" aria-label="Search your servers" placeholder="Search" autoComplete="off" spellCheck={false} value={query} onChange={(e) => setQuery(e.target.value)} className="min-w-0 flex-1 bg-transparent outline-none placeholder:text-muted-foreground" />
          </label>
          <p role="status" className={shown.length === 0 ? "mt-4 text-center text-muted-foreground" : "sr-only"}>
            {query.trim() === "" ? "" : shown.length === 0 ? "No server has that name." : `${shown.length} ${shown.length === 1 ? "server" : "servers"}`}
          </p>
        </div>
      )}
      <List title="With BunnyNexus" servers={shown.filter((g) => g.botPresent)} />
      <List title="Without BunnyNexus" servers={shown.filter((g) => !g.botPresent)} invite={invite} />
    </>
  );
}

function List({ title, servers, invite = null }: { title: string; servers: Server[]; invite?: string | null }) {
  if (servers.length === 0) return null;
  return (
    <section className="mb-16" aria-label={title}>
      <h2 className="heading mb-6 text-center text-2xl">
        {title} <span className="text-muted-foreground">{servers.length}</span>
      </h2>
      <ul className="flex flex-wrap justify-center gap-3 sm:gap-5">
        {servers.map((g) => (
          <li key={g.id} className="w-[calc(50%-0.375rem)] sm:w-60">
            {g.botPresent ? <ManageCard server={g} /> : <AddCard server={g} invite={invite} />}
          </li>
        ))}
      </ul>
    </section>
  );
}
