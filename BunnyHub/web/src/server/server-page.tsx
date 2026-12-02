import "server-only";
import { ArrowLeft, ChevronsUpDown } from "lucide-react";
import { notFound, redirect } from "next/navigation";
import type { ReactNode } from "react";
import { DashPage } from "@/components/dash/dash-page";
import { PermissionBadge } from "@/components/dash/permission-badge";
import { ServerIcon } from "@/components/dash/server-icon";
import { Status } from "@/components/settings/home";
import { Blocked, SettingsProvider } from "@/components/settings/provider";
import { Restarting } from "@/components/site/restarting";
import { LinkButton } from "@/components/ui/link-button";
import { isDiscordImage } from "@/lib/media";
import { sortServers } from "@/lib/servers";
import { cleanName } from "@/lib/settings";
import { botApi } from "./bot-api/client";
import { Guild, GuildList } from "./bot-api/schemas";
import { serverEnv } from "./env";
import { writeState } from "./guild-writes";
import { csrfToken } from "./login";
import { requireLogin } from "./session";

const MY_SERVERS = "/dashboard";

/**
 * A server's settings page. Every page load asks the bot again: its live access check decides, and nothing is cached
 * or shared between people. The server list is only for the switcher and the badge.
 */
export async function serverPage(params: Promise<{ guildId: string }>, body: (guild: Guild) => ReactNode | Promise<ReactNode>): Promise<ReactNode> {
  const { guildId } = await params;
  if (!/^[0-9]{17,20}$/.test(guildId)) notFound();
  const path = `/dashboard/${guildId}`;
  const w = await requireLogin(path);
  const key = serverEnv().login?.cookieKey;
  if (w.kind === "restarting" || !key) return <Later />;
  const r = await botApi().call({ path: `/guilds/${guildId}`, session: w.token, schema: Guild });
  if (!r.ok) {
    const f = r.failure;
    if (f.kind === "api" && f.error.error === "no_session") redirect(`/auth/login?next=${encodeURIComponent(path)}`);
    if (f.kind === "api" && (f.status === 403 || f.status === 404)) notFound();
    return <Later />;
  }
  const guild = r.data;
  if (guild.id !== guildId) return <Later />;
  const list = await botApi().call({ path: "/guilds", session: w.token, schema: GuildList });
  const servers = list.ok ? list.data.guilds : [];
  const name = cleanName(guild.name);
  const inside = await body(guild);
  const others = sortServers(servers.filter((g) => g.botPresent && g.id !== guildId));
  return (
    <DashPage edges>
      <SettingsProvider initial={guild} csrf={csrfToken(key, w.token)} userId={w.session.user.id} paused={writeState().paused()} path={path}>
        <div className="mx-auto max-w-5xl">
          <header data-tint="" className="band relative rounded-2xl border px-5 py-5 sm:px-7">
            <div className="flex flex-wrap items-center gap-x-5 gap-y-4">
              <ServerIcon name={name} icon={isDiscordImage(guild.icon) ? guild.icon : null} className="size-16 sm:size-20 [&_.server-face]:text-3xl" />
              <div className="min-w-0 flex-1 basis-48">
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
                  <h1 className="heading line-clamp-2 text-3xl wrap-anywhere sm:text-4xl">
                    <bdi>{name}</bdi>
                  </h1>
                  <Badge permission={servers.find((g) => g.id === guildId)?.permission} />
                </div>
                <div className="mt-2">
                  <Status />
                </div>
              </div>
              <details className="relative max-sm:w-full">
                <summary className="flex min-h-11 cursor-pointer list-none items-center justify-center gap-2 rounded-lg border border-border-strong bg-surface px-4 font-semibold transition-colors hover:bg-surface-2 [&::-webkit-details-marker]:hidden">
                  Switch server <ChevronsUpDown className="size-4 text-muted-foreground" aria-hidden />
                </summary>
                <ul className="absolute right-0 z-20 mt-2 max-h-80 w-72 max-w-full overflow-y-auto rounded-xl border border-border-strong bg-surface p-2 shadow-lg max-sm:w-full">
                  {others.map((g) => (
                    <li key={g.id}>
                      <a href={`/dashboard/${g.id}`} data-tint="" className="flex items-center gap-3 rounded-md px-2 py-2 hover:bg-surface-2">
                        <ServerIcon name={g.name} icon={isDiscordImage(g.icon) ? g.icon : null} className="size-9 [&_.server-face]:text-lg [&_.server-glow]:hidden" />
                        <bdi className="line-clamp-2 min-w-0 wrap-anywhere">{cleanName(g.name)}</bdi>
                      </a>
                    </li>
                  ))}
                  <li>
                    <a href={MY_SERVERS} className="block rounded-md px-2 py-2.5 font-semibold hover:bg-surface-2">
                      All my servers
                    </a>
                  </li>
                </ul>
              </details>
            </div>
          </header>
          <div id="server-body" className="mt-6 min-w-0">
            <Blocked sticky />
            {inside}
          </div>
        </div>
      </SettingsProvider>
    </DashPage>
  );
}

function Badge({ permission }: { permission: GuildList["guilds"][number]["permission"] | undefined }) {
  return permission ? <PermissionBadge permission={permission} /> : null;
}

function Later() {
  return (
    <DashPage>
      <div className="mx-auto mb-6 max-w-2xl">
        <LinkButton href="/dashboard" variant="secondary" size="sm" icon={<ArrowLeft className="size-4" aria-hidden />}>
          My Servers
        </LinkButton>
      </div>
      <Restarting again />
    </DashPage>
  );
}
