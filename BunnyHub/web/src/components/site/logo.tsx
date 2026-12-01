import Link from "next/link";
import { Img } from "@/components/ui/img";
import { cn } from "@/lib/utils";
import avatar from "../../../public/brand/bunnynexus.png";

export function Logo({ className }: { className?: string }) {
  return (
    <Link href="/" className={cn("inline-flex items-center gap-2 rounded-sm", className)} aria-label="BunnyNexus home">
      <Img src={avatar} alt="" width={28} height={28} className="size-7 rounded-full bg-white" />
      <span className="font-cond text-xl font-extrabold tracking-tight uppercase max-sm:sr-only">BunnyNexus</span>
    </Link>
  );
}
