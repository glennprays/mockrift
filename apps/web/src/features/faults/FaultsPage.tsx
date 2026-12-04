import { useQueries, useQuery } from "@tanstack/react-query";

import { fetchRevision, fetchSandboxes, type Definition } from "@/lib/api";
import { PageFrame, PageTable, TableRow } from "@/shell/PageFrame";

const COLS = "grid-cols-[150px_1fr_150px] max-stack:grid-cols-1";

const KIND_TEXT: Record<string, string> = {
  none: "Normal response",
  status: "Error status",
  delay: "Slow response",
  timeout: "Timeout",
  connection_reset: "Connection reset",
  empty_response: "Empty response",
  malformed_response: "Malformed response",
};

/**
 * All faults across live mocks. Today these are the faults written into the published revision; runtime
 * switches (on and off without publish or reset) arrive with the runtime fault overlay.
 */
export function FaultsPage() {
  const mocks = useQuery({ queryKey: ["sandboxes", "faults"], queryFn: ({ signal }) => fetchSandboxes("ACTIVE", 0, 100, signal) });
  const live = (mocks.data?.items ?? []).filter((m) => m.liveRevision != null);
  const revisions = useQueries({
    queries: live.map((m) => ({
      queryKey: ["revision", m.id, m.liveRevision],
      queryFn: ({ signal }: { signal: AbortSignal }) => fetchRevision(m.id, m.liveRevision!, signal),
    })),
  });

  const rows = live.flatMap((m, i) => {
    const def = (revisions[i]?.data?.definition ?? null) as Partial<Definition> | null;
    const endpoints = Array.isArray(def?.endpoints) ? def.endpoints : [];
    const fromEndpoints = endpoints.flatMap((ep) =>
      ep.faults && ep.faults.steps.some((s) => s.kind !== "none")
        ? [{ key: `${m.id}:${ep.method}:${ep.path}`, mock: m.name, what: `${ep.method} ${ep.path}`, detail: describeProfile(ep.faults) }]
        : [],
    );
    const fromWebhooks = (def?.webhooks ?? []).flatMap((w) =>
      w.duplicates ? [{ key: `${m.id}:hook:${w.name}`, mock: m.name, what: `Webhook ${w.name}`, detail: `each event is delivered ${1 + w.duplicates} times with the same event id` }] : [],
    );
    return [...fromEndpoints, ...fromWebhooks];
  });
  const loading = mocks.isPending || revisions.some((r) => r.isPending);

  return (
    <PageFrame
      title="Faults"
      intro="Faults in the published revision of each live mock. Switching faults on and off at runtime, without a publish or a reset, is not available yet."
    >
      <PageTable columns={COLS} head={["Mock", "Fault", "Defined in"]} label="Faults">
        {loading && <p className="px-3 py-2 text-muted">Loading faults</p>}
        {mocks.isError && (
          <p className="px-3 py-2 text-del" role="alert">
            Could not load faults.
          </p>
        )}
        {!loading && rows.length === 0 && <p className="px-3 py-2 text-muted">No faults are defined on live mocks.</p>}
        {rows.map((r) => (
          <TableRow key={r.key} columns={COLS}>
            <span>{r.mock}</span>
            <span>
              <span className="font-mono text-mono">{r.what}</span> <span className="text-muted">{r.detail}</span>
            </span>
            <span className="text-muted">Published revision</span>
          </TableRow>
        ))}
      </PageTable>
    </PageFrame>
  );
}

function describeProfile(p: NonNullable<Definition["endpoints"][number]["faults"]>): string {
  const kinds = [...new Set(p.steps.filter((s) => s.kind !== "none").map((s) => KIND_TEXT[s.kind] ?? s.kind))];
  return `${kinds.join(", ")}, ${p.mode === "probability" ? "chosen by weight" : "in sequence"}`;
}
