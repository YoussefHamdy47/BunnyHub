import Link from "next/link";
import { Img } from "@/components/ui/img";
import { SITE } from "@/lib/site";
import avatar from "../../../public/brand/bunnynexus.png";

type Links = { inviteUrl: string | null; supportUrl: string | null; voteUrl: string | null };
type FooterLink = { href: string; label: string; internal?: boolean };

export function Footer({ inviteUrl, supportUrl, voteUrl }: Links) {
  const bot = [inviteUrl && { href: inviteUrl, label: "Add to Discord" }, voteUrl && { href: voteUrl, label: "Vote on top.gg" }].filter(Boolean) as FooterLink[];
  const help = [supportUrl && { href: supportUrl, label: "Support server" }, { href: SITE.repoUrl, label: "Source code" }].filter(Boolean) as FooterLink[];
  return (
    <footer className="mt-24 border-t bg-surface">
      <div className="mx-auto grid max-w-7xl gap-10 px-4 py-12 sm:px-6 md:grid-cols-[1.5fr_repeat(3,1fr)]">
        <div className="space-y-3">
          <div className="flex items-center gap-2.5">
            <Img src={avatar} alt="" width={36} height={36} className="size-9 rounded-full bg-white" />
            <span className="font-cond text-2xl font-extrabold uppercase">BunnyNexus</span>
          </div>
          <p className="max-w-xs text-sm text-muted-foreground">{SITE.description}</p>
        </div>
        <Column title="Browse" links={[{ href: "/free-games", label: "Free games", internal: true }]} />
        {bot.length > 0 && <Column title="The bot" links={bot} />}
        <Column title="Help" links={help} />
      </div>
      <div className="border-t">
        <div className="mx-auto flex max-w-7xl flex-col gap-1 px-4 py-5 text-xs text-muted-foreground sm:flex-row sm:justify-between sm:px-6">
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

function Column({ title, links }: { title: string; links: FooterLink[] }) {
  return (
    <div>
      <h2 className="label mb-3 text-muted-foreground">{title}</h2>
      <ul className="space-y-2 text-sm font-medium">
        {links.map((l) => (
          <li key={l.href}>
            {l.internal ? (
              <Link href={l.href} className="hover:text-primary-text">{l.label}</Link>
            ) : (
              <a href={l.href} rel="noopener noreferrer" className="hover:text-primary-text">{l.label}</a>
            )}
          </li>
        ))}
      </ul>
    </div>
  );
}
