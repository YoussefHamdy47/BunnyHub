import { describe, expect, it } from "vitest";
import { faceOf, shapes } from "@/lib/rabbit-face";
import { RABBIT_RUN } from "@/lib/rabbit-run";

describe("the loading rabbit's face", () => {
  it("reads an outline's shapes from M, l and z", () => {
    expect(shapes("M10 10l5 0l0 5zM1 1l1 1z")).toEqual([
      [[10, 10], [15, 10], [15, 15]],
      [[1, 1], [2, 2]],
    ]);
  });

  it("finds the eye, nose and ears in every frame, the eye high on the head and the nose in front of it", () => {
    for (const [i, [, near]] of RABBIT_RUN.entries()) {
      const f = faceOf(near);
      expect(f, `frame ${i}`).not.toBeNull();
      const all = shapes(near).flat();
      const top = Math.min(...all.map((p) => p[1]));
      const right = Math.max(...all.map((p) => p[0]));
      // The eye sits in the upper part of the rabbit and toward its front; the nose is ahead of the eye, near the front.
      expect(f!.eye[1] - top, `frame ${i} eye height`).toBeLessThan(130);
      expect(right - f!.eye[0], `frame ${i} eye forward`).toBeLessThan(60);
      expect(f!.nose[0], `frame ${i} nose`).toBeGreaterThan(f!.eye[0]);
      expect(f!.ears.pivot[1], `frame ${i} ears above the eye`).toBeLessThan(f!.eye[1]);
    }
  });
});
