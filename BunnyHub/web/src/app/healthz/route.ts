/** The website's own health for Railway's healthcheck (section 8.3). It never calls the bot. */
export const dynamic = "force-dynamic";

export function GET() {
  return Response.json({ ok: true }, { headers: { "Cache-Control": "no-store" } });
}
