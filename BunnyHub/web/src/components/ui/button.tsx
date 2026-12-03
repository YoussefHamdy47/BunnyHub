import { cva, type VariantProps } from "class-variance-authority";
import { Slot } from "radix-ui";
import type { ComponentProps } from "react";
import { cn } from "@/lib/utils";

/**
 * The site's keys (globals.css .key): rest, hover (lifts), press (sinks), focus ring, loading (stays down, spinner).
 * `asChild` styles a link. Ghost is flat, for icons in the header.
 */
const buttonVariants = cva(
  "font-cond inline-flex shrink-0 items-center justify-center gap-2 rounded-md font-bold whitespace-nowrap select-none disabled:pointer-events-none [&_img]:shrink-0 [&_svg]:pointer-events-none [&_svg]:shrink-0",
  {
    variants: {
      variant: {
        primary: "key key-primary text-primary-foreground",
        secondary: "key text-foreground",
        danger: "key key-danger text-danger-foreground",
        ghost: "text-foreground transition-colors hover:bg-foreground/10 active:bg-foreground/15",
      },
      size: {
        sm: "h-9 px-3.5 text-[0.98rem]",
        md: "h-10 px-4 text-[1.05rem]",
        lg: "h-12 px-6 text-xl",
        icon: "size-10",
      },
    },
    defaultVariants: { variant: "primary", size: "md" },
  },
);

export function Button({
  className,
  variant,
  size,
  asChild = false,
  ...props
}: ComponentProps<"button"> & VariantProps<typeof buttonVariants> & { asChild?: boolean }) {
  const Comp = asChild ? Slot.Root : "button";
  return <Comp data-slot="button" className={cn(buttonVariants({ variant, size, className }))} {...(asChild ? {} : { type: "button" as const })} {...props} />;
}

export function Spinner({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" className={cn("size-[1.1em] animate-spin", className)} fill="none" aria-hidden>
      <circle cx="12" cy="12" r="9" stroke="currentColor" strokeWidth="3" opacity="0.25" />
      <path d="M21 12a9 9 0 0 0-9-9" stroke="currentColor" strokeWidth="3" strokeLinecap="round" />
    </svg>
  );
}
