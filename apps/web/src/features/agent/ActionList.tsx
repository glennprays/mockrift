import type { PendingAction } from "@/lib/api";
import { Button } from "@/components/ui/button";

const SETTLED_TEXT: Record<string, string> = {
  allowed: "Allowed. Waiting for the server to run it.",
  denied: "Denied. Nothing was run.",
  expired: "Expired after 10 minutes, so nothing was run. Ask the agent again.",
  failed: "Failed",
  done: "Done",
};

function show(value: unknown): string {
  return typeof value === "string" ? value : JSON.stringify(value, null, 2);
}

/** For edit_draft: the rows the change touches, as they are now and as they would be. */
function BeforeAfter({ before, after }: { before: Record<string, unknown> | null | undefined; after: Record<string, unknown> | null | undefined }) {
  const keys = [...new Set([...Object.keys(before ?? {}), ...Object.keys(after ?? {})])];
  if (keys.length === 0) return null;
  return (
    <div className="mt-1.5 grid gap-1.5" data-testid="before-after">
      {keys.map((k) => (
        <div key={k}>
          <div className="font-mono text-mono text-muted">{k}</div>
          <div className="grid grid-cols-2 gap-1.5">
            <pre className="max-h-40 overflow-auto rounded-base border border-line p-1.5 font-mono text-mono whitespace-pre-wrap" aria-label={`Before: ${k}`}>
              {k in (before ?? {}) ? show((before ?? {})[k]) : "Not there yet"}
            </pre>
            <pre className="max-h-40 overflow-auto rounded-base border border-line p-1.5 font-mono text-mono whitespace-pre-wrap" aria-label={`After: ${k}`}>
              {k in (after ?? {}) ? show((after ?? {})[k]) : "Removed"}
            </pre>
          </div>
        </div>
      ))}
    </div>
  );
}

function Outcome({ action }: { action: PendingAction }) {
  const text = SETTLED_TEXT[action.status];
  if (!text) return null;
  return (
    <p className={action.status === "failed" ? "text-del" : "text-muted"} data-testid={`action-status-${action.status}`}>
      {text}
      {(action.status === "failed" || action.status === "done") && action.result ? `: ${action.result}` : action.status === "done" ? "." : ""}
    </p>
  );
}

/**
 * What the agent wants to do, in plain words. Allow, One by one and Deny act only through the callbacks, which
 * call the server; an action looks decided only once the server reports it.
 */
export function ActionList({
  actions,
  oneByOne,
  busy,
  onOneByOne,
  onDecide,
}: {
  actions: PendingAction[];
  oneByOne: boolean;
  busy: boolean;
  onOneByOne: () => void;
  onDecide: (ids: string[], allow: boolean) => void;
}) {
  if (actions.length === 0) return null;
  const waiting = actions.filter((a) => a.status === "pending");
  const ids = waiting.map((a) => a.id);
  const individually = oneByOne && waiting.length > 0;
  return (
    <section className="grid gap-2 rounded-base border border-line p-2.5" aria-label="Waiting for your decision" data-testid="approval-card">
      <b className="font-medium">{waiting.length > 0 ? "The agent wants to:" : "The agent asked to:"}</b>
      <ul className="grid gap-2">
        {actions.map((a) => (
          <li key={a.id} data-testid={`action-${a.id}`} className="grid gap-1">
            <span>{a.summary}</span>
            {a.tool === "edit_draft" && <BeforeAfter before={a.before} after={a.after} />}
            {a.status === "pending" ? (
              individually && (
                <span className="flex gap-1.5">
                  <Button size="sm" variant="default" disabled={busy} aria-label={`Allow: ${a.summary}`} onClick={() => onDecide([a.id], true)}>
                    Allow
                  </Button>
                  <Button size="sm" disabled={busy} aria-label={`Deny: ${a.summary}`} onClick={() => onDecide([a.id], false)}>
                    Deny
                  </Button>
                </span>
              )
            ) : (
              <Outcome action={a} />
            )}
          </li>
        ))}
      </ul>
      {waiting.length > 0 && !individually && (
        <div className="flex flex-wrap gap-1.5">
          <Button size="sm" variant="default" disabled={busy} onClick={() => onDecide(ids, true)}>
            {waiting.length > 1 ? "Allow all" : "Allow"}
          </Button>
          {waiting.length > 1 && (
            <Button size="sm" disabled={busy} onClick={onOneByOne}>
              One by one
            </Button>
          )}
          <Button size="sm" disabled={busy} onClick={() => onDecide(ids, false)}>
            {waiting.length > 1 ? "Deny all" : "Deny"}
          </Button>
        </div>
      )}
      {busy && waiting.length > 0 && <p className="text-muted">Waiting for the server…</p>}
    </section>
  );
}
