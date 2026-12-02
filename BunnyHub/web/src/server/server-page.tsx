import "server-only";
import { ArrowLeft, ChevronsUpDown } from "lucide-react";
import { notFound, redirect } from "next/navigation";
import type { ReactNode } from "react";
import { DashPage } from "@/components/dash/dash-page";
import { PermissionBadge } from "@/components/dash/permission-badge";
import { ServerIcon } from "@/components/dash/server-icon";
import { SettingsProvider } from "@/components/settings/provider";
import { Restarting } from "@/components/site/restarting";
import { LinkButton } from "@/components/ui/link-button";
import { isDiscordImage } from "@/lib/media";
import { sortServers } from "@/lib/servers";
import { cleanName, nothingSetUp, TABS } from "@/lib/settings";
import { cn } from "@/lib/utils";
import { botApi } from "./bot-api/client";
import { Guild, GuildList } from "./bot-api/schemas";
import { serverEnv } from "./env";
import { writeState } from "./guild-writes";
import { csrfToken } from "./login";
import { requireLogin } from "./session";

const MY_SERVERS = "/dashboard";

type Tab = (typeof TABS)[number]["path"];

/**
 * A server's settings page. Every page load asks the bot again: its live access check decides, and nothing is cached
 * or shared between people. The server list is only for the switcher and the badge.
 */
export async function serverPage(params: Promise<{ guildId: string }>, tab: Tab, body: (guild: Guild) => ReactNode): Promise<ReactNode> {
  const { guildId } = await params;
  if (!/^[0-9]{17,20}$/.test(guildId)) notFound();
  const path = `/dashboard/${guildId}${tab}`;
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
  return (
    <DashPage>
      <div className="grid gap-x-8 gap-y-6 lg:grid-cols-[15rem_minmax(0,1fr)]">
        <div className="min-w-0 lg:sticky lg:top-24 lg:self-start">
          <details className="relative mb-4">
            <summary data-tint="" aria-label={`${name}. Switch server`} className="dash-panel flex cursor-pointer list-none items-center gap-3 rounded-xl border p-3 [&::-webkit-details-marker]:hidden">
              <ServerIcon name={name} icon={isDiscordImage(guild.icon) ? guild.icon : null} className="size-12 [&_.server-face]:text-2xl" />
              <span className="min-w-0 flex-1">
                <span className="line-clamp-2 font-semibold wrap-anywhere">
                  <bdi>{name}</bdi>
                </span>
                <Badge permission={servers.find((g) => g.id === guildId)?.permission} />
              </span>
              <ChevronsUpDown className="size-5 shrink-0 text-muted-foreground" aria-hidden />
            </summary>
            <ul className="absolute inset-x-0 z-20 mt-2 max-h-80 overflow-y-auto rounded-xl border border-border-strong bg-surface p-2 shadow-lg">
              {sortServers(servers.filter((g) => g.botPresent && g.id !== guildId)).map((g) => (
                <li key={g.id}>
                  <a href={`/dashboard/${g.id}${tab}`} data-tint="" className="flex items-center gap-3 rounded-md px-2 py-2 hover:bg-surface-2">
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
          <nav aria-label="Server settings" className="-mx-4 overflow-x-auto px-4 py-1 sm:-mx-6 sm:px-6 lg:mx-0 lg:overflow-visible lg:px-0">
            <ul className="flex gap-2 lg:flex-col lg:gap-1">
              {tabsFor(guild).map((t) => (
                <li key={t.path} className="shrink-0">
                  <a
                    href={`/dashboard/${guildId}${t.path}`}
                    aria-current={t.path === tab ? "page" : undefined}
                    className={cn(
                      "block rounded-md border px-3.5 py-2.5 font-semibold whitespace-nowrap",
                      t.path === tab ? "border-primary bg-primary text-primary-foreground" : "border-border bg-surface hover:bg-surface-2",
                    )}
                  >
                    {t.label}
                  </a>
                </li>
              ))}
            </ul>
          </nav>
        </div>
        <div id="server-body" className="min-w-0">
          <h1 className="heading mb-6 text-5xl">{TABS.find((t) => t.path === tab)?.label}</h1>
          <SettingsProvider initial={guild} csrf={csrfToken(key, w.token)} userId={w.session.user.id} paused={writeState().paused()} path={path}>
            {body(guild)}
          </SettingsProvider>
        </div>
      </div>
    </DashPage>
  );
}

/** Set Up Everything comes first while nothing is set up. */
function tabsFor(guild: Guild) {
  if (!nothingSetUp(guild)) return TABS;
  return [...TABS].sort((a, b) => Number(b.path === "/setup") - Number(a.path === "/setup"));
}

function Badge({ permission }: { permission: GuildList["guilds"][number]["permission"] | undefined }) {
  return permission ? <PermissionBadge permission={permission} className="mt-1" /> : null;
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
