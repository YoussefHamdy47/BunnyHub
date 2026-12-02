/** Public facts about the project, shown in the layout. */
export const SITE = {
  name: "BunnyNexus",
  description: "Free games, game deals, PS Plus and Game Pass, and the Discord bot that posts them.",
  repoUrl: "https://github.com/YoussefHamdy47/BunnyHub",
  license: "AGPL-3.0",
} as const;

export const NAV = [
  { href: "/free-games", label: "Free Games" },
  { href: "/deals", label: "Deals" },
  { href: "/game-pass-ps-plus", label: "Game Pass & PS Plus" },
  { href: "/commands", label: "Commands" },
] as const;
