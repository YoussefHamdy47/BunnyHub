import { Img } from "@/components/ui/img";
import Link from "next/link";
import { cn } from "@/lib/utils";
import avatar from "../../../public/brand/bunnynexus.png";

export function Logo({ className }: { className?: string }) {
  return (
    <Link href="/" className={cn("group inline-flex items-center gap-2.5 rounded-md", className)} aria-label="BunnyNexus home">
      <Img src={avatar} alt="" width={32} height={32} className="size-8 rounded-full bg-white ring-1 ring-border" priority />
      <span className="font-display text-lg tracking-tight max-sm:sr-only">BunnyNexus</span>
    </Link>
  );
}
