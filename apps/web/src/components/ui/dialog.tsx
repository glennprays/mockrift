import * as React from "react";

/**
 * Modal dialog: role="dialog", labelled, Escape closes, focus moves in and returns, Tab stays inside.
 * Square, one border, no shadow on the panel (the backdrop only dims).
 */
export function Dialog({
  title,
  onClose,
  children,
  footer,
  width = 440,
  testId,
}: {
  title: string;
  onClose: () => void;
  children: React.ReactNode;
  footer: React.ReactNode;
  width?: number;
  testId?: string;
}) {
  const ref = React.useRef<HTMLDivElement>(null);
  const titleId = React.useId();

  React.useEffect(() => {
    const previous = document.activeElement as HTMLElement | null;
    const first = ref.current?.querySelector<HTMLElement>("input, textarea, button, [tabindex]:not([tabindex='-1'])");
    first?.focus();
    return () => previous?.focus?.();
  }, []);

  function onKeyDown(e: React.KeyboardEvent) {
    if (e.key === "Escape") {
      e.stopPropagation();
      onClose();
    } else if (e.key === "Tab" && ref.current) {
      const items = [...ref.current.querySelectorAll<HTMLElement>("input, textarea, button:not([disabled]), [tabindex]:not([tabindex='-1'])")];
      if (items.length === 0) return;
      const firstEl = items[0]!;
      const lastEl = items[items.length - 1]!;
      if (e.shiftKey && document.activeElement === firstEl) {
        e.preventDefault();
        lastEl.focus();
      } else if (!e.shiftKey && document.activeElement === lastEl) {
        e.preventDefault();
        firstEl.focus();
      }
    }
  }

  return (
    <div className="fixed inset-0 z-40 grid place-items-center bg-[#0008] p-4" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div
        ref={ref}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        data-testid={testId}
        onKeyDown={onKeyDown}
        style={{ width }}
        className="max-h-[90dvh] max-w-full overflow-auto rounded-base border border-line bg-side"
      >
        <h2 id={titleId} className="border-b border-line px-4 py-3 text-[14px] font-semibold">
          {title}
        </h2>
        <div className="grid gap-3 px-4 py-3">{children}</div>
        <div className="flex justify-end gap-1.5 border-t border-line px-4 py-3">{footer}</div>
      </div>
    </div>
  );
}
