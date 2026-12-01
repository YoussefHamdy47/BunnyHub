import type { Metadata, Viewport } from "next";
import { Archivo, Inter } from "next/font/google";
import { headers } from "next/headers";
import { Footer } from "@/components/site/footer";
import { Header } from "@/components/site/header";
import { SITE } from "@/lib/site";
import { serverEnv } from "@/server/env";
import "./globals.css";

// Self-hosted by next/font at build time: visitors never call Google, and the CSP needs no font host.
const inter = Inter({ subsets: ["latin"], variable: "--font-inter", display: "swap" });
const archivo = Archivo({ subsets: ["latin"], variable: "--font-archivo", axes: ["wdth"], display: "swap" });

export const metadata: Metadata = {
  title: { default: `${SITE.name}: free games for your Discord server`, template: `%s · ${SITE.name}` },
  description: SITE.description,
  applicationName: SITE.name,
};

export const viewport: Viewport = {
  themeColor: [
    { media: "(prefers-color-scheme: dark)", color: "#080b11" },
    { media: "(prefers-color-scheme: light)", color: "#f4f6f9" },
  ],
};

export default async function RootLayout({ children }: Readonly<{ children: React.ReactNode }>) {
  const nonce = (await headers()).get("x-nonce") ?? undefined;
  const env = serverEnv();
  return (
    // Dark first: the server renders dark; theme.js switches to light before paint when that was chosen.
    <html lang="en" className={`dark ${inter.variable} ${archivo.variable}`} suppressHydrationWarning>
      <head>
        {/* Blocking on purpose: it sets the theme before the first paint, so there is no flash. */}
        {/* eslint-disable-next-line @next/next/no-sync-scripts */}
        <script src="/theme.js" nonce={nonce} />
      </head>
      <body className="page-glow flex min-h-dvh flex-col">
        <a href="#main" className="sr-only z-50 rounded-md bg-primary px-4 py-2 font-semibold text-primary-foreground focus:not-sr-only focus:fixed focus:top-3 focus:left-3">
          Skip to content
        </a>
        <Header inviteUrl={env.inviteUrl} />
        <main id="main" className="flex-1">
          {children}
        </main>
        <Footer inviteUrl={env.inviteUrl} supportUrl={env.supportUrl} voteUrl={env.voteUrl} />
      </body>
    </html>
  );
}
