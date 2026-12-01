import Link from "next/link";
import { SITE } from "@/lib/site";

type Links = { inviteUrl: string | null; supportUrl: string | null; voteUrl: string | null };

export function Footer({ inviteUrl, supportUrl, voteUrl }: Links) {
  const links = [
    { href: "/free-games", label: "Free games", internal: true },
    inviteUrl && { href: inviteUrl, label: "Add to Discord" },
    supportUrl && { href: supportUrl, label: "Support server" },
    voteUrl && { href: voteUrl, label: "Vote on top.gg" },
  ].filter((l): l is { href: string; label: string; internal?: boolean } => Boolean(l));
  return (
    <footer className="mt-20 border-t">
      <div className="mx-auto flex max-w-7xl flex-col gap-6 px-4 py-8 text-sm sm:px-6 md:flex-row md:items-start md:justify-between">
        <div className="max-w-md space-y-2">
          <p className="font-cond text-lg font-extrabold uppercase">BunnyNexus</p>
          <p className="text-muted-foreground">
            Open source under {SITE.license}.{" "}
            <a href={SITE.repoUrl} rel="noopener noreferrer" className="font-semibold text-foreground underline underline-offset-4 hover:text-primary-text">
              Source code on GitHub
            </a>
          </p>
          <p className="text-xs text-muted-foreground">Not affiliated with Discord or any store. Prices and availability come from the stores.</p>
        </div>
        <ul className="flex flex-wrap gap-x-6 gap-y-2">
          {links.map((l) => (
            <li key={l.href}>
              {l.internal ? (
                <Link href={l.href} className="label text-muted-foreground hover:text-foreground">{l.label}</Link>
              ) : (
                <a href={l.href} rel="noopener noreferrer" className="label text-muted-foreground hover:text-foreground">{l.label}</a>
              )}
            </li>
          ))}
        </ul>
      </div>
    </footer>
  );
}
