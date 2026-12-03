"use client";

import { LogOut, Menu, Server, BellRing, UserRound, X } from "lucide-react";
import { usePathname } from "next/navigation";
import { DropdownMenu } from "radix-ui";
import { useEffect, useRef, useState, useSyncExternalStore } from "react";
import { Button } from "@/components/ui/button";
import { Img } from "@/components/ui/img";
import { LinkButton } from "@/components/ui/link-button";
import { isDiscordImage } from "@/lib/media";
import { cn } from "@/lib/utils";
import { DiscordIcon } from "./brand-icons";
import { Logo } from "./logo";
import { ThemeToggle } from "./theme-toggle";

export type HeaderUser = { name: string; avatar: string | null; csrf: string };
export type HeaderProps = {
  area: "public" | "dashboard";
  home: string;
  nav: { href: string; path: string; label: string }[];
  loginUrl: string;
  dashboardUrl: string;
  inviteUrl: string | null;
  user: HeaderUser | null;
};

/** Where the account menu leads, in order. */
const ACCOUNT = [
  { path: "/dashboard", label: "My Servers", icon: Server },
  { path: "/account/alerts", label: "My Alerts", icon: BellRing },
  { path: "/account", label: "Account", icon: UserRound },
] as const;

function subscribeScroll(onChange: () => void) {
  window.addEventListener("scroll", onChange, { passive: true });
  return () => window.removeEventListener("scroll", onChange);
}

/*
 * The public host never sees the login (its cookie lives on the dashboard host only, section 8.2). It keeps one hint
 * in localStorage, "this browser has logged in", set by links coming from the dashboard (#in) and cleared by logging
 * out (#signed-out). It only changes the button's words; it holds nothing about the visitor.
 */
const HINT = "bn-in";
const HINT_EVENT = "bn-in";
function subscribeHint(onChange: () => void) {
  window.addEventListener(HINT_EVENT, onChange);
  window.addEventListener("storage", onChange);
  return () => {
    window.removeEventListener(HINT_EVENT, onChange);
    window.removeEventListener("storage", onChange);
  };
}
function readHint(): boolean {
  try {
    return localStorage.getItem(HINT) === "1";
  } catch {
    return false;
  }
}
function takeHint() {
  const { hash } = window.location;
  if (hash !== "#in" && hash !== "#signed-out") return;
  try {
    if (hash === "#in") localStorage.setItem(HINT, "1");
    else localStorage.removeItem(HINT);
  } catch {
    // Storage blocked: the button keeps saying "Log in", which still works.
  }
  history.replaceState(null, "", window.location.pathname + window.location.search);
  window.dispatchEvent(new Event(HINT_EVENT));
}

export function HeaderShell(p: HeaderProps) {
  const path = usePathname();
  const scrolled = useSyncExternalStore(subscribeScroll, () => window.scrollY > 8, () => false);
  const known = useSyncExternalStore(subscribeHint, readHint, () => false);
  const menu = useRef<HTMLDialogElement>(null);
  const logoutForm = useRef<HTMLFormElement>(null);
  const [open, setOpen] = useState(false);
  useEffect(() => {
    if (p.area === "public") takeHint();
  }, [p.area]);
  useEffect(() => {
    // A menu left open would cover the next page.
    menu.current?.close();
  }, [path]);

  const current = (to: string) => p.area === "public" && (path === to || path.startsWith(`${to}/`));
  const accountHref = (to: string) => (p.area === "dashboard" ? to : `${p.dashboardUrl}${to}`);
  const showMenu = () => {
    menu.current?.showModal();
    setOpen(true);
  };

  const account = p.user ? null : known && p.area === "public" ? (
    <LinkButton href={`${p.dashboardUrl}/dashboard`} variant="secondary" size="sm" icon={<Server className="size-4" aria-hidden />}>
      My Servers
    </LinkButton>
  ) : (
    <LinkButton href={p.loginUrl} variant="secondary" size="sm" icon={<DiscordIcon />}>
      Log in with Discord
    </LinkButton>
  );
  const add = p.inviteUrl && (
    <LinkButton href={p.inviteUrl} size="sm" icon={<DiscordIcon />}>
      Add to Discord
    </LinkButton>
  );

  return (
    <header className="fixed inset-x-0 top-0 z-40" data-scrolled={scrolled}>
      <div className={cn("absolute inset-0 border-b bg-background/70 backdrop-blur-xl backdrop-saturate-150 transition-opacity duration-300", scrolled ? "opacity-100" : "opacity-0")} aria-hidden data-glass />
      <div className="relative mx-auto flex h-16 max-w-7xl items-center gap-2 px-4 sm:px-6">
        <Logo href={p.home} className="mr-4" />
        <nav aria-label="Main" className="hidden items-center xl:flex">
          {p.nav.map((n) => (
            <a
              key={n.href}
              href={n.href}
              aria-current={current(n.path) ? "page" : undefined}
              className={cn(
                "relative rounded-md px-3 py-2 font-medium transition-colors after:absolute after:inset-x-3 after:bottom-0.5 after:h-0.5 after:origin-left after:scale-x-0 after:rounded-full after:bg-primary after:transition-transform after:duration-200 hover:text-foreground hover:after:scale-x-100",
                current(n.path) ? "text-foreground after:scale-x-100" : "text-foreground/75",
              )}
            >
              {n.label}
            </a>
          ))}
        </nav>
        <div className="ml-auto flex items-center gap-2">
          <div className="hidden items-center gap-3 xl:flex">
            <ThemeToggle />
            {account}
            {p.user && <UserMenu user={p.user} onLogout={() => logoutForm.current?.requestSubmit()} />}
            {add}
          </div>
          <Button variant="ghost" size="icon" className="xl:hidden" onClick={showMenu} aria-label="Open menu" aria-haspopup="dialog" aria-expanded={open}>
            <Menu className="size-6" aria-hidden />
          </Button>
        </div>
      </div>

      {p.user && (
        <form ref={logoutForm} method="post" action="/auth/logout" hidden>
          <input type="hidden" name="csrf" value={p.user.csrf} />
        </form>
      )}

      <dialog
        ref={menu}
        onClose={() => setOpen(false)}
        onClick={(e) => e.target === e.currentTarget && e.currentTarget.close()}
        className="m-0 ml-auto h-dvh max-h-none w-[min(22rem,100vw)] max-w-none overflow-y-auto bg-surface text-foreground open:flex open:flex-col"
        aria-label="Menu"
      >
        <div className="flex h-16 shrink-0 items-center justify-between border-b px-4">
          <span className="font-cond text-xl font-bold">Menu</span>
          <Button variant="ghost" size="icon" onClick={() => menu.current?.close()} aria-label="Close menu">
            <X className="size-6" aria-hidden />
          </Button>
        </div>
        {p.user && (
          <div className="flex items-center gap-3 border-b px-4 py-4">
            <Avatar user={p.user} className="size-10" />
            <span className="min-w-0 truncate font-semibold">{p.user.name}</span>
          </div>
        )}
        <nav aria-label="Menu" className="flex flex-col p-2">
          {p.nav.map((n) => (
            <a key={n.href} href={n.href} aria-current={current(n.path) ? "page" : undefined} className="rounded-md px-3 py-3 text-lg font-medium hover:bg-surface-2 aria-[current=page]:bg-surface-2">
              {n.label}
            </a>
          ))}
        </nav>
        {p.user && (
          <nav aria-label="Account" className="flex flex-col border-t p-2">
            {ACCOUNT.map((a) => (
              <a key={a.path} href={accountHref(a.path)} className="flex items-center gap-3 rounded-md px-3 py-3 text-lg font-medium hover:bg-surface-2">
                <a.icon className="size-5 text-muted-foreground" aria-hidden /> {a.label}
              </a>
            ))}
            <button type="button" onClick={() => logoutForm.current?.requestSubmit()} className="flex items-center gap-3 rounded-md px-3 py-3 text-left text-lg font-medium hover:bg-surface-2">
              <LogOut className="size-5 text-muted-foreground" aria-hidden /> Log out
            </button>
          </nav>
        )}
        <div className="mt-auto flex flex-col gap-4 border-t p-4 pb-6">
          <ThemeToggle label="Switch theme" />
          {account}
          {add}
        </div>
      </dialog>
    </header>
  );
}

/** The person's picture, or their initial when there is none or it couldn't be loaded. */
function Avatar({ user, className }: { user: HeaderUser; className?: string }) {
  const shown = isDiscordImage(user.avatar);
  return (
    <span className={cn("relative grid size-9 shrink-0 place-items-center overflow-hidden rounded-full bg-surface-2 font-cond text-lg font-bold", className)}>
      {shown && <Img src={user.avatar!} alt="" width={40} height={40} className="size-full" />}
      <span className={shown ? "icon-failed" : undefined} aria-hidden>{(Array.from(user.name.trim())[0] ?? "?").toUpperCase()}</span>
    </span>
  );
}

/** Not modal: Radix's scroll lock adds a style element, which the strict CSP blocks. */
function UserMenu({ user, onLogout }: { user: HeaderUser; onLogout: () => void }) {
  return (
    <DropdownMenu.Root modal={false}>
      <DropdownMenu.Trigger className="rounded-full transition-transform duration-100 hover:scale-105 active:scale-95" aria-label={`Account menu for ${user.name}`}>
        <Avatar user={user} />
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={10} className="z-50 min-w-56 rounded-lg border bg-surface p-1.5 text-foreground shadow-2xl shadow-black/40 data-[state=open]:animate-in data-[state=open]:fade-in-0">
          <p className="truncate px-3 pt-1.5 pb-2 text-sm text-muted-foreground">{user.name}</p>
          {ACCOUNT.map((a) => (
            <DropdownMenu.Item key={a.path} asChild>
              <a href={a.path} className="flex items-center gap-3 rounded-md px-3 py-2 font-medium outline-none data-[highlighted]:bg-surface-2">
                <a.icon className="size-4 text-muted-foreground" aria-hidden /> {a.label}
              </a>
            </DropdownMenu.Item>
          ))}
          <DropdownMenu.Separator className="my-1.5 h-px bg-border" />
          <DropdownMenu.Item onSelect={onLogout} className="flex items-center gap-3 rounded-md px-3 py-2 font-medium outline-none data-[highlighted]:bg-surface-2">
            <LogOut className="size-4 text-muted-foreground" aria-hidden /> Log out
          </DropdownMenu.Item>
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
