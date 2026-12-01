/**
 * Section 10.1: the visitor's address, for rate limiting only (never stored). Railway's edge sets X-Real-IP.
 * With TRUST_CLOUDFLARE=true, CF-Connecting-IP is used only when X-Real-IP (the connecting address) is one of
 * Cloudflare's published ranges. IPv6 is bucketed by /64. Locally there is no X-Real-IP: everyone is "local".
 */
const CLOUDFLARE_V4 = [
  "173.245.48.0/20", "103.21.244.0/22", "103.22.200.0/22", "103.31.4.0/22", "141.101.64.0/18", "108.162.192.0/18",
  "190.93.240.0/20", "188.114.96.0/20", "197.234.240.0/22", "198.41.128.0/17", "162.158.0.0/15", "104.16.0.0/13",
  "104.24.0.0/14", "172.64.0.0/13", "131.0.72.0/22",
];
const CLOUDFLARE_V6 = ["2400:cb00::/32", "2606:4700::/32", "2803:f800::/32", "2405:b500::/32", "2405:8100::/32", "2a06:98c0::/29", "2c0f:f248::/32"];

function v4(ip: string): number | null {
  const m = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(ip);
  if (!m) return null;
  const parts = m.slice(1).map(Number);
  if (parts.some((p) => p > 255)) return null;
  return ((parts[0]! << 24) >>> 0) + (parts[1]! << 16) + (parts[2]! << 8) + parts[3]!;
}

/** The 8 groups of an IPv6 address, or null. */
function v6(ip: string): number[] | null {
  if (!/^[0-9a-f:]+$/i.test(ip) || !ip.includes(":")) return null;
  const halves = ip.split("::");
  if (halves.length > 2) return null;
  const head = halves[0] ? halves[0].split(":") : [];
  const tail = halves.length === 2 && halves[1] ? halves[1].split(":") : [];
  const missing = 8 - head.length - tail.length;
  if (halves.length === 1 ? missing !== 0 : missing < 0) return null;
  const groups = [...head, ...Array<string>(halves.length === 2 ? missing : 0).fill("0"), ...tail];
  if (groups.some((g) => !/^[0-9a-f]{1,4}$/i.test(g))) return null;
  return groups.map((g) => parseInt(g, 16));
}

function inV4(ip: number, cidr: string): boolean {
  const [base, bits] = cidr.split("/");
  const b = v4(base!);
  const n = Number(bits);
  if (b === null) return false;
  const mask = n === 0 ? 0 : (~0 << (32 - n)) >>> 0;
  return ((ip & mask) >>> 0) === ((b & mask) >>> 0);
}

function inV6(ip: number[], cidr: string): boolean {
  const [base, bits] = cidr.split("/");
  const b = v6(base!);
  if (!b) return false;
  let left = Number(bits);
  for (let i = 0; i < 8 && left > 0; i++, left -= 16) {
    const take = Math.min(16, left);
    const mask = (0xffff << (16 - take)) & 0xffff;
    if ((ip[i]! & mask) !== (b[i]! & mask)) return false;
  }
  return true;
}

export function isCloudflare(ip: string): boolean {
  const a = v4(ip);
  if (a !== null) return CLOUDFLARE_V4.some((c) => inV4(a, c));
  const b = v6(ip);
  return b !== null && CLOUDFLARE_V6.some((c) => inV6(b, c));
}

/** The rate-limit key for an address: IPv4 as is, IPv6 by its /64. */
export function bucketKey(ip: string): string | null {
  if (v4(ip) !== null) return ip;
  const g = v6(ip);
  if (!g) return null;
  return g.slice(0, 4).map((x) => x.toString(16)).join(":") + "::/64";
}

export function clientKey(headers: Headers, trustCloudflare: boolean): string {
  const real = headers.get("x-real-ip")?.trim();
  if (!real) return "local";
  if (trustCloudflare && isCloudflare(real)) {
    const cf = headers.get("cf-connecting-ip")?.trim();
    const key = cf ? bucketKey(cf) : null;
    if (key) return key;
  }
  return bucketKey(real) ?? "unknown";
}
