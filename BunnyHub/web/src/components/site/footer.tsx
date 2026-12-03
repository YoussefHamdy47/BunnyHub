import { Info, LifeBuoy, ScrollText, ShieldCheck } from "lucide-react";
import { DiscordIcon, TopggIcon } from "./brand-icons";
import { Logo } from "./logo";

type Links = { home: string; aboutUrl: string; privacyUrl: string | null; termsUrl: string | null; inviteUrl: string | null; supportUrl: string | null; voteUrl: string | null };

export function Footer({ home, aboutUrl, privacyUrl, termsUrl, inviteUrl, supportUrl, voteUrl }: Links) {
  const link = "inline-flex items-center gap-2 rounded-sm font-medium text-muted-foreground transition-colors hover:text-foreground";
  return (
    <footer className="mt-24 border-t">
      <div className="mx-auto flex max-w-7xl flex-col gap-6 px-4 py-10 sm:px-6 md:flex-row md:items-center md:justify-between">
        <Logo href={home} />
        <ul className="flex flex-col gap-x-8 gap-y-4 sm:flex-row sm:flex-wrap">
          {supportUrl && (
            <li>
              <a href={supportUrl} rel="noopener noreferrer" className={link}>
                <LifeBuoy className="size-[1.15em]" aria-hidden /> Support Server
              </a>
            </li>
          )}
          {inviteUrl && (
            <li>
              <a href={inviteUrl} rel="noopener noreferrer" className={link}>
                <DiscordIcon /> Add to Discord
              </a>
            </li>
          )}
          {voteUrl && (
            <li>
              <a href={voteUrl} rel="noopener noreferrer" className={link}>
                <TopggIcon /> Vote on Top.gg
              </a>
            </li>
          )}
          <li>
            <a href={aboutUrl} className={link}>
              <Info className="size-[1.15em]" aria-hidden /> About
            </a>
          </li>
          {privacyUrl && (
            <li>
              <a href={privacyUrl} className={link}>
                <ShieldCheck className="size-[1.15em]" aria-hidden /> Privacy
              </a>
            </li>
          )}
          {termsUrl && (
            <li>
              <a href={termsUrl} className={link}>
                <ScrollText className="size-[1.15em]" aria-hidden /> Terms
              </a>
            </li>
          )}
        </ul>
      </div>
    </footer>
  );
}
