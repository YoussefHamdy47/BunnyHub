import { RefreshCw } from "lucide-react";
import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { DashPage } from "@/components/dash/dash-page";
import { AddCard, ManageCard } from "@/components/dash/server-card";
import { Empty } from "@/components/site/page-head";
import { Restarting } from "@/components/site/restarting";
import { LinkButton } from "@/components/ui/link-button";
import { sortServers } from "@/lib/servers";
import { botApi } from "@/server/bot-api/client";
import { GuildList, type GuildList as GuildListT } from "@/server/bot-api/schemas";
import { serverEnv } from "@/server/env";
import { requireLogin } from "@/server/session";

export const metadata: Metadata = { title: "My Servers", robots: { index: false } };

type Guild = GuildListT["guilds"][number];

export default async function MyServers() {
  const w = await requireLogin("/dashboard");
  if (w.kind === "restarting") return <Page>{<Restarting again />}</Page>;
  const r = await botApi().call({ path: "/guilds", session: w.token, schema: GuildList });
  if (!r.ok && r.failure.kind === "api" && r.failure.error.error === "no_session") redirect("/auth/login");
  if (!r.ok) return <Page>{<Restarting again />}</Page>;
  const servers = sortServers(r.data.guilds);
  return (
    <Page>
      {servers.length === 0 && <Empty>You don’t manage any servers. You need Manage Server in a server to see it here.</Empty>}
      <List title="With BunnyNexus" servers={servers.filter((g) => g.botPresent)} />
      <List title="Without BunnyNexus" servers={servers.filter((g) => !g.botPresent)} invite={serverEnv().inviteUrl} />
    </Page>
  );
}

function Page({ children }: { children: React.ReactNode }) {
  return (
    <DashPage title="My Servers">
      {children}
      <div className="flex flex-wrap items-center justify-center gap-x-4 gap-y-3">
        <p className="text-muted-foreground">Missing a server?</p>
        <LinkButton href="/auth/login?quiet=1" variant="secondary" size="sm" icon={<RefreshCw className="size-4" aria-hidden />} label="Refresh my servers">
          Refresh
        </LinkButton>
      </div>
    </DashPage>
  );
}

function List({ title, servers, invite }: { title: string; servers: Guild[]; invite?: string | null }) {
  if (servers.length === 0) return null;
  return (
    <section className="mb-16" aria-label={title}>
      <h2 className="heading mb-6 text-center text-2xl">
        {title} <span className="text-muted-foreground">{servers.length}</span>
      </h2>
      <ul className="flex flex-wrap justify-center gap-3 sm:gap-5">
        {servers.map((g) => (
          <li key={g.id} className="w-[calc(50%-0.375rem)] sm:w-60">
            {g.botPresent ? <ManageCard server={g} /> : <AddCard server={g} invite={invite ?? null} />}
          </li>
        ))}
      </ul>
    </section>
  );
}
