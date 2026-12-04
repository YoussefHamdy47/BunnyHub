/**
 * A game page's accent colour, taken from its art. Pure functions, so they run in the browser (on a small copy of the
 * art drawn to a canvas) and in tests. The result replaces the site's cobalt on that page only, tuned per theme so
 * text and buttons keep the same contrast as the site's own colours (WCAG AA, 4.5:1).
 */

export type Hsl = { h: number; s: number; l: number };

/** The CSS variables a tinted page overrides, per theme. */
export type GameTheme = { light: Record<string, string>; dark: Record<string, string> };

/** Backgrounds and button text the accent must contrast with (globals.css). */
const LIGHT_BG = "#f3f3f1", LIGHT_ON = "#ffffff", DARK_BG = "#0c0c0e", DARK_SURFACE = "#151518", DARK_ON = "#04101f";
const AA = 4.5;

/**
 * The art's main vivid colour: pixels are grouped by hue and weighted by how vivid they are; greys, near-black and
 * near-white count for nothing. Null when the art has too little colour to pick one (black-and-white art, logos on
 * grey): such a page keeps the site's own colours.
 */
export function pickColour(rgba: ArrayLike<number>): Hsl | null {
  const BINS = 24;
  const weight = new Array<number>(BINS).fill(0), sx = new Array<number>(BINS).fill(0), sy = new Array<number>(BINS).fill(0);
  const sat = new Array<number>(BINS).fill(0);
  let pixels = 0, vivid = 0;
  for (let i = 0; i + 3 < rgba.length; i += 4) {
    if (rgba[i + 3]! < 128) continue;
    pixels++;
    const { h, s, v } = hsv(rgba[i]!, rgba[i + 1]!, rgba[i + 2]!);
    if (s < 0.25 || v < 0.2) continue;
    const w = s * v * v;
    const bin = Math.min(BINS - 1, Math.floor((h / 360) * BINS));
    weight[bin]! += w;
    sx[bin]! += Math.cos((h * Math.PI) / 180) * w;
    sy[bin]! += Math.sin((h * Math.PI) / 180) * w;
    sat[bin]! += s * w;
    vivid += w;
  }
  if (pixels === 0 || vivid / pixels < 0.04) return null;
  // The strongest hue, counting its neighbours so a gradient isn't split between two bins.
  let best = 0, bestScore = -1;
  for (let b = 0; b < BINS; b++) {
    const score = weight[b]! + 0.5 * (weight[(b + BINS - 1) % BINS]! + weight[(b + 1) % BINS]!);
    if (score > bestScore) [best, bestScore] = [b, score];
  }
  const h = ((Math.atan2(sy[best]!, sx[best]!) * 180) / Math.PI + 360) % 360;
  return { h: Math.round(h), s: sat[best]! / weight[best]!, l: 0.5 };
}

/** The page's colours from the art's colour: saturation kept in a calm range, lightness found by contrast. */
export function gameTheme(colour: Hsl): GameTheme {
  const s = Math.min(0.8, Math.max(0.45, colour.s));
  const at = (l: number) => hex({ h: colour.h, s, l });
  // Light theme: white text on the button, accent text on the light background; darken until both read.
  const lightPrimary = find(0.5, -0.01, (l) => contrast(at(l), LIGHT_ON) >= AA);
  const lightText = find(0.45, -0.01, (l) => contrast(at(l), LIGHT_BG) >= AA);
  // Dark theme: dark text on the button, accent text on the dark background and surfaces; lighten until both read.
  const darkPrimary = find(0.55, 0.01, (l) => contrast(at(l), DARK_ON) >= AA + 1);
  const darkText = find(0.62, 0.01, (l) => contrast(at(l), DARK_BG) >= AA && contrast(at(l), DARK_SURFACE) >= AA);
  return {
    light: {
      "--primary": at(lightPrimary),
      "--primary-hover": at(lightPrimary + 0.05),
      "--primary-edge": at(Math.max(0.08, lightPrimary - 0.16)),
      "--primary-text": at(lightText),
      "--ring": at(lightText),
      "--neon": at(Math.min(0.6, lightPrimary + 0.1)),
    },
    dark: {
      "--primary": at(darkPrimary),
      "--primary-hover": at(Math.min(0.9, darkPrimary + 0.05)),
      "--primary-edge": at(Math.max(0.2, darkPrimary - 0.25)),
      "--primary-text": at(darkText),
      "--ring": at(darkText),
      "--neon": at(Math.min(0.85, darkPrimary + 0.04)),
    },
  };
}

/** The first lightness from `start` in `step`s that passes; the last one tried if none does (0.05 to 0.95). */
function find(start: number, step: number, ok: (l: number) => boolean): number {
  let l = start;
  while (l > 0.05 && l < 0.95 && !ok(l)) l += step;
  return Math.round(l * 1000) / 1000;
}

function hsv(r: number, g: number, b: number): { h: number; s: number; v: number } {
  const R = r / 255, G = g / 255, B = b / 255;
  const max = Math.max(R, G, B), min = Math.min(R, G, B), d = max - min;
  let h = 0;
  if (d > 0) h = max === R ? ((G - B) / d) % 6 : max === G ? (B - R) / d + 2 : (R - G) / d + 4;
  return { h: (h * 60 + 360) % 360, s: max === 0 ? 0 : d / max, v: max };
}

/** "#rrggbb" for a colour. */
export function hex({ h, s, l }: Hsl): string {
  const a = s * Math.min(l, 1 - l);
  const f = (n: number) => {
    const k = (n + h / 30) % 12;
    const c = l - a * Math.max(-1, Math.min(k - 3, 9 - k, 1));
    return Math.round(c * 255).toString(16).padStart(2, "0");
  };
  return `#${f(0)}${f(8)}${f(4)}`;
}

/** WCAG contrast ratio of two "#rrggbb" colours. */
export function contrast(a: string, b: string): number {
  const [x, y] = [luminance(a), luminance(b)];
  return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
}

function luminance(c: string): number {
  const v = [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16) / 255).map((u) => (u <= 0.03928 ? u / 12.92 : ((u + 0.055) / 1.055) ** 2.4));
  return 0.2126 * v[0]! + 0.7152 * v[1]! + 0.0722 * v[2]!;
}
