import { Settings2 } from "lucide-react";
import { DiscordIcon } from "@/components/site/brand-icons";
import { LinkButton } from "@/components/ui/link-button";
import { isDiscordImage } from "@/lib/media";
import type { Permission } from "@/lib/servers";
import { PermissionBadge } from "./permission-badge";
import { ServerIcon } from "./server-icon";

type Server = { id: string; name: string; icon: string | null; permission: Permission };

const CARD = "server-card flex h-full flex-col items-center rounded-xl border px-3 pt-7 pb-5 text-center sm:px-5";

function Face({ s }: { s: Server }) {
  return (
    <>
      <ServerIcon name={s.name} icon={isDiscordImage(s.icon) ? s.icon : null} className="size-20 sm:size-24" />
      <h3 className="mt-5 line-clamp-2 w-full leading-snug font-semibold break-words sm:text-lg">{s.name}</h3>
      <PermissionBadge permission={s.permission} className="mt-2 mb-5" />
    </>
  );
}

/** A server with the bot: the whole card is one link. */
export function ManageCard({ server }: { server: Server }) {
  return (
    <a href={`/dashboard/${server.id}`} data-tint="" className={CARD}>
      <Face s={server} />
      <span className="key card-key font-cond mt-auto inline-flex h-9 items-center gap-2 rounded-md px-4 text-[1.02rem] font-bold">
        <Settings2 className="size-4" aria-hidden /> Manage
      </span>
    </a>
  );
}

/** A server without the bot: only Add is a link. */
export function AddCard({ server, invite }: { server: Server; invite: string | null }) {
  return (
    <div data-tint="" className={CARD}>
      <Face s={server} />
      {invite && (
        <LinkButton href={`${invite}&guild_id=${server.id}&disable_guild_select=true`} variant="secondary" size="sm" icon={<DiscordIcon />} label={`Add BunnyNexus to ${server.name}`} className="card-key mt-auto">
          Add
        </LinkButton>
      )}
    </div>
  );
}
