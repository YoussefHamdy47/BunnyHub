import { Button } from "@/components/ui/button";
import { Logo } from "./logo";
import { NavLinks } from "./nav-links";
import { ThemeToggle } from "./theme-toggle";

export function Header({ inviteUrl }: { inviteUrl: string | null }) {
  return (
    <header className="sticky top-0 z-40 border-b bg-background/85 backdrop-blur-md">
      <div className="mx-auto flex h-16 max-w-7xl items-center gap-6 px-4 sm:px-6">
        <Logo />
        <NavLinks />
        <div className="ml-auto flex items-center gap-1.5">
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
