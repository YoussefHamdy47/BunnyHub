import Link from "next/link";
import { Button } from "@/components/ui/button";
import { Logo } from "./logo";
import { ThemeToggle } from "./theme-toggle";

const NAV = [{ href: "/free-games", label: "Free games" }];

export function Header({ inviteUrl }: { inviteUrl: string | null }) {
  return (
    <header className="sticky top-0 z-40 border-b bg-background/95 backdrop-blur-sm">
      <div className="mx-auto flex h-14 max-w-7xl items-center gap-6 px-4 sm:px-6">
        <Logo />
        <nav aria-label="Main" className="flex h-full items-stretch">
          {NAV.map((n) => (
            <Link key={n.href} href={n.href} className="label flex items-center border-b-2 border-transparent px-2 text-muted-foreground transition-colors hover:border-primary hover:text-foreground">
              {n.label}
            </Link>
          ))}
        </nav>
        <div className="ml-auto flex items-center gap-1">
          <ThemeToggle />
          {inviteUrl && (
            <Button asChild size="sm">
              <a href={inviteUrl} rel="noopener noreferrer">
                Add to Discord
              </a>
            </Button>
          )}
        </div>
      </div>
    </header>
  );
}
