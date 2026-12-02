import "server-only";
import { isMediaUrl } from "@/lib/media";

/**
 * The real pixel size of a picture on a media host, so art is only shown as large as it is sharp. Reads at most the
 * first 128 KB, from the contract's media hosts only (never a redirect), and keeps the answer for a day. A picture
 * that can't be measured has no size and is treated as small.
 */
export type Size = { width: number; height: number };
const KEPT_MS = 24 * 60 * 60_000;
const FAILED_MS = 60_000;
const MAX = 1_000;
const MAX_BYTES = 128 * 1024;
const TIMEOUT_MS = 2_500;

type Entry = { size: Size | null; at: number };
const g = globalThis as typeof globalThis & { __bunnySizes?: Map<string, Entry>; __bunnySizing?: Map<string, Promise<Size | null>> };
const known: Map<string, Entry> = (g.__bunnySizes ??= new Map());
const asking: Map<string, Promise<Size | null>> = (g.__bunnySizing ??= new Map());

export async function imageSize(url: string | null | undefined): Promise<Size | null> {
  if (!isMediaUrl(url)) return null;
  const e = known.get(url);
  if (e && Date.now() - e.at < (e.size ? KEPT_MS : FAILED_MS)) return e.size;
  const running = asking.get(url);
  if (running) return running;
  const p = measure(url)
    .catch(() => null)
    .then((size) => {
      known.delete(url);
      known.set(url, { size, at: Date.now() });
      while (known.size > MAX) known.delete(known.keys().next().value!);
      return size;
    })
    .finally(() => asking.delete(url));
  asking.set(url, p);
  return p;
}

async function measure(url: string): Promise<Size | null> {
  const res = await fetch(url, {
    headers: { Range: `bytes=0-${MAX_BYTES - 1}`, Accept: "image/*" },
    redirect: "error",
    cache: "no-store",
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  if (!res.ok || !res.body) return null;
  const reader = res.body.getReader();
  let data = Buffer.alloc(0);
  try {
    while (data.length < MAX_BYTES) {
      const { done, value } = await reader.read();
      if (done) break;
      data = Buffer.concat([data, value]);
      const size = sizeOf(data);
      if (size) return size;
    }
  } finally {
    reader.cancel().catch(() => undefined);
  }
  return sizeOf(data);
}

/** PNG, GIF, WebP and JPEG headers; null when the bytes don't say (yet). */
export function sizeOf(b: Buffer): Size | null {
  if (b.length >= 24 && b.readUInt32BE(0) === 0x89504e47) return { width: b.readUInt32BE(16), height: b.readUInt32BE(20) };
  if (b.length >= 10 && b.toString("latin1", 0, 3) === "GIF") return { width: b.readUInt16LE(6), height: b.readUInt16LE(8) };
  if (b.length >= 30 && b.toString("latin1", 0, 4) === "RIFF" && b.toString("latin1", 8, 12) === "WEBP") {
    const kind = b.toString("latin1", 12, 16);
    if (kind === "VP8X") return { width: b.readUIntLE(24, 3) + 1, height: b.readUIntLE(27, 3) + 1 };
    if (kind === "VP8 ") return { width: b.readUInt16LE(26) & 0x3fff, height: b.readUInt16LE(28) & 0x3fff };
    if (kind === "VP8L") {
      const bits = b.readUInt32LE(21);
      return { width: (bits & 0x3fff) + 1, height: ((bits >>> 14) & 0x3fff) + 1 };
    }
    return null;
  }
  if (b.length >= 4 && b[0] === 0xff && b[1] === 0xd8) {
    let i = 2;
    while (i + 9 < b.length) {
      if (b[i] !== 0xff) return null;
      const marker = b[i + 1]!;
      if (marker === 0xff) {
        i++;
        continue;
      }
      // SOF0 to SOF15, without DHT, JPG and DAC.
      if (marker >= 0xc0 && marker <= 0xcf && marker !== 0xc4 && marker !== 0xc8 && marker !== 0xcc) return { width: b.readUInt16BE(i + 7), height: b.readUInt16BE(i + 5) };
      i += 2 + b.readUInt16BE(i + 2);
    }
  }
  return null;
}
