import { readFileSync } from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import type { z } from "zod";
import * as S from "@/server/bot-api/schemas";
import { CONTRACT_DIR, fixture, fixtureNames } from "./helpers";

/** Every v1 fixture and the schema the website reads it with. A new fixture fails until it is listed here. */
const SCHEMAS: Record<string, z.ZodType | null> = {
  "auth-exchange.json": S.Exchange,
  "error-bad-details-id.json": S.ApiError,
  "error-bad-request.json": S.ApiError,
  "error-conflict.json": S.ApiError,
  "error-discord-partial.json": S.ApiError,
  "error-forbidden.json": S.ApiError,
  "error-no-session.json": S.ApiError,
  "error-not-found.json": S.ApiError,
  "error-rate-limited.json": S.ApiError,
  "error-reauth.json": S.ApiError,
  "error-refused.json": S.ApiError,
  "error-still-saving.json": S.ApiError,
  "error-unavailable.json": S.ApiError,
  "error-writes-off.json": S.ApiError,
  "error-alerts-conflict.json": S.ApiError,
  "error-alerts-refused.json": S.ApiError,
  "guild.json": S.Guild,
  "guilds.json": S.GuildList,
  "health.json": S.Health,
  "me-alerts-off.json": S.Alerts,
  "me-alerts-pending.json": S.Alerts,
  "me-alerts-test.json": S.Message,
  "me-alerts-turned-off.json": S.AlertsOff,
  "me-alerts-write.json": S.AlertsWrite,
  "me-alerts.json": S.Alerts,
  "me-data-deleted.json": S.MeDataDeleted,
  "me-data.json": S.MeData,
  "me-export.json": S.MeExport,
  "public-commands.json": S.Commands,
  "public-console.json": S.Console,
  "public-deals.json": S.DealList,
  "public-free-epic.json": S.FreeList,
  "public-free.json": S.FreeList,
  "public-free-page.json": S.FreePage,
  "public-free-page-ended.json": S.FreePage,
  "public-game.json": S.GameDetails,
  "public-stats.json": S.Stats,
  "session.json": S.Session,
  "write-result.json": S.WriteResult,
  // Not responses: the signing vector (test/signing.test.ts), the media hosts (src/lib/media.ts), the version.
  "signing-vector.json": null,
  "media-hosts.json": null,
  "version.json": null,
};

describe("contract v2", () => {
  it("the website was built for the bot's contract version", () => {
    const version = fixture("version.json") as { version: number };
    expect(version.version).toBe(S.CONTRACT_VERSION);
  });

  it("knows every fixture in contract/", () => {
    expect(fixtureNames()).toEqual(Object.keys(SCHEMAS).sort());
  });

  for (const [name, schema] of Object.entries(SCHEMAS)) {
    if (!schema) continue;
    it(`parses ${name}`, () => {
      const r = schema.safeParse(fixture(name));
      expect(r.success, r.success ? "" : JSON.stringify(r.error.issues.slice(0, 3))).toBe(true);
    });
  }

  it("keeps src/contract in step with contract/ (npm run contract:sync)", () => {
    for (const name of ["media-hosts.json", "version.json"]) {
      const theirs = readFileSync(path.join(CONTRACT_DIR, name), "utf8").replace(/\r\n/g, "\n");
      const ours = readFileSync(path.resolve(__dirname, "..", "src", "contract", name), "utf8").replace(/\r\n/g, "\n");
      expect(ours, name).toBe(theirs);
    }
  });
});

describe("hostile responses are refused, never half-parsed", () => {
  const free = () => structuredClone(fixture("public-free.json")) as { games: Record<string, unknown>[] } & Record<string, unknown>;

  it.each([
    ["a javascript: claim link", (f: ReturnType<typeof free>) => { f.games[0]!.claimUrl = "javascript:alert(1)"; }],
    ["an http image", (f: ReturnType<typeof free>) => { f.games[0]!.image = "http://cdn1.epicgames.com/x.jpg"; }],
    ["a data: image", (f: ReturnType<typeof free>) => { f.games[0]!.image = "data:image/png;base64,AAAA"; }],
    ["a missing field", (f: ReturnType<typeof free>) => { delete f.games[0]!.title; }],
    ["an extra field", (f: ReturnType<typeof free>) => { f.games[0]!.reviewMessageId = "1"; }],
    ["a wrong type", (f: ReturnType<typeof free>) => { f.loading = "false"; }],
    ["a bad detailsId", (f: ReturnType<typeof free>) => { f.games[0]!.detailsId = "../../etc"; }],
    ["a bad date", (f: ReturnType<typeof free>) => { f.games[0]!.endsAt = "soon"; }],
    ["a malformed page ID", (f: ReturnType<typeof free>) => { f.games[0]!.publicId = "../games/x"; }],
    ["an unknown mature level", (f: ReturnType<typeof free>) => { f.games[0]!.mature = { level: "teen" }; }],
  ])("rejects %s", (_name, change) => {
    const f = free();
    change(f);
    expect(S.FreeList.safeParse(f).success).toBe(false);
  });

  it("reads an access kind it doesn't know (the set is open)", () => {
    const f = free();
    f.games[0]!.access = { kind: "rental", service: null, until: null };
    expect(S.FreeList.safeParse(f).success).toBe(true);
  });

  it("rejects an ended page whose slug could leave the page", () => {
    const p = structuredClone(fixture("public-free-page-ended.json")) as Record<string, unknown>;
    p.slug = "../../admin";
    expect(S.FreePage.safeParse(p).success).toBe(false);
  });

  it("rejects an unknown error code", () => {
    expect(S.ApiError.safeParse({ error: "oops", message: "x" }).success).toBe(false);
  });

  it("rejects a non-https deal link", () => {
    const d = structuredClone(fixture("public-deals.json")) as { deals: Record<string, unknown>[] };
    d.deals[0]!.url = "javascript:void(0)";
    expect(S.DealList.safeParse(d).success).toBe(false);
  });
});
