import { hostConfig } from "@/lib/hosts";
import { cn } from "@/lib/utils";

/** One line with the two links. A notice only: nothing to tick. Nothing while the pages aren't listed. */
export function LegalNotice({ login, className }: { login?: boolean; className?: string }) {
  const { publicUrl, legal } = hostConfig();
  if (!legal) return null;
  const link = "font-medium underline underline-offset-4 hover:text-foreground";
  return (
    <p className={cn("text-muted-foreground", className)}>
      {login ? "Logging in is covered by the " : "See the "}
      <a href={`${publicUrl.origin}/terms`} className={link}>
        Terms
      </a>{" "}
      and{" "}
      <a href={`${publicUrl.origin}/privacy`} className={link}>
        Privacy Policy
      </a>
      .
    </p>
  );
}
