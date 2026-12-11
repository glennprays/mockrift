import type { ReactNode } from "react";

/** Full-width page (Traffic, Faults, Activity, Settings): 16px title, one sentence, then content. */
export function PageFrame({ title, intro, children }: { title: string; intro?: string; children: ReactNode }) {
  return (
    <div className="h-full overflow-auto px-5 pt-4 pb-10">
      <h1 className="text-title font-semibold">{title}</h1>
      {intro && <p className="mt-1 mb-3.5 max-w-[80ch] text-muted">{intro}</p>}
      {children}
    </div>
  );
}

/** Bordered page table: header row on `bar`, 12px muted; 1px row dividers. */
export function PageTable({ columns, head, children, label }: { columns: string; head: string[]; children: ReactNode; label: string }) {
  return (
    <div className="max-w-[980px] border border-line max-stack:overflow-x-auto" role="table" aria-label={label}>
      <div role="row" className={"grid items-center gap-3 border-b border-line bg-bar px-3 py-2 text-[12px] text-muted " + columns}>
        {head.map((h, i) => (
          <span key={i} role="columnheader">
            {h}
          </span>
        ))}
      </div>
      {children}
    </div>
  );
}

export function TableRow({ columns, children, testId }: { columns: string; children: ReactNode; testId?: string }) {
  return (
    <div role="row" data-testid={testId} className={"grid items-center gap-3 border-b border-line px-3 py-2 last:border-b-0 " + columns}>
      {children}
    </div>
  );
}
