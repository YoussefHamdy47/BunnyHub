import { describe, expect, it } from "vitest";
import { BotApiClient, neverSent, shouldRetry, type Transport } from "@/server/bot-api/client";
import { Session, Stats } from "@/server/bot-api/schemas";
import { canonical, signature } from "@/server/bot-api/sign";
import { fixture } from "./helpers";

const KEY = Buffer.alloc(32, 7);
type Sent = { url: string; headers: Record<string, string>; body?: string; method?: string };

function fake(answers: (() => Response | Promise<Response>)[]) {
  const sent: Sent[] = [];
  const transport: Transport = async (url, init) => {
    sent.push({ url, headers: init.headers as Record<string, string>, body: init.body as string | undefined, method: init.method });
    const next = answers.shift();
    if (!next) throw new Error("no more answers");
    return next();
  };
  return { sent, client: new BotApiClient({ baseUrl: "http://bot:8081", key: KEY, keyId: "1", transport }) };
}

const json = (status: number, body: unknown) => () =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const failed = (code: string) => (): Response => {
  throw new TypeError("fetch failed", { cause: Object.assign(new Error(code), { code }) });
};
const refused = failed("ECONNREFUSED");
const timedOut = (): Response => {
  throw new DOMException("timed out", "TimeoutError");
};
const noCause = (): Response => {
  throw new Error("no cause");
};
const cutOff = () =>
  new Response(
    new ReadableStream({
      start(c) {
        c.enqueue(new TextEncoder().encode("{"));
        c.error(new Error("terminated"));
      },
    }),
    { status: 200 },
  );
const write = { method: "PUT" as const, path: "/guilds/100000000000000001/role-picker", body: { v: "x" }, schema: null };

describe("the Bot API client", () => {
  it("signs each request so the bot's check passes", async () => {
    const { client, sent } = fake([json(200, fixture("public-stats.json"))]);
    const r = await client.call({ path: "/public/stats", schema: Stats });
    expect(r.ok).toBe(true);
    const h = sent[0]!.headers;
    expect(sent[0]!.url).toBe("http://bot:8081/internal/v1/public/stats");
    const text = canonical(Number(h["X-Bunny-Time"]), h["X-Bunny-Nonce"]!, "GET", "/internal/v1/public/stats", "", null);
    expect(h["X-Bunny-Signature"]).toBe(signature(KEY, text));
    expect(h["X-Request-Id"]).toMatch(/^[A-Za-z0-9_-]{8,64}$/);
  });

  it("retries once, signed afresh, when the bot can't be reached", async () => {
    const { client, sent } = fake([refused, json(200, fixture("public-stats.json"))]);
    const r = await client.call({ path: "/public/stats", schema: Stats });
    expect(r.ok).toBe(true);
    expect(sent).toHaveLength(2);
    expect(sent[1]!.headers["X-Bunny-Nonce"]).not.toBe(sent[0]!.headers["X-Bunny-Nonce"]);
    expect(sent[1]!.headers["X-Bunny-Signature"]).not.toBe(sent[0]!.headers["X-Bunny-Signature"]);
    expect(sent[1]!.headers["X-Request-Id"]).toBe(sent[0]!.headers["X-Request-Id"]);
  });

  it("retries a bare 401 and a 503 busy or unavailable once, then gives up", async () => {
    const answers = [
      () => new Response("", { status: 401 }),
      json(503, { error: "busy", message: "b" }),
      json(503, fixture("error-unavailable.json")),
    ];
    for (const first of answers) {
      const { client, sent } = fake([first, first]);
      const r = await client.call({ path: "/public/stats", schema: Stats });
      expect(r.ok).toBe(false);
      expect(sent).toHaveLength(2);
    }
  });

  it("retries a write only when the bot certainly didn't run it", async () => {
    for (const first of [refused, failed("ENOTFOUND"), () => new Response("", { status: 401 })]) {
      const { client, sent } = fake([first, () => new Response(null, { status: 204 })]);
      expect((await client.call(write)).ok).toBe(true);
      expect(sent).toHaveLength(2);
      expect(sent[1]!.headers["X-Bunny-Nonce"]).not.toBe(sent[0]!.headers["X-Bunny-Nonce"]);
    }
  });

  it("never resends a write after a dropped connection, a timeout or an unreadable answer", async () => {
    for (const first of [failed("ECONNRESET"), failed("UND_ERR_SOCKET"), failed("EPIPE"), timedOut, cutOff, noCause]) {
      const { client, sent } = fake([first]);
      const r = await client.call(write);
      expect(sent).toHaveLength(1);
      expect(!r.ok && r.failure).toMatchObject({ kind: "unreachable", sent: true });
    }
    for (const first of [json(503, { error: "busy", message: "b" }), json(503, fixture("error-unavailable.json")), () => new Response("<html>", { status: 502 })]) {
      const { client, sent } = fake([first]);
      await client.call(write);
      expect(sent).toHaveLength(1);
    }
  });

  it("retries a read once after a dropped connection or a timeout", async () => {
    for (const first of [failed("ECONNRESET"), timedOut, cutOff]) {
      const { client, sent } = fake([first, first]);
      expect((await client.call({ path: "/public/stats", schema: Stats })).ok).toBe(false);
      expect(sent).toHaveLength(2);
    }
  });

  it("counts several refused addresses as unsent only when all were refused", () => {
    const many = (...codes: string[]) => new TypeError("fetch failed", { cause: { errors: codes.map((code) => ({ code })) } });
    expect(neverSent(many("ECONNREFUSED", "ECONNREFUSED"))).toBe(true);
    expect(neverSent(many("ECONNREFUSED", "ECONNRESET"))).toBe(false);
    expect(neverSent(many())).toBe(false);
  });

  it("never resends a write that is still saving", async () => {
    const { client, sent } = fake([json(503, fixture("error-still-saving.json"))]);
    const r = await client.call({ method: "PUT", path: "/guilds/100000000000000001/free-games/console", body: { v: "x" }, schema: null });
    expect(sent).toHaveLength(1);
    expect(!r.ok && r.failure.kind === "api" && r.failure.error.error).toBe("still_saving");
  });

  it("doesn't retry a write Discord broke off partway, or the writes kill switch", async () => {
    for (const answer of [json(503, fixture("error-discord-partial.json")), json(503, fixture("error-writes-off.json"))]) {
      const { client, sent } = fake([answer]);
      await client.call({ method: "POST", path: "/guilds/100000000000000001/setup-everything", body: { v: "x" }, schema: null });
      expect(sent).toHaveLength(1);
    }
  });

  it("treats a response that isn't contract v1 as an error", async () => {
    const { client } = fake([json(200, { servers: "many" })]);
    const r = await client.call({ path: "/public/stats", schema: Stats });
    expect(!r.ok && r.failure.kind).toBe("bad_response");
  });

  it("sends JSON bodies and accepts 204", async () => {
    const { client, sent } = fake([() => new Response(null, { status: 204 })]);
    const r = await client.call({ method: "POST", path: "/stats", body: { rows: [] }, schema: null });
    expect(r).toEqual({ ok: true, status: 204, data: undefined });
    expect(sent[0]!.body).toBe(JSON.stringify({ rows: [] }));
    expect(sent[0]!.headers["Content-Type"]).toBe("application/json");
  });

  it("forwards the session token only in its signed header", async () => {
    const token = "A".repeat(43);
    const { client, sent } = fake([json(200, fixture("session.json"))]);
    const r = await client.call({ path: "/session", session: token, schema: Session });
    expect(r.ok).toBe(true);
    expect(sent[0]!.headers["X-Bunny-Session"]).toBe(token);
    expect(sent[0]!.url).not.toContain(token);
  });

  it("retries reads but not writes on a 503 discord_unavailable", () => {
    const f = { kind: "api" as const, status: 503, error: { error: "discord_unavailable" as const, message: "m" } };
    expect(shouldRetry("GET", f)).toBe(true);
    expect(shouldRetry("PUT", f)).toBe(false);
    expect(shouldRetry("GET", { kind: "api", status: 404, error: { error: "not_found", message: "m" } })).toBe(false);
  });
});
