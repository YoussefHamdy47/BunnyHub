import { RefreshCw } from "lucide-react";
import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { DashPage } from "@/components/dash/dash-page";
import { ServerLists } from "@/components/dash/server-lists";
import { Empty } from "@/components/site/page-head";
import { LegalNotice } from "@/components/site/legal-notice";
import { Restarting } from "@/components/site/restarting";
import { LinkButton } from "@/components/ui/link-button";
import { sortServers } from "@/lib/servers";
import { botApi } from "@/server/bot-api/client";
import { GuildList } from "@/server/bot-api/schemas";
import { serverEnv } from "@/server/env";
import { requireLogin } from "@/server/session";

export const metadata: Metadata = { title: "My Servers", robots: { index: false } };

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
      <ServerLists servers={servers} invite={serverEnv().inviteUrl} />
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
      <LegalNotice className="mt-6 text-center" />
    </DashPage>
  );
}
