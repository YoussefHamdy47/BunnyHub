import type { Metadata } from "next";
import { RolesCard } from "@/components/settings/roles-card";
import { serverPage } from "@/server/server-page";

export const metadata: Metadata = { title: "Roles", robots: { index: false } };

export default function Page({ params }: PageProps<"/dashboard/[guildId]/roles">) {
  return serverPage(params, "/roles", () => <RolesCard />);
}
