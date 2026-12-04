import * as React from "react";

import { cn } from "@/lib/utils";

/** Text input; `type="number"` renders without spinners (see globals.css). */
function Input({ className, type, ...props }: React.ComponentProps<"input">) {
  return (
    <input
      type={type}
      data-slot="input"
      className={cn(
        "flex w-full min-w-0 rounded-base border border-line bg-bg px-2.5 py-1.5 text-ui text-ink placeholder:text-faint",
        "focus-visible:outline focus-visible:outline-1 focus-visible:outline-offset-1 focus-visible:outline-ink",
        "aria-invalid:border-del disabled:opacity-50",
        type === "number" && "font-mono text-mono",
        className,
      )}
      {...props}
    />
  );
}

export { Input };
