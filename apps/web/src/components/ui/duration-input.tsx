import * as React from "react";

import { formatDuration, parseDuration } from "@/lib/duration";
import { cn } from "@/lib/utils";

/**
 * Text field for a duration: type "10 s" or "2 min" (a bare number is seconds). The value is committed as
 * milliseconds when the text parses; invalid text keeps the last good value and is flagged. No spinner.
 */
export function DurationInput({
  valueMs,
  onChange,
  id,
  label,
  max,
  className,
  invalid,
  describedBy,
}: {
  valueMs: number;
  onChange: (ms: number) => void;
  id?: string;
  label: string;
  /** Upper bound in ms; larger input is flagged and not committed. */
  max?: number;
  className?: string;
  invalid?: boolean;
  describedBy?: string;
}) {
  const [text, setText] = React.useState(formatDuration(valueMs));
  const [synced, setSynced] = React.useState(valueMs);
  const [bad, setBad] = React.useState<string | null>(null);
  if (synced !== valueMs) {
    // the committed value changed from outside this field
    setSynced(valueMs);
    setText(formatDuration(valueMs));
    setBad(null);
  }
  const errorId = React.useId();

  return (
    <>
      <input
        id={id}
        type="text"
        inputMode="text"
        autoComplete="off"
        aria-label={id ? undefined : label}
        aria-invalid={invalid || bad != null || undefined}
        aria-describedby={[bad ? errorId : undefined, describedBy].filter(Boolean).join(" ") || undefined}
        value={text}
        onChange={(e) => {
          setText(e.target.value);
          const ms = parseDuration(e.target.value);
          if (ms === null) setBad("Type a duration like 10 s, 250 ms or 2 min.");
          else if (max !== undefined && ms > max) setBad(`At most ${formatDuration(max)}.`);
          else {
            setBad(null);
            setSynced(ms);
            onChange(ms);
          }
        }}
        onBlur={() => {
          if (bad === null) setText(formatDuration(valueMs));
        }}
        className={cn("w-full rounded-base border border-line bg-bg px-2.5 py-1.5 font-mono text-mono text-ink aria-[invalid=true]:border-del", className)}
      />
      {bad && (
        <p id={errorId} role="alert" className="text-small text-del">
          {bad}
        </p>
      )}
    </>
  );
}
