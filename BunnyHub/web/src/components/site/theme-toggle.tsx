"use client";

import { Moon, Sun } from "lucide-react";
import { Button } from "@/components/ui/button";

/** Switches dark and light. The choice is kept in localStorage only (the public host sets no cookies). */
export function ThemeToggle({ label }: { label?: string }) {
  function toggle() {
    const root = document.documentElement;
    const dark = !root.classList.contains("dark");
    root.classList.toggle("dark", dark);
    root.style.colorScheme = dark ? "dark" : "light";
    try {
      localStorage.setItem("theme", dark ? "dark" : "light");
    } catch {
      // Storage blocked: the switch still works for this page.
    }
  }
  return (
    <Button variant="ghost" size={label ? "md" : "icon"} onClick={toggle} aria-label={label ? undefined : "Switch between dark and light theme"} title={label ? undefined : "Switch theme"}>
      <Sun className="hidden size-5 dark:block" aria-hidden />
      <Moon className="size-5 dark:hidden" aria-hidden />
      {label}
    </Button>
  );
}
