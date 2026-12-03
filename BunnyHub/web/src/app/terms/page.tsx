import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { A, Fact, LegalPage, List, Mail, type LegalSection } from "@/components/site/legal";
import { hostConfig } from "@/lib/hosts";
import { LEGAL } from "@/lib/legal";
import { SITE } from "@/lib/site";

export const metadata: Metadata = { title: "Terms of Service", description: "The rules for using the BunnyNexus bot and website." };

const SECTIONS: LegalSection[] = [
  {
    id: "agreement",
    title: "These terms",
    body: (
      <>
        <p>
          These terms are between you and <Fact>{LEGAL.operator}</Fact>, an individual in Egypt, who runs the BunnyNexus Discord bot and this website. By using them you accept these terms. If you don’t accept them, please don’t use BunnyNexus. Discord is not a party to these terms.
        </p>
        <p>
          The <A href="/privacy">Privacy Policy</A> explains what is stored about you.
        </p>
      </>
    ),
  },
  {
    id: "discord",
    title: "Discord’s rules and your age",
    body: (
      <>
        <p>You must follow Discord’s Terms of Service and Community Guidelines. Where these terms conflict with Discord’s developer terms, Discord’s apply.</p>
        <p>You must be at least 13, or Discord’s minimum age in your country if that is higher. If you are too young to agree to terms where you live, a parent or guardian must agree for you.</p>
        <p>Some listed games are rated 18+. Follow the store’s age rating and your local law. Being listed here doesn’t mean a game suits everyone.</p>
      </>
    ),
  },
  {
    id: "admins",
    title: "Server admins",
    body: <p>If you add or set up the bot in a server, you must be allowed to do so. You are responsible for the channels, roles, pings and moderation actions you choose, and for who can manage the bot in your server.</p>,
  },
  {
    id: "use",
    title: "Acceptable use",
    body: (
      <>
        <p>Don’t:</p>
        <List
          items={[
            "use BunnyNexus to break a law or harm, harass or deceive people",
            "send spam or try to overload, attack or bypass the limits of the bot or website",
            "try to reach other people’s accounts, servers or data",
            "pretend to be BunnyNexus or its operator",
          ]}
        />
        <p>Report a problem, abuse or a security issue by email. Please don’t publish a security issue before it is fixed.</p>
      </>
    ),
  },
  {
    id: "prices",
    title: "Prices and free offers",
    body: <p>Prices, free offers, end dates, ratings and descriptions come from stores and other sources. They can be wrong or out of date, and can differ in your country. Check the store before you buy or claim. You buy from the store, not from BunnyNexus, and the store’s terms apply.</p>,
  },
  {
    id: "links",
    title: "Links, names and pictures",
    body: <p>Links lead to sites BunnyNexus doesn’t control. BunnyNexus is not affiliated with or endorsed by Discord, Top.gg or any store. Game names, logos and pictures belong to their owners. If you own something shown here and object, email us.</p>,
  },
  {
    id: "code",
    title: "Source code",
    body: (
      <p>
        The code is open source under the GNU Affero General Public License, version 3 ({SITE.license}), on <A href={SITE.repoUrl}>GitHub</A>. That licence covers the code. These terms cover only the bot and website we host, and don’t limit what the licence lets you do with the code.
      </p>
    ),
  },
  {
    id: "availability",
    title: "Availability",
    body: <p>BunnyNexus is free. It can change, stop for a while, or end. Alerts can be late or missed. Where possible, we announce it before closing the service.</p>,
  },
  {
    id: "ending",
    title: "Stopping",
    body: (
      <>
        <p>You can stop at any time: turn off DMs, remove the bot from your server, and delete your data in Account or by email.</p>
        <p>We can limit or stop access for a person or server that breaks these terms or the law, or puts others or the service at risk. Where it is reasonable, we say why first. Email us if you think it was a mistake.</p>
      </>
    ),
  },
  {
    id: "liability",
    title: "As is, and liability",
    body: (
      <>
        <p>As far as the law allows, BunnyNexus is provided as is, without promises that it is always available, correct or fit for a particular purpose, and we are not liable for indirect losses, or for losses caused by stores, Discord, hosting providers or wrong offers.</p>
        <p>Nothing here limits liability that the law doesn’t let us limit, such as for fraud or intentional harm, and nothing takes away your rights as a consumer.</p>
      </>
    ),
  },
  {
    id: "law",
    title: "Governing law",
    body: <p>Egyptian law governs these terms. You keep the rights that the consumer and privacy laws of the place where you live give you, including any right to use your local courts.</p>,
  },
  {
    id: "contact",
    title: "Contact",
    body: (
      <p>
        <Mail />
      </p>
    ),
  },
  {
    id: "changes",
    title: "Changes",
    body: <p>When these terms change, the version and date at the top change. Important changes are announced on the website or in the support server before they apply. If you don’t agree with a change, you can stop using BunnyNexus.</p>,
  },
];

export default function Terms() {
  if (!hostConfig().legal) notFound();
  return <LegalPage title="Terms of Service" sections={SECTIONS} />;
}
