import { describe, expect, it } from "vitest";
import { contrast, gameTheme, hex, pickColour } from "@/lib/game-colour";

/** RGBA pixels: `n` of each colour. */
const art = (...parts: [number, number, number, number][]) => {
  const out: number[] = [];
  for (const [r, g, b, n] of parts) for (let i = 0; i < n; i++) out.push(r, g, b, 255);
  return out;
};

describe("game colour from art", () => {
  it("keeps the site's colours for art without a clear colour", () => {
    expect(pickColour(art([128, 128, 128, 500], [10, 10, 10, 300], [250, 250, 250, 200]))).toBeNull();
    expect(pickColour([])).toBeNull();
    expect(pickColour([255, 0, 0, 0])).toBeNull(); // transparent only
  });

  it("finds the main vivid colour, not the greys around it", () => {
    const red = pickColour(art([40, 40, 40, 600], [220, 30, 40, 300], [30, 60, 220, 40]))!;
    expect(red.h <= 10 || red.h >= 350).toBe(true);
    const blue = pickColour(art([200, 200, 200, 400], [30, 90, 230, 250]))!;
    expect(blue.h).toBeGreaterThan(200);
    expect(blue.h).toBeLessThan(235);
  });

  it("every hue gives colours with the site's contrast in both themes", () => {
    for (let h = 0; h < 360; h += 7) {
      for (const s of [0.3, 0.6, 1]) {
        const t = gameTheme({ h, s, l: 0.5 });
        for (const v of [...Object.values(t.light), ...Object.values(t.dark)]) expect(v).toMatch(/^#[0-9a-f]{6}$/);
        expect(contrast(t.light["--primary"]!, "#ffffff"), `light button ${h}`).toBeGreaterThanOrEqual(4.5);
        expect(contrast(t.light["--primary-text"]!, "#f3f3f1"), `light text ${h}`).toBeGreaterThanOrEqual(4.5);
        expect(contrast(t.dark["--primary"]!, "#04101f"), `dark button ${h}`).toBeGreaterThanOrEqual(4.5);
        expect(contrast(t.dark["--primary-text"]!, "#0c0c0e"), `dark text ${h}`).toBeGreaterThanOrEqual(4.5);
        expect(contrast(t.dark["--primary-text"]!, "#151518"), `dark text on cards ${h}`).toBeGreaterThanOrEqual(4.5);
      }
    }
  });

  it("writes colours and contrast as CSS and WCAG do", () => {
    expect(hex({ h: 0, s: 1, l: 0.5 })).toBe("#ff0000");
    expect(hex({ h: 120, s: 1, l: 0.25 })).toBe("#008000");
    expect(contrast("#000000", "#ffffff")).toBeCloseTo(21, 5);
    expect(contrast("#777777", "#777777")).toBe(1);
  });
});
