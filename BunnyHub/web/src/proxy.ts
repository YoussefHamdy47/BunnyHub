import { NextResponse, type NextRequest } from "next/server";
import { createHash } from "node:crypto";
import { clientKey } from "./lib/client-ip";
import { decideHost, hostConfig, isOwnFile, methodAllowed, type HostConfig } from "./lib/hosts";
import { RateLimiter, type LimitClass } from "./lib/rate-limit";
import { contentSecurityPolicy, HSTS } from "./lib/security-headers";
import { SESSION_COOKIE, SESSION_TOKEN } from "./lib/session-cookie";

/**
 * Every request (but Next's static files) passes here first:
 * 1. Host routing (section 8.2): public pages only on PUBLIC_URL's host, dashboard routes only on DASHBOARD_URL's,
 *    anything else 404 (REDIRECT_HOSTS get a 308 to PUBLIC_URL).
 * 2. The website's rate limits (section 10.1), per visitor.
 * 3. A fresh CSP nonce and the security headers (section 9.4).
 */
const limiter = new RateLimiter();
let hosts: HostConfig | null = null;

function limitClass(pathname: string): LimitClass[] {
  if (pathname === "/healthz") return [];
  if (pathname.startsWith("/api/")) return ["api"];
  if (pathname === "/auth/callback") return ["auth", "auth-global"];
  if (pathname === "/auth/login") return ["auth"];
  if (pathname.startsWith("/auth/")) return ["dash-write"];
  if (pathname === "/account/alerts/off") return ["alerts-off"];
  // Saves are Server Actions posted to these pages; they also take a dash-write token (server/guild-writes.ts).
  if (/^\/(dashboard|account)(\/|$)/.test(pathname)) return ["dash-read"];
  return ["page"];
}

function tooMany(pathname: string, retryAfter: number): NextResponse {
  const headers = { "Retry-After": String(retryAfter), "Cache-Control": "no-store" };
  if (pathname.startsWith("/api/")) return NextResponse.json({ error: "rate_limited", retryAfter }, { status: 429, headers });
  return new NextResponse(`Too many requests. Try again in ${retryAfter} s.`, {
    status: 429,
    headers: { ...headers, "Content-Type": "text/plain; charset=utf-8" },
  });
}

function notFound(): NextResponse {
  return new NextResponse("Not found", { status: 404, headers: { "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" } });
}

/** Dashboard limits are per session; without one, per visitor. The token itself is never kept, only its hash. */
function sessionKey(request: NextRequest, visitor: string): string {
  const token = request.cookies.get(SESSION_COOKIE)?.value;
  return token && SESSION_TOKEN.test(token) ? createHash("sha256").update(token).digest("base64url") : visitor;
}

export function proxy(request: NextRequest) {
  hosts ??= hostConfig();
  const { pathname, search } = request.nextUrl;
  const decision = decideHost(hosts, request.headers.get("host"), pathname, search);
  if (decision.kind === "not-found") return notFound();
  if (decision.kind === "redirect") return NextResponse.redirect(decision.location, decision.status);

  if (!methodAllowed(request.method, decision.area, pathname)) {
    return new NextResponse("Method not allowed", { status: 405, headers: { Allow: "GET, HEAD", "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" } });
  }
  if (isOwnFile(pathname)) {
    const file = NextResponse.next();
    if (process.env.NODE_ENV === "production") file.headers.set("Strict-Transport-Security", HSTS);
    return file;
  }

  const key = clientKey(request.headers, process.env.TRUST_CLOUDFLARE === "true");
  for (const cls of limitClass(pathname)) {
    const d = limiter.take(cls, cls === "auth-global" ? "all" : cls.startsWith("dash") || cls === "alerts-off" ? sessionKey(request, key) : key);
    if (!d.allowed) return tooMany(pathname, d.retryAfter);
  }

  const nonce = Buffer.from(crypto.getRandomValues(new Uint8Array(16))).toString("base64");
  const area = decision.area === "dashboard" ? "dashboard" : "public";
  const csp = contentSecurityPolicy(nonce, area, process.env.NODE_ENV === "development", hosts.publicUrl.origin);
  const requestHeaders = new Headers(request.headers);
  requestHeaders.set("x-nonce", nonce);
  requestHeaders.set("x-area", area);
  requestHeaders.set("content-security-policy", csp);
  const response = NextResponse.next({ request: { headers: requestHeaders } });
  response.headers.set("Content-Security-Policy", csp);
  if (process.env.NODE_ENV === "production") response.headers.set("Strict-Transport-Security", HSTS);
  if (area === "dashboard") response.headers.set("Cache-Control", "no-store");
  return response;
}

export const config = {
  // Skips Next's own files only. Ours pass too, so nothing that looks like one of them gets around the checks above.
  matcher: ["/((?!_next/static/|_next/image$).*)"],
};
