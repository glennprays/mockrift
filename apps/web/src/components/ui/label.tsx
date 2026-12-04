import * as React from "react";

import { cn } from "@/lib/utils";

function Label({ className, ...props }: React.ComponentProps<"label">) {
  return (
    <label
      data-slot="label"
      className={cn("flex select-none items-center gap-2 text-ui text-muted", className)}
      {...props}
    />
  );
}

export { Label };
