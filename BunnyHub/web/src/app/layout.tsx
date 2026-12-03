import type { Metadata, Viewport } from "next";
import { Barlow, Barlow_Condensed } from "next/font/google";
import { headers } from "next/headers";
import { Footer } from "@/components/site/footer";
import { Images } from "@/components/site/images";
import { Offline } from "@/components/site/offline";
import { HeaderShell } from "@/components/site/header-shell";
import { PageLoading } from "@/components/site/page-loading";
import { hostConfig } from "@/lib/hosts";
import { NAV, SITE } from "@/lib/site";
import { serverEnv } from "@/server/env";
import { csrfToken } from "@/server/login";
import { who } from "@/server/session";
import "./globals.css";

// Self-hosted by next/font at build time: visitors never call Google, and the CSP needs no font host.
const barlow = Barlow({ subsets: ["latin"], weight: ["400", "500", "600", "700"], variable: "--font-barlow", display: "swap" });
const barlowCondensed = Barlow_Condensed({ subsets: ["latin"], weight: ["600", "700"], variable: "--font-barlow-condensed", display: "swap" });

export const metadata: Metadata = {
  title: { default: `${SITE.name}: free games and deals`, template: `%s · ${SITE.name}` },
  description: SITE.description,
  applicationName: SITE.name,
};

export const viewport: Viewport = {
  themeColor: [
    { media: "(prefers-color-scheme: dark)", color: "#0c0c0e" },
    { media: "(prefers-color-scheme: light)", color: "#f3f3f1" },
  ],
};

export default async function RootLayout({ children }: Readonly<{ children: React.ReactNode }>) {
  const h = await headers();
  const nonce = h.get("x-nonce") ?? undefined;
  const area = h.get("x-area") === "dashboard" ? "dashboard" : "public";
  const env = serverEnv();
  const { publicUrl, dashboardUrl, legal } = hostConfig();
  // The login cookie exists on the dashboard host only; the public host never looks for one.
  const w = area === "dashboard" ? await who() : ({ kind: "out" } as const);
  const signedIn = w.kind === "in" && env.login ? w : null;
  const to = (path: string) => (area === "public" ? path : `${publicUrl.origin}${path}${signedIn ? "#in" : ""}`);
  return (
    // Dark first: the server renders dark; theme.js switches to light before paint when that was chosen.
    <html lang="en" className={`dark ${barlow.variable} ${barlowCondensed.variable}`} suppressHydrationWarning>
      <head>
        {/* Blocking on purpose: it sets the theme before the first paint, so there is no flash. */}
        {/* eslint-disable-next-line @next/next/no-sync-scripts */}
        <script src="/theme.js" nonce={nonce} />
      </head>
      <body className="flex min-h-dvh flex-col">
        <a href="#main" className="sr-only z-50 rounded-md bg-primary px-4 py-2 font-semibold text-primary-foreground focus:not-sr-only focus:fixed focus:top-3 focus:left-3">
          Skip to content
        </a>
        <HeaderShell
          area={area}
          home={to("/")}
          nav={NAV.map((n) => ({ path: n.href, href: to(n.href), label: n.label }))}
          loginUrl={`${dashboardUrl.origin}/auth/login`}
          dashboardUrl={dashboardUrl.origin}
          inviteUrl={env.inviteUrl}
          user={signedIn ? { name: signedIn.session.user.name, avatar: signedIn.session.user.avatar, csrf: csrfToken(env.login!.cookieKey, signedIn.token) } : null}
        />
        <main id="main" className="flex-1">
          {children}
        </main>
        <PageLoading hosts={[publicUrl.origin, dashboardUrl.origin]} />
        <Images />
        <Offline />
        <Footer home={to("/")} aboutUrl={to("/about")} privacyUrl={legal ? to("/privacy") : null} termsUrl={legal ? to("/terms") : null} inviteUrl={env.inviteUrl} supportUrl={env.supportUrl} voteUrl={env.voteUrl} />
      </body>
    </html>
  );
}
