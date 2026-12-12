import * as React from "react";

import { cn } from "@/lib/utils";
import type { FieldError } from "@/lib/v2";

/** Field-addressed errors from a failed save, shown on the field that has them, in words. */
const ErrorsContext = React.createContext<FieldError[]>([]);

export const FieldErrorsProvider = ErrorsContext.Provider;

export function useFieldErrors(prefix: string): string[] {
  const all = React.useContext(ErrorsContext);
  return all.filter((e) => e.field === prefix || e.field.startsWith(prefix + ".") || e.field.startsWith(prefix + "[")).map((e) => e.message);
}

export function useFieldError(field: string): string | undefined {
  const all = React.useContext(ErrorsContext);
  return all.find((e) => e.field === field)?.message;
}

/** An error line tied to its control by id; the control sets aria-describedby to it. */
export function ErrorLine({ id, message }: { id: string; message?: string }) {
  if (!message) return null;
  return (
    <p id={id} role="alert" className="text-small text-del">
      {message}
    </p>
  );
}

export function Segmented<T extends string>({
  value,
  options,
  onChange,
  label,
  disabled,
}: {
  value: T;
  options: Array<{ value: T; label: string }>;
  onChange: (value: T) => void;
  label: string;
  disabled?: boolean;
}) {
  return (
    <div role="group" aria-label={label} className="inline-flex overflow-hidden rounded-base border border-line">
      {options.map((o) => (
        <button
          key={o.value}
          type="button"
          aria-pressed={o.value === value}
          disabled={disabled}
          onClick={() => onChange(o.value)}
          className={cn(
            "border-r border-line px-[11px] py-[5px] last:border-r-0 disabled:opacity-50",
            o.value === value ? "bg-field text-ink" : "text-muted hover:text-ink",
          )}
        >
          {o.label}
        </button>
      ))}
    </div>
  );
}

type Row = { key: string; value: string };

/** Key/value table (headers, mapping). Rows are edited freely; empty keys are dropped from the committed value. */
export function KeyValueEditor({
  value,
  onChange,
  resetKey,
  label,
  keyPlaceholder = "Name",
  valuePlaceholder = "Value",
  addLabel,
  mono = true,
}: {
  value: Record<string, string>;
  onChange: (next: Record<string, string>) => void;
  /** Rows are re-read from `value` when this changes (another response, tab or load). */
  resetKey: string;
  label: string;
  keyPlaceholder?: string;
  valuePlaceholder?: string;
  addLabel: string;
  mono?: boolean;
}) {
  const [rows, setRows] = React.useState<Row[]>(() => Object.entries(value).map(([key, v]) => ({ key, value: v })));
  const [seen, setSeen] = React.useState(resetKey);
  if (seen !== resetKey) {
    setSeen(resetKey);
    setRows(Object.entries(value).map(([key, v]) => ({ key, value: v })));
  }
  function commit(next: Row[]) {
    setRows(next);
    const out: Record<string, string> = {};
    for (const r of next) if (r.key.trim() !== "") out[r.key.trim()] = r.value;
    onChange(out);
  }
  const font = mono ? "font-mono text-mono" : "";
  return (
    <div role="group" aria-label={label} className="max-w-[760px] rounded-base border border-line">
      {rows.length === 0 && <p className="px-2.5 py-[7px] text-muted">None</p>}
      {rows.map((r, i) => (
        <div key={i} className="grid grid-cols-[minmax(0,160px)_minmax(0,1fr)_auto] items-center border-t border-line first:border-t-0">
          <input
            aria-label={`${label} name ${i + 1}`}
            value={r.key}
            placeholder={keyPlaceholder}
            onChange={(e) => commit(rows.map((x, j) => (j === i ? { ...x, key: e.target.value } : x)))}
            className={cn("border-r border-line bg-transparent px-2.5 py-[7px] text-muted placeholder:text-faint", font)}
          />
          <input
            aria-label={`${label} value ${i + 1}`}
            value={r.value}
            placeholder={valuePlaceholder}
            onChange={(e) => commit(rows.map((x, j) => (j === i ? { ...x, value: e.target.value } : x)))}
            className={cn("bg-transparent px-2.5 py-[7px] placeholder:text-faint", font)}
          />
          <button type="button" aria-label={`Remove ${label} ${i + 1}`} onClick={() => commit(rows.filter((_, j) => j !== i))} className="px-2.5 text-faint hover:text-ink">
            ×
          </button>
        </div>
      ))}
      <div className="border-t border-line">
        <button type="button" onClick={() => setRows([...rows, { key: "", value: "" }])} className="px-2.5 py-1.5 text-muted hover:text-ink">
          {addLabel}
        </button>
      </div>
    </div>
  );
}

const TEMPLATE = /(\{\{[^{}]*\}\})/g;

/** Plain-text body editor with template values in accent-line: a transparent textarea over a highlighted mirror. */
export function CodeArea({
  value,
  onChange,
  label,
  invalid,
  describedBy,
  minRows = 6,
  changedLines,
}: {
  value: string;
  onChange: (text: string) => void;
  label: string;
  invalid?: boolean;
  describedBy?: string;
  minRows?: number;
  /** 1-based line numbers drawn with a faint accent background (agent changes). */
  changedLines?: number[];
}) {
  const lines = value.split("\n");
  const rows = Math.max(minRows, lines.length + 1);
  const shared = "px-3 py-2 font-mono text-mono leading-[1.65] whitespace-pre-wrap break-words [overflow-wrap:anywhere]";
  return (
    <div className={cn("relative max-w-[760px] rounded-base border border-line bg-bg", invalid && "border-del")}>
      <pre aria-hidden="true" className={cn("pointer-events-none m-0 min-h-full", shared)}>
        {lines.map((line, i) => (
          <span key={i} className={cn("block", changedLines?.includes(i + 1) && "bg-accent/15")}>
            {line.split(TEMPLATE).map((part, k) =>
              k % 2 === 1 ? (
                <em key={k} className="not-italic text-accent-line">
                  {part}
                </em>
              ) : (
                <React.Fragment key={k}>{part}</React.Fragment>
              ),
            )}
            {line === "" ? " " : null}
          </span>
        ))}
      </pre>
      <textarea
        aria-label={label}
        aria-invalid={invalid || undefined}
        aria-describedby={describedBy}
        spellCheck={false}
        rows={rows}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        className={cn("absolute inset-0 size-full resize-none overflow-hidden border-0 bg-transparent text-transparent caret-ink outline-none", shared)}
      />
    </div>
  );
}
