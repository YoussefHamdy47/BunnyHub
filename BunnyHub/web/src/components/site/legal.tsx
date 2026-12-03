import { PageHead } from "@/components/site/page-head";
import { LEGAL, mailto } from "@/lib/legal";

export type LegalSection = { id: string; title: string; body: React.ReactNode };

/** The Privacy Policy and the Terms: version, date, contents and numbered sections. Plain server HTML. */
export function LegalPage({ title, sections }: { title: string; sections: LegalSection[] }) {
  return (
    <div className="legal mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title={title}>
        Version {LEGAL.version}, in effect from <Fact>{LEGAL.effective}</Fact>.
      </PageHead>
      <div className="grid gap-10 lg:grid-cols-[15rem_minmax(0,1fr)]">
        <nav aria-label="Contents" className="legal-contents lg:sticky lg:top-24 lg:max-h-[calc(100dvh-7rem)] lg:self-start lg:overflow-y-auto">
          <h2 className="heading mb-3 text-xl">Contents</h2>
          <ol className="space-y-0.5">
            {sections.map((s, i) => (
              <li key={s.id}>
                <a href={`#${s.id}`} className="block rounded-sm py-1 text-muted-foreground hover:text-foreground">
                  {i + 1}. {s.title}
                </a>
              </li>
            ))}
          </ol>
        </nav>
        <div className="max-w-[46rem] space-y-10 text-lg leading-relaxed">
          {sections.map((s, i) => (
            <section key={s.id} id={s.id} aria-labelledby={`${s.id}-title`}>
              <h2 id={`${s.id}-title`} className="heading mb-3 text-2xl">
                {i + 1}. {s.title}
              </h2>
              <div className="space-y-4">{s.body}</div>
            </section>
          ))}
        </div>
      </div>
    </div>
  );
}

/** A fact from lib/legal.ts; one the owner hasn't given yet stands out. */
export function Fact({ children }: { children: string }) {
  return children.startsWith("[OWNER") ? <mark className="rounded-sm bg-primary/25 px-1 font-semibold text-foreground">{children}</mark> : <>{children}</>;
}

export function Mail() {
  const href = mailto(LEGAL.contact);
  return href ? <A href={href}>{LEGAL.contact}</A> : <Fact>{LEGAL.contact}</Fact>;
}

export function A({ href, children }: { href: string; children: React.ReactNode }) {
  return (
    <a href={href} rel="noopener noreferrer" className="font-medium break-words text-primary-text underline underline-offset-4">
      {children}
    </a>
  );
}

export function Code({ children }: { children: React.ReactNode }) {
  return <code className="rounded-sm bg-surface-2 px-1.5 py-0.5 text-[0.9em]">{children}</code>;
}

export function List({ items }: { items: React.ReactNode[] }) {
  return (
    <ul className="list-disc space-y-1.5 pl-6">
      {items.map((x, i) => (
        <li key={i}>{x}</li>
      ))}
    </ul>
  );
}

/** A table that becomes a list of blocks on a phone. */
export function Table({ label, head, rows }: { label: string; head: [string, string, string]; rows: [string, string, string][] }) {
  return (
    <table className="w-full border-t text-base max-sm:block">
      <caption className="sr-only">{label}</caption>
      <thead className="max-sm:sr-only">
        <tr className="border-b text-left">
          {head.map((h) => (
            <th key={h} scope="col" className="py-2 pr-4 font-semibold">
              {h}
            </th>
          ))}
        </tr>
      </thead>
      <tbody className="max-sm:block">
        {rows.map((r) => (
          <tr key={r[0]} className="border-b align-top max-sm:block max-sm:py-3">
            <th scope="row" className="py-2.5 pr-4 text-left font-medium max-sm:block max-sm:py-0.5 sm:w-[38%]">
              {r[0]}
            </th>
            {[r[1], r[2]].map((cell, i) => (
              <td key={i} className="py-2.5 pr-4 max-sm:block max-sm:py-0.5">
                <span className="text-muted-foreground sm:hidden">{head[i + 1]}: </span>
                {cell}
              </td>
            ))}
          </tr>
        ))}
      </tbody>
    </table>
  );
}
