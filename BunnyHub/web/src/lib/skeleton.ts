export type SkeletonKind = "home" | "games" | "text" | "servers" | "server" | "panel";

/** The shape of the page a link leads to; null for what isn't a page (logging in, files). */
export function skeletonFor(path: string): SkeletonKind | null {
  if (path === "/") return "home";
  if (path === "/dashboard") return "servers";
  if (/^\/dashboard\/[0-9]{17,20}(\/[a-z-]+)?$/.test(path)) return "server";
  if (/^\/account(\/|$)/.test(path)) return "panel";
  if (/^\/(free-games|deals|game-pass-ps-plus)$/.test(path)) return "games";
  if (/^\/(about|commands)$/.test(path)) return "text";
  return null;
}

const PAGES: Record<string, string> = {
  "/": "Home",
  "/free-games": "Free Games",
  "/deals": "Deals",
  "/game-pass-ps-plus": "Game Pass & PS Plus",
  "/commands": "Commands",
  "/about": "About",
  "/dashboard": "My Servers",
  "/account": "Account",
  "/account/alerts": "My Alerts",
};
const SERVER_PAGES: Record<string, string> = { "": "Overview", "/free-games": "Free Games", "/deals": "Deals Board", "/roles": "Roles", "/setup": "Set Up Everything" };

/** What the loading screen says. */
export function loadingText(path: string): string {
  const server = /^\/dashboard\/[0-9]{17,20}(\/[a-z-]+)?$/.exec(path);
  const name = server ? SERVER_PAGES[server[1] ?? ""] : PAGES[path];
  return name ? `Loading ${name}` : "Loading";
}

/** What a settings card that takes a while says. */
export function savingText(card: string): string {
  if (card === "setup") return "Setting up everything";
  if (card === "picker") return "Posting the role picker";
  if (card === "deals" || card === "deals-auto") return "Saving the Deals Board";
  return "Saving your changes";
}

/** Both are settings pages of one server, so its sidebar can stay. */
export function sameServer(a: string, b: string): boolean {
  const id = (p: string) => /^\/dashboard\/([0-9]{17,20})(?:\/|$)/.exec(p)?.[1];
  return id(a) !== undefined && id(a) === id(b);
}
