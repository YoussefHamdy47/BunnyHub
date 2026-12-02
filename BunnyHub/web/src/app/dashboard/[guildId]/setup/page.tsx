import type { Metadata } from "next";
import { SetupCard } from "@/components/settings/setup-card";
import { serverPage } from "@/server/server-page";

export const metadata: Metadata = { title: "Set Up Everything", robots: { index: false } };

export default function Page({ params }: PageProps<"/dashboard/[guildId]/setup">) {
  return serverPage(params, "/setup", () => <SetupCard title="What It Makes" />);
}
