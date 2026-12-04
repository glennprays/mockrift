import * as React from "react";
import { Slot } from "@radix-ui/react-slot";
import { cva, type VariantProps } from "class-variance-authority";

import { cn } from "@/lib/utils";

/** Field fill by default; one accent ("default") button per region. No outline buttons. */
const buttonVariants = cva(
  "inline-flex items-center justify-center gap-2 whitespace-nowrap rounded-base text-ui font-medium disabled:pointer-events-none disabled:opacity-50 shrink-0 focus-visible:outline focus-visible:outline-1 focus-visible:outline-offset-1 focus-visible:outline-ink",
  {
    variants: {
      variant: {
        default: "bg-accent text-on-accent font-semibold hover:brightness-95",
        secondary: "bg-field text-ink hover:bg-hover",
        outline: "bg-field text-ink hover:bg-hover",
        destructive: "bg-field text-del hover:bg-hover",
        ghost: "text-muted hover:bg-hover hover:text-ink",
        link: "text-ink underline underline-offset-4 hover:text-accent-line",
      },
      size: {
        default: "px-3 py-1.5",
        sm: "px-2.5 py-1",
        lg: "px-4 py-2",
        icon: "size-7",
      },
    },
    defaultVariants: {
      variant: "secondary",
      size: "default",
    },
  },
);

function Button({
  className,
  variant,
  size,
  asChild = false,
  type,
  ...props
}: React.ComponentProps<"button"> &
  VariantProps<typeof buttonVariants> & { asChild?: boolean }) {
  const Comp = asChild ? Slot : "button";
  return (
    <Comp
      data-slot="button"
      type={asChild ? undefined : (type ?? "button")}
      className={cn(buttonVariants({ variant, size, className }))}
      {...props}
    />
  );
}

export { Button, buttonVariants };
