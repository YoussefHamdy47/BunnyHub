/**
 * Where the face is in one frame of the rabbit's run, read from the frame's own outline: the eye is the small hole in
 * the head, the nose is the front of the head beside it. The loading animation draws an eye that blinks, a nose and
 * ears that move on top of these points, so they follow the head through every frame.
 */
export type Face = { eye: [number, number]; nose: [number, number]; ears: { clip: string; hole: string; pivot: [number, number] } };

/** The outline's points, one list per closed shape ("M x y" then relative "l dx dy" steps, "z" to close). */
export function shapes(d: string): [number, number][][] {
  const out: [number, number][][] = [];
  let cur: [number, number][] = [];
  let x = 0, y = 0;
  for (const m of d.matchAll(/([Mlz])([^Mlz]*)/g)) {
    const n = (m[2] ?? "").trim().split(/[\s,]+|(?=-)/).filter(Boolean).map(Number);
    if (m[1] === "M") {
      if (cur.length) out.push(cur);
      [x, y] = [n[0]!, n[1]!];
      cur = [[x, y]];
      for (let i = 2; i + 1 < n.length; i += 2) cur.push([(x += n[i]!), (y += n[i + 1]!)]);
    } else if (m[1] === "l") {
      for (let i = 0; i + 1 < n.length; i += 2) cur.push([(x += n[i]!), (y += n[i + 1]!)]);
    } else if (cur.length) {
      out.push(cur);
      cur = [];
    }
  }
  if (cur.length) out.push(cur);
  return out;
}

const box = (pts: [number, number][]) => {
  const xs = pts.map((p) => p[0]), ys = pts.map((p) => p[1]);
  return { x0: Math.min(...xs), x1: Math.max(...xs), y0: Math.min(...ys), y1: Math.max(...ys) };
};

/** The face of a frame; null when the outline has no eye hole. */
export function faceOf(near: string): Face | null {
  const all = shapes(near);
  const holes = all.map(box).filter((b) => b.x1 - b.x0 < 30 && b.y1 - b.y0 < 30);
  // The eye is the highest of the small holes; the others are gaps between the legs.
  const hole = holes.sort((a, b) => a.y0 - b.y0)[0];
  if (!hole) return null;
  const eye: [number, number] = [(hole.x0 + hole.x1) / 2, (hole.y0 + hole.y1) / 2];
  // The nose: the front-most point of the body near the eye's height.
  const body = all.reduce((a, b) => (b.length > a.length ? b : a), [] as [number, number][]);
  const front = body.filter(([px, py]) => px > eye[0] && Math.abs(py - eye[1] - 10) < 18).sort((a, b) => b[0] - a[0])[0] ?? [eye[0] + 25, eye[1] + 10];
  // The ears stand up and back from the eye and turn about where they meet the head. The corner nearest the back is
  // left out, so the top of the back never turns with them.
  const [ex, ey] = eye;
  const shape = (b: number) => `M${ex - 120} ${ey - 130}H${ex + 5}V${ey - b}H${ex - 70}L${ex - 120} ${ey - b - 44}Z`;
  // The hole left in the body is a little smaller than the ears drawn over it, so no seam shows where they meet.
  return { eye, nose: [front[0] - 4, front[1]], ears: { clip: shape(26), hole: shape(32), pivot: [ex - 32, ey - 26] } };
}
