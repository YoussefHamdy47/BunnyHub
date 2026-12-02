import { RABBIT_RUN } from "@/lib/rabbit-run";
import { cn } from "@/lib/utils";

/** Our loading animation: the logo's rabbit running inside two turning rings. Drawn here, so it needs no download. */
export function Bunny({ className }: { className?: string }) {
  return (
    <span className={cn("bunny", className)} aria-hidden>
      <svg viewBox="0 0 100 100" className="bunny-ring">
        <circle cx="50" cy="50" r="48" pathLength="100" />
      </svg>
      <svg viewBox="0 0 100 100" className="bunny-ring bunny-ring-2">
        <circle cx="50" cy="50" r="43.5" pathLength="100" />
      </svg>
      <svg viewBox="-35 -12 460 460" className="bunny-disc">
        <path d="M-100 304H500" className="bunny-ground" />
        {/* The frames stand side by side and the strip moves one frame at a time. */}
        <g className="bunny-strip">
          {RABBIT_RUN.map(([far, near], i) => (
            <g key={i} transform={`translate(${i * 600} 0)`}>
              <path d={far} className="bunny-far" />
              <path d={near} className="bunny-near" />
            </g>
          ))}
        </g>
      </svg>
    </span>
  );
}
