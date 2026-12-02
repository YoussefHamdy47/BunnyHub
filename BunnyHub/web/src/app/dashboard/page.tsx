import { RefreshCw } from "lucide-react";
import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { DiscordIcon } from "@/components/site/brand-icons";
import { Empty, PageHead } from "@/components/site/page-head";
import { Restarting } from "@/components/site/restarting";
import { Img } from "@/components/ui/img";
import { LinkButton } from "@/components/ui/link-button";
import { isDiscordImage } from "@/lib/media";
import { botApi } from "@/server/bot-api/client";
import { GuildList, type GuildList as GuildListT } from "@/server/bot-api/schemas";
import { serverEnv } from "@/server/env";
import { requireLogin } from "@/server/session";

export const metadata: Metadata = { title: "My Servers", robots: { index: false } };

type Guild = GuildListT["guilds"][number];

export default async function MyServers() {
  const w = await requireLogin("/dashboard");
  if (w.kind === "restarting") return <Page>{<Restarting />}</Page>;
  const r = await botApi().call({ path: "/guilds", session: w.token, schema: GuildList });
  if (!r.ok && r.failure.kind === "api" && r.failure.error.error === "no_session") redirect("/auth/login");
  if (!r.ok) return <Page>{<Restarting />}</Page>;
  const here = r.data.guilds.filter((g) => g.botPresent);
  const addable = r.data.guilds.filter((g) => !g.botPresent);
  const invite = serverEnv().inviteUrl;
  return (
    <Page>
      <div className="mb-10">
        <LinkButton href="/auth/login?quiet=1" variant="secondary" icon={<RefreshCw className="size-4" aria-hidden />}>
          Refresh my servers
        </LinkButton>
      </div>
      {r.data.guilds.length === 0 && <Empty>You don’t manage any servers. You need Manage Server in a server to see it here.</Empty>}
      <List title="With BunnyNexus" guilds={here} />
      <List title="Without BunnyNexus" guilds={addable} invite={invite} />
    </Page>
  );
}

function Page({ children }: { children: React.ReactNode }) {
  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="My Servers">Servers where you have Manage Server.</PageHead>
      {children}
    </div>
  );
}

function List({ title, guilds, invite }: { title: string; guilds: Guild[]; invite?: string | null }) {
  if (guilds.length === 0) return null;
  return (
    <section className="mb-14" aria-label={title}>
      <h2 className="heading mb-4 text-2xl">
        {title} <span className="text-muted-foreground">{guilds.length}</span>
      </h2>
      <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
        {guilds.map((g) => (
          <li key={g.id} className="edge flex items-center gap-4 rounded-lg border bg-surface p-4">
            <span className="grid size-12 shrink-0 place-items-center overflow-hidden rounded-xl bg-surface-2 font-cond text-xl font-bold" aria-hidden>
              {isDiscordImage(g.icon) ? <Img src={g.icon} alt="" width={48} height={48} className="size-full" /> : g.name.slice(0, 1).toUpperCase()}
            </span>
            <span className="min-w-0 flex-1">
              <span className="block truncate font-semibold">{g.name}</span>
              <span className="text-sm text-muted-foreground">{g.owner ? "Owner" : "Manage Server"}</span>
            </span>
            {invite && (
              <LinkButton href={`${invite}&guild_id=${g.id}&disable_guild_select=true`} size="sm" icon={<DiscordIcon />} label={`Add BunnyNexus to ${g.name}`}>
                Add
              </LinkButton>
            )}
          </li>
        ))}
      </ul>
    </section>
  );
}
