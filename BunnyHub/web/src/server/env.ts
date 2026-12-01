import "server-only";
import { z } from "zod";

/**
 * The website's secrets and settings (section 11.2). Server-only: these are plain process.env names, never
 * NEXT_PUBLIC_*, and this module can't be imported by browser code. Config is reported by name only.
 */
const key = z.string().refine((v) => /^[A-Za-z0-9+/_-]+={0,2}$/.test(v) && Buffer.from(v, "base64").length >= 32, {
  message: "must be base64 of at least 32 random bytes",
});

const schema = z.object({
  BOT_API_URL: z.url({ protocol: /^https?$/ }).refine((v) => !v.endsWith("/"), { message: "must have no trailing slash" }),
  BOT_API_KEY: key,
  BOT_API_KEY_ID: z.enum(["1", "2"]),
  BOT_INVITE_URL: z.url({ protocol: /^https$/ }).optional(),
  SUPPORT_URL: z.url({ protocol: /^https$/ }).optional(),
  VOTE_URL: z.url({ protocol: /^https$/ }).optional(),
});

export type ServerEnv = {
  botApiUrl: string;
  botApiKey: Buffer;
  botApiKeyId: string;
  inviteUrl: string | null;
  supportUrl: string | null;
  voteUrl: string | null;
};

let cached: ServerEnv | null = null;

export function serverEnv(env: Record<string, string | undefined> = process.env): ServerEnv {
  if (cached && env === process.env) return cached;
  const exposed = Object.keys(env).filter((k) => k.startsWith("NEXT_PUBLIC_"));
  if (exposed.length) throw new Error(`NEXT_PUBLIC_ variables are not allowed (section 8.1): ${exposed.join(", ")}`);
  const parsed = schema.safeParse(env);
  if (!parsed.success) {
    const names = [...new Set(parsed.error.issues.map((i) => String(i.path[0])))];
    throw new Error(`Website config is invalid: ${names.join(", ")}`);
  }
  const e = parsed.data;
  const out: ServerEnv = {
    botApiUrl: e.BOT_API_URL,
    botApiKey: Buffer.from(e.BOT_API_KEY, "base64"),
    botApiKeyId: e.BOT_API_KEY_ID,
    inviteUrl: e.BOT_INVITE_URL ?? null,
    supportUrl: e.SUPPORT_URL ?? null,
    voteUrl: e.VOTE_URL ?? null,
  };
  if (env === process.env) cached = out;
  return out;
}
