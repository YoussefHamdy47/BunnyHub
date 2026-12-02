import type { Metadata } from "next";
import { DealsCard } from "@/components/settings/deals-card";
import { serverPage } from "@/server/server-page";

export const metadata: Metadata = { title: "Deals Board", robots: { index: false } };

export default function Page({ params }: PageProps<"/dashboard/[guildId]/deals">) {
  return serverPage(params, "/deals", () => <DealsCard />);
}
