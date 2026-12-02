// Draws the loading rabbit: the logo's head on a body that runs, traced into src/lib/rabbit-run.ts.
//   node scripts/rabbit-run.mjs                   writes the frames
//   node scripts/rabbit-run.mjs sheet out.png     all frames side by side
//   node scripts/rabbit-run.mjs gif out.gif       the run
// The poses are KEYS below: change those to change the run. The image library comes with Next.
import { createRequire } from "node:module";
import fs from "node:fs";
import { fileURLToPath } from "node:url";
const sharp = createRequire(import.meta.url)("sharp");
const NF = 16;
const ICON = new URL("../src/app/icon.png", import.meta.url);
const OUT = new URL("../src/lib/rabbit-run.ts", import.meta.url);
const [mode, file] = process.argv.slice(2);
// the logo's own head and ears, cut out of the logo
const M = 1024, k = M / 800;
const ico = await sharp(fileURLToPath(ICON)).flatten({ background: "#fff" }).resize(M, M, { kernel: "cubic" }).greyscale().raw().toBuffer();
const poly = [[100, 60], [700, 60], [700, 585], [545, 585], [500, 530], [420, 490], [345, 440], [300, 400], [100, 400]];
const inP = (x, y) => { let c = false; for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
  const [a, b] = poly[i], [d, e] = poly[j];
  if ((b > y) !== (e > y) && x < (d - a) * (y - b) / (e - b) + a)
    c = !c;
} return c; };
const px = Buffer.alloc(M * M * 4);
for (let y = 0; y < M; y++)
  for (let x = 0; x < M; x++) {
    const X = x / k, Y = y / k;
    if (Math.hypot(X - 400, Y - 402) < 331 && inP(X, Y)) {
      px[(y * M + x) * 4 + 3] = Math.max(0, Math.min(255, (200 - ico[y * M + x]) * 2.2));
    }
  }
const head = "data:image/png;base64," + (await sharp(px, { raw: { width: M, height: M, channels: 4 } }).png().toBuffer()).toString("base64");
// t, pelvis, chest, arch, head angle, hind toe, hind ankle offset, fore paw
const KEYS = [
  [0, 135, 212, 249, 198, 4, -4, 12, 266, 30, -18, 342, 246],
  [.12, 137, 200, 251, 212, 8, 2, 26, 252, 34, -16, 330, 284],
  [.24, 144, 194, 248, 226, 18, 7, 100, 256, -8, -34, 276, 300],
  [.37, 152, 196, 242, 228, 32, 8, 196, 284, -36, -26, 216, 300],
  [.5, 156, 210, 236, 218, 38, 4, 250, 300, -42, -12, 190, 276],
  [.63, 148, 226, 238, 204, 24, -5, 204, 300, -40, -18, 236, 256],
  [.76, 144, 226, 248, 192, 10, -9, 108, 300, -10, -40, 292, 246],
  [.88, 139, 220, 251, 191, 4, -8, 40, 286, 18, -34, 334, 242]
];
const n = KEYS.length;
function pose(t) {
  t = ((t % 1) + 1) % 1;
  let i = n - 1;
  for (let j = 0; j < n; j++)
    if (KEYS[j][0] <= t)
      i = j;
  const g = o => { const idx = i + o, m = ((idx % n) + n) % n; return [KEYS[m][0] + Math.floor(idx / n), KEYS[m]]; };
  const [t0, p0] = g(-1), [t1, p1] = g(0), [t2, p2] = g(1), [t3, p3] = g(2);
  const h = t2 - t1, u = (t - t1) / h;
  return p1.map((_, c) => { const m1 = (p2[c] - p0[c]) / (t2 - t0) * h, m2 = (p3[c] - p1[c]) / (t3 - t1) * h, u2 = u * u, u3 = u2 * u; return (2 * u3 - 3 * u2 + 1) * p1[c] + (u3 - 2 * u2 + u) * m1 + (-2 * u3 + 3 * u2) * p2[c] + (u3 - u2) * m2; });
}
const f = v => v.toFixed(1);
function cap(x1, y1, r1, x2, y2, r2) {
  const d = Math.hypot(x2 - x1, y2 - y1) || 1e-3;
  if (d <= Math.abs(r1 - r2))
    return `M${f(x1 - r1)} ${f(y1)}a${r1} ${r1} 0 1 0 ${2 * r1} 0a${r1} ${r1} 0 1 0 ${-2 * r1} 0Z`;
  const a = Math.atan2(y2 - y1, x2 - x1), b = Math.acos((r1 - r2) / d);
  const p = (x, y, r, q) => `${f(x + r * Math.cos(q))} ${f(y + r * Math.sin(q))}`;
  return `M${p(x1, y1, r1, a + b)}A${r1} ${r1} 0 ${b < Math.PI / 2 ? 1 : 1} 1 ${p(x1, y1, r1, a - b)}L${p(x2, y2, r2, a - b)}A${r2} ${r2} 0 0 1 ${p(x2, y2, r2, a + b)}Z`;
}
function ik(ax, ay, bx, by, l1, l2, s) { let d = Math.hypot(bx - ax, by - ay); const D = Math.min(d, l1 + l2 - 1); const a = Math.atan2(by - ay, bx - ax); const c = Math.max(-1, Math.min(1, (l1 * l1 + D * D - l2 * l2) / (2 * l1 * D))); const q = a + s * Math.acos(c); const kx = ax + l1 * Math.cos(q), ky = ay + l1 * Math.sin(q); const e = Math.atan2(by - ky, bx - kx); return [kx, ky, kx + l2 * Math.cos(e), ky + l2 * Math.sin(e)]; }
const hind = (b, q) => {
  const hx = b[1] + 2, hy = b[2] + 8;
  const tx = q[7], ty = q[8] - 7;
  const [kx, ky, ax, ay] = ik(hx, hy, tx + q[9], ty + q[10], 50, 50, -1);
  const l = Math.hypot(tx - ax, ty - ay) || 1, fx = ax + (tx - ax) / l * Math.min(l, 52), fy = ay + (ty - ay) / l * Math.min(l, 52);
  return [cap(hx, hy, 36, kx, ky, 19), cap(kx, ky, 19, ax, ay, 10), cap(ax, ay, 10, fx, fy, 8)];
};
const fore = (b, q) => { const sx = b[3] + 4, sy = b[4] + 12; const [kx, ky, ax, ay] = ik(sx, sy, q[11], q[12] - 7, 44, 50, 1); return [cap(sx, sy, 23, kx, ky, 12), cap(kx, ky, 12, ax, ay, 8), cap(ax, ay, 8, ax + 9, ay + 2, 7)]; };
function frame(t) {
  const b = pose(t), far = pose(t - .07);
  const [, Px, Py, Cx, Cy, A, H] = b;
  let body = "";
  const mx = (Px + Cx) / 2, my = (Py + Cy) / 2 - A * 1.6;
  for (let i = 0; i <= 24; i++) {
    const u = i / 24, x = (1 - u) ** 2 * Px + 2 * u * (1 - u) * mx + u * u * Cx, y = (1 - u) ** 2 * Py + 2 * u * (1 - u) * my + u * u * Cy, r = 46 * (1 - u) + 37 * u - 3 * Math.sin(Math.PI * u);
    body += `<circle cx="${f(x)}" cy="${f(y)}" r="${f(r)}"/>`;
  }
  const hx = Cx + 46, hy = Cy - 42, sc = .31;
  const tail = `<circle cx="${f(Px - 46)}" cy="${f(Py - 22)}" r="15"/>`;
  const out = (ps) => ps.map(p => `<path d="${p}" fill="#fff" stroke="#fff" stroke-width="9"/>`).join("") + ps.map(p => `<path d="${p}"/>`).join("");
  const H1 = hind(b, b), F1 = fore(b, b);
  const near = `${tail}${body}<path d="${cap(Cx + 4, Cy - 4, 36, hx + 8, hy + 2, 27) + cap(Cx - 22, Cy - 10, 27, hx, hy - 4, 24)}"/>${out(F1)}<circle cx="${f(Cx - 2)}" cy="${f(Cy - 4)}" r="33"/>${out(H1)}<circle cx="${f(Px - 2)}" cy="${f(Py - 3)}" r="40"/><g transform="translate(${f(hx)} ${f(hy)}) rotate(${f(H)}) scale(${sc}) translate(-420 -470)"><image href="${head}" width="800" height="800"/><circle cx="508" cy="425" r="24" fill="#fff"/></g>`;
  const farS = [...hind(far, far), ...fore(far, far)].map(p => `<path d="${p}"/>`).join("");
  return { near, far: `<g transform="translate(9 -4)">${farS}</g>` };
}
const svg = (inner, bg = "#fff") => `<svg xmlns="http://www.w3.org/2000/svg" width="400" height="400" viewBox="0 0 400 400"><rect width="400" height="400" fill="${bg}"/>${inner}</svg>`;
if (mode === "sheet") {
  const c = [];
  for (let i = 0; i < NF; i++) {
    const r = frame(i / NF);
    c.push({ input: await sharp(Buffer.from(svg(`<g fill="#1c5fae">${r.far}</g><g fill="#003a85">${r.near}</g><path d="M0 302H400" stroke="#aaa"/>`))).resize(330).png().toBuffer(), left: i % 4 * 330, top: (i / 4 | 0) * 250 });
  }
  for (const x of c)
    x.input = await sharp(x.input).extract({ left: 0, top: 30, width: 330, height: 225 }).toBuffer();
  await sharp({ create: { width: 1320, height: 1000, channels: 3, background: "#fff" } }).composite(c).png().toFile(file);
}
if (!mode) {
  async function trace(inner) {
    const K = 3, N = 400 * K;
    const data = await sharp(Buffer.from(svg(inner)), { density: 72 * K }).resize(N, N).greyscale().blur(1.5).raw().toBuffer();
    const g = (x, y) => data[y * N + x], T = 128, next = new Map(), L = (a, b) => (T - a) / (b - a);
    for (let y = 0; y < N - 1; y++)
      for (let x = 0; x < N - 1; x++) {
        const a = g(x, y), b = g(x + 1, y), c = g(x + 1, y + 1), d = g(x, y + 1);
        const k = (a < T) | ((b < T) << 1) | ((c < T) << 2) | ((d < T) << 3);
        if (!k || k === 15)
          continue;
        const t = "h" + x + "," + y, o = "h" + x + "," + (y + 1), l = "v" + x + "," + y, r = "v" + (x + 1) + "," + y;
        for (const [p, q] of { 1: [[l, t]], 2: [[t, r]], 3: [[l, r]], 4: [[r, o]], 5: [[l, t], [r, o]], 6: [[t, o]], 7: [[l, o]], 8: [[o, l]], 9: [[o, t]], 10: [[t, r], [o, l]], 11: [[o, r]], 12: [[r, l]], 13: [[r, t]], 14: [[t, l]] }[k])
          next.set(p, q);
      }
    const pt = k => { const [x, y] = k.slice(1).split(",").map(Number); return k[0] === "h" ? [(x + L(g(x, y), g(x + 1, y))) / K, y / K] : [x / K, (y + L(g(x, y), g(x, y + 1))) / K]; };
    const rdp = (p, e) => { if (p.length < 3)
      return p; let m = 0, i = 0; const a = p[0], b = p.at(-1), dx = b[0] - a[0], dy = b[1] - a[1], l = Math.hypot(dx, dy) || 1; for (let j = 1; j < p.length - 1; j++) {
      const d = Math.abs(dx * (a[1] - p[j][1]) - dy * (a[0] - p[j][0])) / l;
      if (d > m) {
        m = d;
        i = j;
      }
    } return m > e ? [...rdp(p.slice(0, i + 1), e).slice(0, -1), ...rdp(p.slice(i), e)] : [a, b]; };
    let out = "";
    while (next.size) {
      let k = next.keys().next().value, p = [];
      while (next.has(k)) {
        p.push(pt(k));
        const n = next.get(k);
        next.delete(k);
        k = n;
      }
      let A = 0;
      p.forEach((q, i) => { const r = p[(i + 1) % p.length]; A += q[0] * r[1] - r[0] * q[1]; });
      if (Math.abs(A) / 2 < 14)
        continue;
      let far = 0;
      p.forEach((q, i) => { if (Math.hypot(q[0] - p[0][0], q[1] - p[0][1]) > Math.hypot(p[far][0] - p[0][0], p[far][1] - p[0][1]))
        far = i; });
      const s = [...rdp(p.slice(0, far + 1), .55).slice(0, -1), ...rdp([...p.slice(far), p[0]], .55).slice(0, -1)].map(q => q.map(Math.round));
      let c = s[0];
      out += "M" + c.join(" ");
      for (const q of s.slice(1)) {
        const d = [q[0] - c[0], q[1] - c[1]];
        if (!d[0] && !d[1])
          continue;
        out += "l" + d[0] + (d[1] < 0 ? "" : " ") + d[1];
        c = q;
      }
      out += "z";
    }
    return out;
  }
  const fr = [];
  for (let i = 0; i < NF; i++) {
    const r = frame(i / NF);
    fr.push([await trace(r.far), await trace(r.near)]);
  }
  fs.writeFileSync(OUT, ["/** The rabbit of the logo running: one bound as drawn frames, each with its far legs and the rest. Generated, not written by hand. */", "export const RABBIT_RUN: readonly (readonly [far: string, near: string])[] = [", ...fr.map((x) => "  " + JSON.stringify(x) + ","), "];", ""].join(String.fromCharCode(10)));
  console.log(fs.statSync(OUT).size);
}
if (mode === "gif") {
  const L = [];
  for (let i = 0; i < NF; i++) {
    const r = frame(i / NF);
    L.push(await sharp(Buffer.from(svg(`<path d="M-200 304H600" stroke="#9db4d3" stroke-width="5" stroke-dasharray="70 40 24 46" stroke-dashoffset="${i * 22.5}"/><g fill="#1c5fae">${r.far}</g><g fill="#003a85">${r.near}</g>`))).png().toBuffer());
  }
  await sharp(L, { join: { animated: true } }).gif({ delay: Array(NF).fill(45), loop: 0 }).toFile(file);
}
