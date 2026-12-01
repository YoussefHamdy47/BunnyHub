import Link from "next/link";
import { SITE } from "@/lib/site";
import { Logo } from "./logo";

type Links = { inviteUrl: string | null; supportUrl: string | null; voteUrl: string | null };

export function Footer({ inviteUrl, supportUrl, voteUrl }: Links) {
  const community = [
    inviteUrl && { href: inviteUrl, label: "Add to Discord" },
    supportUrl && { href: supportUrl, label: "Support server" },
    voteUrl && { href: voteUrl, label: "Vote on top.gg" },
  ].filter((l): l is { href: string; label: string } => Boolean(l));
  return (
    <footer className="mt-24 border-t bg-surface">
      <div className="mx-auto grid max-w-6xl gap-10 px-4 py-12 sm:px-6 md:grid-cols-[1.4fr_1fr_1fr]">
        <div className="space-y-3">
          <Logo />
          <p className="max-w-sm text-sm text-muted-foreground">{SITE.description}</p>
        </div>
        <FooterList title="Browse" links={[{ href: "/free-games", label: "Free games", internal: true }]} />
        {community.length > 0 && <FooterList title="Community" links={community} />}
      </div>
      <div className="border-t">
        <div className="mx-auto flex max-w-6xl flex-col gap-2 px-4 py-6 text-xs text-muted-foreground sm:flex-row sm:items-center sm:justify-between sm:px-6">
          <p>
            Open source under {SITE.license}.{" "}
            <a href={SITE.repoUrl} rel="noopener noreferrer" className="font-semibold text-foreground underline-offset-4 hover:underline">
              Source code on GitHub
            </a>
          </p>
          <p>Not affiliated with Discord or any store. Prices and availability come from the stores.</p>
        </div>
      </div>
    </footer>
  );
}

function FooterList({ title, links }: { title: string; links: { href: string; label: string; internal?: boolean }[] }) {
  return (
    <div>
      <h2 className="mb-3 text-xs font-bold tracking-widest text-muted-foreground uppercase">{title}</h2>
      <ul className="space-y-2 text-sm">
        {links.map((l) => (
          <li key={l.href}>
            {l.internal ? (
              <Link href={l.href} className="font-medium hover:text-primary-text">{l.label}</Link>
            ) : (
              <a href={l.href} rel="noopener noreferrer" className="font-medium hover:text-primary-text">{l.label}</a>
            )}
          </li>
        ))}
      </ul>
    </div>
  );
}
