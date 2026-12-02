import { Rabbit } from "@/components/dash/doodles";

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
  return (
    <div className="flex flex-col items-center gap-3 px-4 py-12 text-center">
      <Rabbit className="size-20 text-muted-foreground/60" />
      <p className="max-w-md text-lg">{children}</p>
    </div>
  );
}
