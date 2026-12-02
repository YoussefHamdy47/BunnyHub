/** The top of an inner page: its name and one plain line of facts. */
export function PageHead({ title, children }: { title: string; children?: React.ReactNode }) {
  return (
    <header className="pt-26 pb-6 md:pt-30">
      <h1 className="heading text-5xl sm:text-6xl">{title}</h1>
      {children && <p className="mt-3 max-w-prose text-lg text-muted-foreground">{children}</p>}
    </header>
  );
}

export function Empty({ children }: { children: React.ReactNode }) {
  return <p className="rounded-lg border border-dashed p-10 text-center text-muted-foreground">{children}</p>;
}
