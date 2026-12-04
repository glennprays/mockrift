import * as React from "react";

import { cn } from "@/lib/utils";

/** Styled native select; replaced by the accessible custom select when the editor is split (stage 3). */
function Select({ className, children, ...props }: React.ComponentProps<"select">) {
  return (
    <select
      data-slot="select"
      className={cn(
        "flex rounded-base border border-line bg-bg px-2.5 py-1.5 text-ui text-ink",
        "focus-visible:outline focus-visible:outline-1 focus-visible:outline-offset-1 focus-visible:outline-ink disabled:opacity-50",
        className,
      )}
      {...props}
    >
      {children}
    </select>
  );
}

export { Select };
