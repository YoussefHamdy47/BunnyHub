import { isLegalPath, legalListed } from "./legal";

/**
 * Section 8.2: one app, two hostnames. The public site and the dashboard never share routes: a dashboard route on
 * the public host is a 404 and the other way round; any other host is a 404, except REDIRECT_HOSTS (Railway's own
 * domain), which get a 308 to PUBLIC_URL. Hostnames come only from env vars (the domain isn't decided yet).
 */
export type HostConfig = { publicUrl: URL; dashboardUrl: URL; redirectHosts: string[]; legal: boolean };

export type HostDecision =
  | { kind: "serve"; area: "public" | "dashboard" | "any" }
  | { kind: "redirect"; location: string; status: 307 | 308 }
  | { kind: "not-found" };

/** Paths that belong to the dashboard host (section 8.3). */
const DASHBOARD_PATHS = /^\/(auth|dashboard|account)(\/|$)/;
/** Served on any host: the health check (Railway calls it on its own hostname). */
const ANY_HOST_PATHS = new Set(["/healthz"]);
/** Next's own files: served on both hosts (each host's pages need them). */
const FRAMEWORK_PATHS = /^\/(_next\/|icon\.png$|favicon\.ico$|brand\/|flags\/|(theme|sw|offline)\.js$|offline\.(html|css)$)/;
/** Our own files: a page loads many of them, so they take no rate limit and keep their own headers. */
const FILE_PATHS = /^\/(icon\.png|favicon\.ico|(theme|sw|offline)\.js|offline\.(html|css)|(brand|flags)\/[\w./-]+\.(png|webp|svg))$/;

export const isOwnFile = (pathname: string): boolean => FILE_PATHS.test(pathname);

/**
 * Only dashboard paths take anything but reads. Next runs a Server Action posted to any page it would render, its
 * not-found page included, so without this a save could be posted to any path on either host.
 */
export function methodAllowed(method: string, area: "public" | "dashboard" | "any", pathname: string): boolean {
  if (method === "GET" || method === "HEAD") return true;
  return method === "POST" && area === "dashboard" && DASHBOARD_PATHS.test(pathname);
}

function checkedUrl(name: string, value: string | undefined): URL {
  if (!value) throw new Error(`${name} is not set`);
  const url = new URL(value);
  const local = url.hostname === "localhost" || url.hostname === "127.0.0.1";
  if (url.protocol !== "https:" && !(local && url.protocol === "http:")) throw new Error(`${name} must be https (http only for localhost or 127.0.0.1)`);
  if (value.endsWith("/") || url.pathname !== "/" || url.search || url.hash) throw new Error(`${name} must be an origin with no trailing slash`);
  return url;
}

export function hostConfig(env: Record<string, string | undefined> = process.env): HostConfig {
  const publicUrl = checkedUrl("PUBLIC_URL", env.PUBLIC_URL);
  const dashboardUrl = checkedUrl("DASHBOARD_URL", env.DASHBOARD_URL);
  if (publicUrl.host === dashboardUrl.host) throw new Error("PUBLIC_URL and DASHBOARD_URL must be different hosts (section 8.2)");
  const redirectHosts = (env.REDIRECT_HOSTS ?? "").split(",").map((h) => h.trim().toLowerCase()).filter(Boolean);
  return { publicUrl, dashboardUrl, redirectHosts, legal: legalListed(publicUrl.href) };
}

export function decideHost(cfg: HostConfig, hostHeader: string | null, pathname: string, search = ""): HostDecision {
  if (ANY_HOST_PATHS.has(pathname)) return { kind: "serve", area: "any" };
  const host = (hostHeader ?? "").trim().toLowerCase();
  if (host === cfg.publicUrl.host) {
    if (FRAMEWORK_PATHS.test(pathname)) return { kind: "serve", area: "public" };
    if (!cfg.legal && isLegalPath(pathname)) return { kind: "not-found" };
    return DASHBOARD_PATHS.test(pathname) ? { kind: "not-found" } : { kind: "serve", area: "public" };
  }
  if (host === cfg.dashboardUrl.host) {
    if (FRAMEWORK_PATHS.test(pathname)) return { kind: "serve", area: "dashboard" };
    if (pathname === "/") return { kind: "redirect", location: `${cfg.publicUrl.origin}/`, status: 307 };
    return DASHBOARD_PATHS.test(pathname) ? { kind: "serve", area: "dashboard" } : { kind: "not-found" };
  }
  if (cfg.redirectHosts.includes(host)) return { kind: "redirect", location: `${cfg.publicUrl.origin}${pathname}${search}`, status: 308 };
  return { kind: "not-found" };
}
