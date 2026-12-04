import * as React from "react";

import { cn } from "@/lib/utils";

export type Option = { value: string; label: string; hint?: string; disabled?: boolean };

/**
 * Accessible custom select (WAI-ARIA select-only combobox): a button that opens a listbox. Arrow keys, Home/End,
 * Enter/Space, Escape and type-ahead work; focus stays on the button with aria-activedescendant. Replaces the
 * native <select> in the editor.
 */
export function Select({
  value,
  options,
  onChange,
  label,
  id,
  disabled,
  className,
  title,
  invalid,
  describedBy,
  testId,
}: {
  value: string;
  options: Option[];
  onChange: (value: string) => void;
  label: string;
  id?: string;
  disabled?: boolean;
  className?: string;
  title?: string;
  invalid?: boolean;
  describedBy?: string;
  testId?: string;
}) {
  const autoId = React.useId();
  const base = id ?? autoId;
  const listId = `${base}-list`;
  const [open, setOpen] = React.useState(false);
  const [active, setActive] = React.useState(0);
  const typed = React.useRef({ text: "", at: 0 });
  const selected = Math.max(0, options.findIndex((o) => o.value === value));
  const current = options.find((o) => o.value === value);

  function openList() {
    if (disabled) return;
    setActive(selected);
    setOpen(true);
  }
  function choose(i: number) {
    const opt = options[i];
    if (opt && !opt.disabled) {
      onChange(opt.value);
      setOpen(false);
    }
  }
  function move(delta: number) {
    let i = active;
    for (let n = 0; n < options.length; n++) {
      i = (i + delta + options.length) % options.length;
      if (!options[i]?.disabled) break;
    }
    setActive(i);
  }
  function onKeyDown(e: React.KeyboardEvent) {
    if (disabled) return;
    switch (e.key) {
      case "ArrowDown":
      case "ArrowUp":
        e.preventDefault();
        if (!open) openList();
        else move(e.key === "ArrowDown" ? 1 : -1);
        break;
      case "Home":
      case "End":
        if (open) {
          e.preventDefault();
          setActive(e.key === "Home" ? 0 : options.length - 1);
        }
        break;
      case "Enter":
      case " ":
        e.preventDefault();
        if (open) choose(active);
        else openList();
        break;
      case "Escape":
        if (open) {
          e.preventDefault();
          setOpen(false);
        }
        break;
      case "Tab":
        setOpen(false);
        break;
      default:
        if (e.key.length === 1 && !e.ctrlKey && !e.metaKey) {
          const now = Date.now();
          typed.current.text = (now - typed.current.at > 700 ? "" : typed.current.text) + e.key.toLowerCase();
          typed.current.at = now;
          const hit = options.findIndex((o) => !o.disabled && o.label.toLowerCase().startsWith(typed.current.text));
          if (hit >= 0) {
            if (open) setActive(hit);
            else onChange(options[hit]!.value);
          }
        }
    }
  }

  return (
    <div className={cn("relative", className)} onBlur={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) setOpen(false); }}>
      <button
        type="button"
        id={base}
        role="combobox"
        aria-label={label}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={listId}
        aria-activedescendant={open ? `${base}-opt-${active}` : undefined}
        aria-invalid={invalid || undefined}
        aria-describedby={describedBy}
        data-testid={testId}
        data-value={value}
        disabled={disabled}
        title={title}
        onClick={() => (open ? setOpen(false) : openList())}
        onKeyDown={onKeyDown}
        className="flex w-full items-center justify-between gap-2 rounded-base border border-line bg-bg px-2.5 py-1.5 text-left text-ui text-ink disabled:opacity-50 aria-[invalid=true]:border-del"
      >
        <span className="truncate">{current?.label ?? "Select"}</span>
        <span aria-hidden="true" className="text-[10px] text-faint">▾</span>
      </button>
      {open && (
        <ul
          id={listId}
          role="listbox"
          aria-label={label}
          className="absolute z-10 mt-0.5 max-h-60 min-w-full overflow-auto rounded-base border border-line bg-side py-0.5"
        >
          {options.map((o, i) => (
            <li
              key={o.value}
              id={`${base}-opt-${i}`}
              role="option"
              aria-selected={o.value === value}
              aria-disabled={o.disabled || undefined}
              onMouseDown={(e) => e.preventDefault()}
              onClick={() => choose(i)}
              onMouseEnter={() => setActive(i)}
              className={cn("flex cursor-default items-center justify-between gap-3 px-2.5 py-1.5 whitespace-nowrap", i === active && "bg-hover", o.disabled && "text-faint")}
            >
              <span>{o.label}</span>
              {o.hint && <span className="text-small text-muted">{o.hint}</span>}
              {o.value === value && <span aria-hidden="true" className="text-accent-line">✓</span>}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
