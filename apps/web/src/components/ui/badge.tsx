import * as React from "react";
import { Slot } from "@radix-ui/react-slot";
import { cva, type VariantProps } from "class-variance-authority";

import { cn } from "@/lib/utils";

/**
 * A word, not a block: status is colored text only (no fill, no border, no pill).
 * "success" and "destructive" carry meaning; the rest are muted or plain.
 */
const badgeVariants = cva("inline-flex items-center whitespace-nowrap font-mono text-small font-medium", {
  variants: {
    variant: {
      default: "text-ink",
      secondary: "text-muted",
      destructive: "text-del",
      success: "text-get",
      outline: "text-muted",
    },
  },
  defaultVariants: {
    variant: "default",
  },
});

function Badge({
  className,
  variant,
  asChild = false,
  ...props
}: React.ComponentProps<"span"> & VariantProps<typeof badgeVariants> & { asChild?: boolean }) {
  const Comp = asChild ? Slot : "span";
  return <Comp data-slot="badge" className={cn(badgeVariants({ variant }), className)} {...props} />;
}

export { Badge, badgeVariants };
