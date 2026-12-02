import { Crown, ShieldCheck, Wrench } from "lucide-react";
import { PERMISSION_LABEL, type Permission } from "@/lib/servers";
import { cn } from "@/lib/utils";

const ICON = { owner: Crown, administrator: ShieldCheck, manage_server: Wrench } as const;

/** What you hold in a server: its own icon, colour and words for each. */
export function PermissionBadge({ permission, className }: { permission: Permission; className?: string }) {
  const Icon = ICON[permission];
  return (
    <span data-permission={permission} className={cn("permission inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-xs font-semibold whitespace-nowrap sm:text-[0.8rem]", className)}>
      <Icon className="size-3.5 shrink-0" aria-hidden /> {PERMISSION_LABEL[permission]}
    </span>
  );
}
