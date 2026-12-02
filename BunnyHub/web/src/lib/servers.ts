/** The My Servers list: permission first (owner, administrator, Manage Server), then name. Display only. */
export type Permission = "owner" | "administrator" | "manage_server";

const RANK: Record<Permission, number> = { owner: 0, administrator: 1, manage_server: 2 };
export const PERMISSION_LABEL: Record<Permission, string> = { owner: "Owner", administrator: "Administrator", manage_server: "Manage Server" };

export function sortServers<T extends { id: string; name: string; permission: Permission }>(servers: readonly T[]): T[] {
  return [...servers].sort(
    (a, b) => RANK[a.permission] - RANK[b.permission] || a.name.localeCompare(b.name, "en", { sensitivity: "base", numeric: true }) || a.id.localeCompare(b.id),
  );
}

/** A Discord icon at twice the size it is shown. */
export function sizedIcon(url: string, size: 128 | 256): string {
  const u = new URL(url);
  u.searchParams.set("size", String(size));
  return u.toString();
}

/**
 * The hue and saturation of a small RGBA picture, for a card's tint. Colourful pixels count most, see-through ones not
 * at all; a grey icon gives a low saturation, so its card stays grey.
 */
export function tintOf(rgba: Uint8ClampedArray | number[]): { h: number; s: number } | null {
  let x = 0;
  let y = 0;
  let weight = 0;
  let colour = 0;
  for (let i = 0; i + 3 < rgba.length; i += 4) {
    const alpha = rgba[i + 3]! / 255;
    if (alpha < 0.2) continue;
    const r = rgba[i]! / 255;
    const g = rgba[i + 1]! / 255;
    const b = rgba[i + 2]! / 255;
    const max = Math.max(r, g, b);
    const chroma = max - Math.min(r, g, b);
    weight += alpha;
    if (chroma === 0) continue;
    const hue = ((max === r ? ((g - b) / chroma + 6) % 6 : max === g ? (b - r) / chroma + 2 : (r - g) / chroma + 4) * Math.PI) / 3;
    const w = alpha * chroma * chroma;
    x += Math.cos(hue) * w;
    y += Math.sin(hue) * w;
    colour += alpha * chroma;
  }
  if (weight === 0) return null;
  const h = Math.round(((Math.atan2(y, x) * 180) / Math.PI + 360) % 360);
  // Average colourfulness, lifted so ordinary logos read as their colour.
  const s = Math.round(Math.min(0.78, (colour / weight) * 2.2) * 100);
  return { h, s: s < 8 ? 0 : s };
}

/** From this many servers on, My Servers has a search. */
export const SEARCH_FROM = 9;
const plain = (s: string) => s.normalize("NFKD").replace(/\p{M}/gu, "").toLowerCase();

export function findServers<T extends { name: string }>(servers: T[], query: string): T[] {
  const q = plain(query.trim());
  return q ? servers.filter((s) => plain(s.name).includes(q)) : servers;
}
