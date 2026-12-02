import { cn } from "@/lib/utils";

/** Our own line drawings, on a 64-unit grid. */
const ART = {
  controller: (
    <>
      <path d="M20 20h24c9 0 14 9 15 19 1 8-7 11-12 5l-4-5H21l-4 5c-5 6-13 3-12-5 1-10 6-19 15-19Z" />
      <path d="M16 30h8M20 26v8" />
      <circle cx="43" cy="27" r="1.8" />
      <circle cx="48" cy="32" r="1.8" />
    </>
  ),
  dpad: <path d="M25 8h14v17h17v14H39v17H25V39H8V25h17ZM32 14l-4 5h8ZM32 50l-4-5h8ZM14 32l5-4v8ZM50 32l-5-4v8Z" />,
  gift: (
    <>
      <path d="M8 22h48v11H8ZM12 33h40v23H12ZM32 22v34" />
      <path d="M32 22c-5-13-20-13-19-4 1 5 11 4 19 4ZM32 22c5-13 20-13 19-4-1 5-11 4-19 4Z" />
    </>
  ),
  key: (
    <>
      <circle cx="19" cy="32" r="11" />
      <circle cx="16" cy="32" r="3" />
      <path d="M30 32h27v8M47 32v6" />
    </>
  ),
  coin: (
    <>
      <ellipse cx="32" cy="25" rx="20" ry="12" />
      <ellipse cx="32" cy="25" rx="12" ry="6" />
      <path d="M12 25v9c0 7 9 12 20 12s20-5 20-12v-9M22 35v9M32 37v9M42 35v9" />
    </>
  ),
  tag: (
    <>
      <path d="M8 12h23l25 25-20 20L11 32Z" />
      <circle cx="18" cy="21" r="4" />
      <path d="m29 43 14-12" />
    </>
  ),
  rabbit: (
    <>
      <path d="M24 29C16 18 14 6 20 5s9 11 9 22M35 27c0-11 4-22 10-21s4 13-4 23" />
      <path d="M32 26c12 0 19 8 19 17 0 10-8 16-19 16s-19-6-19-16c0-9 7-17 19-17Z" />
      <circle cx="25" cy="41" r="1.6" />
      <circle cx="39" cy="41" r="1.6" />
      <path d="m30 47 2 2 2-2M32 49v3M22 49l-8-2M22 52l-8 2M42 49l8-2M42 52l8 2" />
    </>
  ),
} as const;

/** The rabbit on its own, for a list with nothing in it. */
export function Rabbit({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 64 64" className={className} fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden>
      {ART.rabbit}
    </svg>
  );
}

/** Where each sits (edges first, a few between the cards), its tilt and size. Phones keep the ones without `wide`. */
const SPOTS: { art: keyof typeof ART; at: string; wide?: boolean }[] = [
  { art: "controller", at: "top-24 left-[3%] size-20 -rotate-12 max-md:top-17 max-md:size-10" },
  { art: "gift", at: "top-28 right-[4%] size-18 rotate-12 max-md:top-17 max-md:size-10" },
  { art: "key", at: "top-64 left-[14%] size-14 rotate-45", wide: true },
  { art: "coin", at: "top-56 right-[17%] size-14 -rotate-6", wide: true },
  { art: "rabbit", at: "top-[27rem] -left-2 size-24 rotate-6" },
  { art: "dpad", at: "top-[25rem] right-[2%] size-18 rotate-[20deg]", wide: true },
  { art: "tag", at: "top-[36rem] left-[38%] size-14 -rotate-12", wide: true },
  { art: "controller", at: "top-[39rem] right-[26%] size-16 rotate-12", wide: true },
  { art: "key", at: "top-[46rem] right-[1%] size-16 -rotate-[30deg]" },
  { art: "coin", at: "top-[45rem] left-[2%] size-16 rotate-12", wide: true },
  { art: "gift", at: "top-[51rem] left-[24%] size-14 -rotate-6", wide: true },
  { art: "rabbit", at: "top-[56rem] right-[8%] size-18 -rotate-6", wide: true },
];
/** The scatter repeats down a long list; the page clips what it doesn't need. */
const REPEATS = ["top-0", "top-[62rem]", "top-[124rem]", "top-[186rem]", "top-[248rem]"];

/** The ones that fit beside a page's column. */
const EDGE = /(^| )(-left-2|(left|right)-\[[1-4]%\])/;

/** Background drawings: never clickable, never read out, always behind everything. `edges`: only beside the page. */
export function Doodles({ edges = false }: { edges?: boolean }) {
  return (
    <div className={cn("doodles pointer-events-none absolute inset-0 -z-10 overflow-hidden", edges && "max-xl:hidden")} aria-hidden>
      {REPEATS.map((top) => (
        <div key={top} className={cn("absolute inset-x-0 h-[62rem]", top)}>
          {SPOTS.filter((s) => !edges || EDGE.test(s.at)).map((s) => (
            <svg key={s.at} viewBox="0 0 64 64" className={cn("absolute", s.at, s.wide && "max-md:hidden")} fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" focusable="false">
              {ART[s.art]}
            </svg>
          ))}
        </div>
      ))}
    </div>
  );
}
