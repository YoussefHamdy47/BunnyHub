import type { Metadata } from "next";
import { SectionCards } from "@/components/settings/section-cards";
import { serverPage } from "@/server/server-page";

export const metadata: Metadata = { title: "Free Games", robots: { index: false } };

export default function Page({ params }: PageProps<"/dashboard/[guildId]/free-games">) {
  return serverPage(params, "/free-games", () => <SectionCards />);
}
