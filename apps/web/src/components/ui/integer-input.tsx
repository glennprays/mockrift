import * as React from "react";

import { cn } from "@/lib/utils";

/**
 * Whole-number field: a text input with a numeric keypad hint, digits only, no spinner. Empty means "no value"
 * (reported as null). Out-of-range values are reported to the caller as typed so server validation can anchor them.
 */
export function IntegerInput({
  value,
  onChange,
  className,
  ...rest
}: {
  value: number | null | undefined;
  onChange: (value: number | null) => void;
} & Omit<React.ComponentProps<"input">, "value" | "onChange" | "type" | "inputMode">) {
  return (
    <input
      {...rest}
      type="text"
      inputMode="numeric"
      autoComplete="off"
      value={value == null ? "" : String(value)}
      onChange={(e) => {
        const digits = e.target.value.replace(/\D/g, "");
        onChange(digits === "" ? null : Number(digits));
      }}
      className={cn(
        "rounded-base border border-line bg-bg px-2.5 py-1.5 font-mono text-mono text-ink aria-[invalid=true]:border-del disabled:opacity-50",
        className,
      )}
    />
  );
}
