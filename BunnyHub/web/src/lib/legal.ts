/**
 * The facts the Privacy Policy and Terms are built from, in one place. A fact the owner hasn't given yet is
 * `[OWNER: …]`: it shows on the page, next.config.ts refuses to build the site for a public address until none is left,
 * and until then the pages and the links to them exist only on this computer (legalListed).
 */
export const LEGAL = {
  operator: "[OWNER: name]",
  contact: "[OWNER: contact email]",
  version: "1.0",
  effective: "[OWNER: launch date]",
  websiteRegion: "[OWNER: the website's Railway region]",
  backups: "[OWNER: whether database backups exist, and how long they are kept]",
} as const satisfies Record<string, string>;

const OWNER = /\[OWNER\b/;

export function missingFacts(facts: Record<string, string> = LEGAL): string[] {
  return Object.keys(facts).filter((k) => OWNER.test(facts[k]!) || facts[k]!.trim() === "");
}

/** Placeholders are fine only on this computer. No address, or one that can't be read, counts as public. */
export function legalProblem(publicUrl: string | undefined, facts: Record<string, string> = LEGAL): string | null {
  const missing = missingFacts(facts);
  if (missing.length === 0) return null;
  let host = "";
  try {
    host = new URL(publicUrl ?? "").hostname;
  } catch {
    // Not a local address.
  }
  if (host === "127.0.0.1" || host === "localhost") return null;
  return `The Privacy Policy and Terms still have [OWNER] facts (src/lib/legal.ts): ${missing.join(", ")}`;
}

/** Whether /privacy and /terms, and the links to them, exist: on this computer, or once every fact is filled. */
export function legalListed(publicUrl: string | undefined = process.env.PUBLIC_URL, facts: Record<string, string> = LEGAL): boolean {
  return legalProblem(publicUrl, facts) === null;
}

export const isLegalPath = (pathname: string): boolean => /^\/(privacy|terms)(\/|$)/.test(pathname);

/** The contact as a link; null while it is a placeholder. */
export function mailto(contact: string): string | null {
  return OWNER.test(contact) || contact.trim() === "" ? null : `mailto:${contact}`;
}
