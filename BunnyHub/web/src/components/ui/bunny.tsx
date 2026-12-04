import { useId } from "react";
import { faceOf } from "@/lib/rabbit-face";
import { RABBIT_RUN } from "@/lib/rabbit-run";
import { cn } from "@/lib/utils";

/** Each frame's face, found once: where the eye, nose and ears are as the head moves through the run. */
const FRAMES = RABBIT_RUN.map(([far, near]) => ({ far, near, face: faceOf(near) }));

/**
 * Our loading animation: the logo's rabbit running inside two turning rings. Drawn here, so it needs no download.
 * On top of the run the rabbit blinks, flicks its ears now and then and twitches its nose, so the head looks alive.
 */
export function Bunny({ className }: { className?: string }) {
  const id = useId().replace(/[^a-zA-Z0-9_-]/g, "");
  return (
    <span className={cn("bunny", className)} aria-hidden>
      <svg viewBox="0 0 100 100" className="bunny-ring">
        <circle cx="50" cy="50" r="48" pathLength="100" />
      </svg>
      <svg viewBox="0 0 100 100" className="bunny-ring bunny-ring-2">
        <circle cx="50" cy="50" r="43.5" pathLength="100" />
      </svg>
      <svg viewBox="-35 -12 460 460" className="bunny-disc">
        <defs>
          {FRAMES.map(({ face }, i) =>
            face ? (
              <g key={i}>
                <clipPath id={`${id}-ears-${i}`}>
                  <path d={face.ears.clip} />
                </clipPath>
                <clipPath id={`${id}-body-${i}`}>
                  <path d={`M-100 -100H600V600H-100Z${face.ears.hole}`} clipRule="evenodd" />
                </clipPath>
              </g>
            ) : null,
          )}
        </defs>
        <path d="M-100 304H500" className="bunny-ground" />
        {/* The frames stand side by side and the strip moves one frame at a time. */}
        <g className="bunny-strip">
          {FRAMES.map(({ far, near, face }, i) => (
            <g key={i} transform={`translate(${i * 600} 0)`}>
              <path d={far} className="bunny-far" />
              {face ? (
                <>
                  <path d={near} className="bunny-near" clipPath={`url(#${id}-body-${i})`} />
                  {/* The ears turn about where they meet the head. */}
                  <g transform={`translate(${face.ears.pivot[0]} ${face.ears.pivot[1]})`}>
                    <g className="bunny-ears">
                      <path d={near} className="bunny-near" clipPath={`url(#${id}-ears-${i})`} transform={`translate(${-face.ears.pivot[0]} ${-face.ears.pivot[1]})`} />
                    </g>
                  </g>
                  <g transform={`translate(${face.eye[0]} ${face.eye[1]})`}>
                    <circle r="9" className="bunny-skin" />
                    <g className="bunny-eye">
                      <circle r="8.5" className="bunny-eye-white" />
                      <circle cx="1.8" r="5.6" className="bunny-pupil" />
                      <circle cx="3.4" cy="-2.4" r="1.9" className="bunny-eye-white" />
                    </g>
                  </g>
                  <g transform={`translate(${face.nose[0]} ${face.nose[1]})`}>
                    <ellipse rx="5.5" ry="4.2" className="bunny-nose" />
                  </g>
                </>
              ) : (
                <path d={near} className="bunny-near" />
              )}
            </g>
          ))}
        </g>
      </svg>
    </span>
  );
}
