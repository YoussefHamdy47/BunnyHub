import { ArrowLeft } from "lucide-react";
import type { Metadata } from "next";
import { notFound, redirect } from "next/navigation";
import { DashPage, DashPanel } from "@/components/dash/dash-page";
import { PermissionBadge } from "@/components/dash/permission-badge";
import { ServerIcon } from "@/components/dash/server-icon";
import { Restarting } from "@/components/site/restarting";
import { LinkButton } from "@/components/ui/link-button";
import { isDiscordImage } from "@/lib/media";
import { botApi } from "@/server/bot-api/client";
import { Guild, GuildList } from "@/server/bot-api/schemas";
import { requireLogin } from "@/server/session";

export const metadata: Metadata = { title: "Server", robots: { index: false } };

export default async function ServerPage({ params }: PageProps<"/dashboard/[guildId]">) {
  const { guildId } = await params;
  if (!/^[0-9]{17,20}$/.test(guildId)) notFound();
  const w = await requireLogin(`/dashboard/${guildId}`);
  if (w.kind === "restarting") return <Later />;
  // The bot's live access check decides; the list only says which badge to show.
  const guild = await botApi().call({ path: `/guilds/${guildId}`, session: w.token, schema: Guild });
  if (!guild.ok) {
    const f = guild.failure;
    if (f.kind === "api" && f.error.error === "no_session") redirect(`/auth/login?next=${encodeURIComponent(`/dashboard/${guildId}`)}`);
    if (f.kind === "api" && (f.status === 403 || f.status === 404)) notFound();
    return <Later />;
  }
  const list = await botApi().call({ path: "/guilds", session: w.token, schema: GuildList });
  const permission = list.ok ? list.data.guilds.find((g) => g.id === guildId)?.permission : undefined;
  const { name, icon } = guild.data;
  return (
    <DashPage>
      <Back />
      <DashPanel className="flex flex-col items-center py-12 text-center">
        <ServerIcon name={name} icon={isDiscordImage(icon) ? icon : null} className="size-28" />
        <h1 className="heading mt-7 max-w-full text-4xl break-words sm:text-5xl">{name}</h1>
        {permission && <PermissionBadge permission={permission} className="mt-4" />}
        <p className="mt-8 max-w-md text-lg text-balance text-muted-foreground">
          Settings for this server aren’t on the website yet. Use <code className="rounded-sm bg-surface-2 px-1.5 py-0.5 text-[0.9em] whitespace-nowrap text-foreground">/free-games setup</code> in Discord.
        </p>
      </DashPanel>
    </DashPage>
  );
}

function Back() {
  return (
    <div className="mx-auto mb-6 max-w-2xl">
      <LinkButton href="/dashboard" variant="secondary" size="sm" icon={<ArrowLeft className="size-4" aria-hidden />}>
        My Servers
      </LinkButton>
    </div>
  );
}

function Later() {
  return (
    <DashPage>
      <Back />
      <Restarting />
    </DashPage>
  );
}
