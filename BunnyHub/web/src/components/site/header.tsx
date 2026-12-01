import Link from "next/link";
import { Plus } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Logo } from "./logo";
import { ThemeToggle } from "./theme-toggle";

const NAV = [{ href: "/free-games", label: "Free games" }];

export function Header({ inviteUrl }: { inviteUrl: string | null }) {
  return (
    <header className="sticky top-0 z-40 border-b bg-background/85 backdrop-blur supports-[backdrop-filter]:bg-background/70">
      <div className="mx-auto flex h-16 max-w-6xl items-center gap-3 px-4 sm:px-6">
        <Logo />
        <nav aria-label="Main" className="ml-2 flex items-center gap-1 sm:ml-6">
          {NAV.map((n) => (
            <Link key={n.href} href={n.href} className="rounded-md px-3 py-2 text-sm font-semibold whitespace-nowrap text-muted-foreground transition-colors hover:bg-surface-2 hover:text-foreground">
              {n.label}
            </Link>
          ))}
        </nav>
        <div className="ml-auto flex items-center gap-1.5">
          <ThemeToggle />
          {inviteUrl && (
            <Button asChild size="sm" className="max-sm:size-10 max-sm:px-0">
              <a href={inviteUrl} rel="noopener noreferrer">
                <Plus />
                <span className="max-sm:sr-only">Add to Discord</span>
              </a>
            </Button>
          )}
        </div>
      </div>
    </header>
  );
}
