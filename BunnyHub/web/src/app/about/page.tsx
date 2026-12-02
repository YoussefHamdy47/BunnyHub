import type { Metadata } from "next";
import { PageHead } from "@/components/site/page-head";
import { SITE } from "@/lib/site";
import { countView } from "@/server/public-data";

export const metadata: Metadata = { title: "About", description: "BunnyNexus's licence, source code and credits." };

const link = "font-medium text-primary-text underline underline-offset-4";

export default async function AboutPage({ searchParams }: PageProps<"/about">) {
  countView("/about", (await searchParams).ref);
  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="About" />
      <div className="max-w-prose space-y-10 text-lg leading-relaxed">
        <section>
          <h2 className="heading mb-3 text-2xl">Source code</h2>
          <p>
            BunnyNexus is open source under the GNU Affero General Public License, version 3 ({SITE.license}). Based on BunnyNexus by Youssef Hamdy. The bot and this site are on{" "}
            <a href={SITE.repoUrl} rel="noopener noreferrer" className={link}>
              GitHub
            </a>
            .
          </p>
        </section>
        <section>
          <h2 className="heading mb-3 text-2xl">Stores and prices</h2>
          <p>BunnyNexus is not affiliated with Discord or any store. Games, prices and dates come from the stores and can change. Game art belongs to its owners.</p>
        </section>
        <section>
          <h2 className="heading mb-3 text-2xl">Credits</h2>
          <p>
            Flags and symbols in the Discord preview are{" "}
            <a href="https://github.com/jdecked/twemoji" rel="noopener noreferrer" className={link}>
              Twemoji
            </a>{" "}
            (CC-BY 4.0). Brand marks are from Simple Icons, interface icons from Lucide, and the typeface is Barlow.
          </p>
        </section>
      </div>
    </div>
  );
}
