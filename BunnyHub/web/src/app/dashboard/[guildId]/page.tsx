import type { Metadata } from "next";
import { Home } from "@/components/settings/home";
import { samples } from "@/server/samples";
import { serverPage } from "@/server/server-page";

export const metadata: Metadata = { title: "Home", robots: { index: false } };

export default function Page({ params }: PageProps<"/dashboard/[guildId]">) {
  return serverPage(params, async () => <Home {...(await samples())} now={Date.now()} />);
}
