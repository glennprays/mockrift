import * as React from "react";
import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/select";
import {
  applyFaultPreset,
  createFault,
  deleteFault,
  fetchFaultPresets,
  fetchFaults,
  fetchRevision,
  fetchSandboxes,
  setFault,
  type Definition,
  type Fault,
  type FaultPresetName,
  type FaultSpec,
} from "@/lib/api";
import { PageFrame, PageTable, TableRow } from "@/shell/PageFrame";
import { Switch } from "@/shell/Switch";

const COLS = "grid-cols-[130px_1fr_130px_60px_90px] max-stack:grid-cols-1";
const REV_COLS = "grid-cols-[150px_1fr_150px] max-stack:grid-cols-1";

const KIND_TEXT: Record<string, string> = {
  none: "Normal response",
  status: "Error status",
  delay: "Slow response",
  timeout: "Timeout",
  connection_reset: "Connection reset",
  empty_response: "Empty response",
  malformed_response: "Malformed response",
};

const RUNTIME_KINDS: { value: FaultSpec["kind"]; label: string }[] = [
  { value: "status", label: "Error status" },
  { value: "delay", label: "Slow response" },
  { value: "timeout", label: "Timeout" },
  { value: "reset", label: "Connection reset" },
  { value: "duplicate", label: "Duplicate webhook" },
  { value: "suppress_delivery", label: "Webhook never sent" },
  { value: "webhook_before_response", label: "Webhook queued before the response" },
];

const PRESETS: { name: FaultPresetName; label: string; blurb: string }[] = [
  { name: "flaky_provider", label: "Flaky provider", blurb: "Some calls fail, some are slow" },
  { name: "full_outage", label: "Full outage", blurb: "Every call fails" },
  { name: "slow_day", label: "Slow day", blurb: "Every call is slow" },
  { name: "all_off", label: "All off", blurb: "Switch every fault on this mock off" },
];

function errorText(e: unknown): string {
  if (typeof e === "object" && e !== null && "message" in e && typeof e.message === "string") {
    return e.message;
  }
  return "Request failed.";
}

/** Runtime fault switches across all live mocks, plus the faults written into each published revision. */
export function FaultsPage() {
  const queryClient = useQueryClient();
  const mocks = useQuery({ queryKey: ["sandboxes", "faults"], queryFn: ({ signal }) => fetchSandboxes("ACTIVE", 0, 100, signal) });
  const faults = useQuery({ queryKey: ["faults"], queryFn: ({ signal }) => fetchFaults(signal), refetchInterval: 5000 });
  const live = (mocks.data?.items ?? []).filter((m) => m.liveRevision != null);
  const revisions = useQueries({
    queries: live.map((m) => ({
      queryKey: ["revision", m.id, m.liveRevision],
      queryFn: ({ signal }: { signal: AbortSignal }) => fetchRevision(m.id, m.liveRevision!, signal),
    })),
  });

  const [error, setError] = React.useState<string | null>(null);
  const refresh = () => queryClient.invalidateQueries({ queryKey: ["faults"] });
  const fail = (e: unknown) => setError(errorText(e));

  const toggle = useMutation({
    mutationFn: (v: { id: string; on: boolean; autoOffMinutes?: number }) => setFault(v.id, v.on, v.autoOffMinutes),
    onSuccess: () => {
      setError(null);
      return refresh();
    },
    onError: fail,
  });
  const remove = useMutation({
    mutationFn: (id: string) => deleteFault(id),
    onSuccess: () => {
      setError(null);
      return refresh();
    },
    onError: fail,
  });

  const revisionRows = live.flatMap((m, i) => {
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

  const items = faults.data?.items ?? [];

  return (
    <PageFrame
      title="Faults"
      intro="Switch faults on and off while your app is running. A switch takes effect within a second and needs no publish and no reset."
    >
      {error && (
        <p className="mb-3 max-w-[980px] text-del" role="alert">
          {error}
        </p>
      )}

      <PageTable columns={COLS} head={["Mock", "Fault", "Scope", "Hits", "State"]} label="Runtime faults">
        {faults.isPending && <p className="px-3 py-2 text-muted">Loading faults</p>}
        {faults.isError && (
          <p className="px-3 py-2 text-del" role="alert">
            Could not load faults.
          </p>
        )}
        {faults.isSuccess && items.length === 0 && <p className="px-3 py-2 text-muted">No fault switches yet. Add one below.</p>}
        {items.map((f) => (
          <FaultRow key={f.id} fault={f} busy={toggle.isPending || remove.isPending} onToggle={(on, mins) => toggle.mutate({ id: f.id, on, autoOffMinutes: mins })} onDelete={() => remove.mutate(f.id)} />
        ))}
      </PageTable>

      <AddFault mocks={live.map((m) => ({ id: m.id, name: m.name }))} onDone={refresh} onError={fail} />
      <Presets mocks={live.map((m) => ({ id: m.id, name: m.name }))} onDone={refresh} onError={fail} />

      <h2 className="mt-6 mb-1 text-ui font-semibold">Faults in published revisions</h2>
      <p className="mb-2 max-w-[80ch] text-muted">These are part of the mock itself. Changing them means publishing a new revision.</p>
      <PageTable columns={REV_COLS} head={["Mock", "Fault", "Defined in"]} label="Revision faults">
        {(mocks.isPending || revisions.some((r) => r.isPending)) && <p className="px-3 py-2 text-muted">Loading faults</p>}
        {!mocks.isPending && !revisions.some((r) => r.isPending) && revisionRows.length === 0 && (
          <p className="px-3 py-2 text-muted">No faults are defined on live mocks.</p>
        )}
        {revisionRows.map((r) => (
          <TableRow key={r.key} columns={REV_COLS}>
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

function FaultRow({ fault: f, busy, onToggle, onDelete }: { fault: Fault; busy: boolean; onToggle: (on: boolean, autoOffMinutes?: number) => void; onDelete: () => void }) {
  const [minutes, setMinutes] = React.useState("");
  return (
    <TableRow columns={COLS} testId={`fault-${f.id}`}>
      <span>{f.mockName}</span>
      <span>
        {f.description}
        {f.autoOffAt && f.on && <span className="block text-muted">Switches off by itself at {new Date(f.autoOffAt).toLocaleTimeString()}</span>}
        {f.switchedBy && <span className="block text-muted">Last changed by {f.switchedBy}</span>}
      </span>
      <span className="text-muted">{f.endpointRef ?? "Every endpoint"}</span>
      <span className="font-mono text-mono" title="Calls the fault changed, of calls counted in this run">
        {f.fired}/{f.served}
      </span>
      <span className="flex items-center gap-2">
        <Switch checked={f.on} disabled={busy} label={`${f.description} on ${f.mockName}`} onChange={(next) => onToggle(next, next && minutes ? Number(minutes) : undefined)} />
        {!f.on && (
          <>
            <input
              aria-label={`Switch off by itself after minutes, ${f.description}`}
              className="w-12 rounded-base border border-line bg-bg px-1 py-0.5 text-ui"
              inputMode="numeric"
              placeholder="min"
              value={minutes}
              onChange={(e) => setMinutes(e.target.value.replace(/\D/g, ""))}
            />
            <Button variant="ghost" size="sm" disabled={busy} onClick={onDelete} aria-label={`Delete ${f.description}`}>
              Delete
            </Button>
          </>
        )}
      </span>
    </TableRow>
  );
}

type MockOption = { id: string; name: string };

function AddFault({ mocks, onDone, onError }: { mocks: MockOption[]; onDone: () => void; onError: (e: unknown) => void }) {
  const [mockId, setMockId] = React.useState("");
  const [kind, setKind] = React.useState<FaultSpec["kind"]>("status");
  const [rule, setRule] = React.useState<NonNullable<FaultSpec["rule"]>>("every_nth");
  const [n, setN] = React.useState("2");
  const [status, setStatus] = React.useState("503");
  const [delay, setDelay] = React.useState("2000");

  const create = useMutation({
    mutationFn: () => {
      const spec: FaultSpec = { kind, rule, n: Number(n) || 1 };
      if (kind === "status") spec.statusCode = Number(status) || 503;
      if (kind === "delay" || kind === "timeout") spec.delayMs = Number(delay) || undefined;
      return createFault(mockId || mocks[0].id, spec);
    },
    onSuccess: onDone,
    onError,
  });

  if (mocks.length === 0) return null;
  const nLabel = rule === "percent" ? "Percent of calls" : rule === "next_n" ? "Number of calls" : "Every";
  return (
    <form
      className="mt-4 max-w-[980px] border border-line p-3"
      aria-label="Add a fault"
      onSubmit={(e) => {
        e.preventDefault();
        create.mutate();
      }}
    >
      <h2 className="mb-2 text-ui font-semibold">Add a fault</h2>
      <div className="flex flex-wrap items-end gap-3">
        <label className="grid gap-1 text-[12px] text-muted">
          Mock
          <Select value={mockId || mocks[0].id} onChange={(e) => setMockId(e.target.value)}>
            {mocks.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name}
              </option>
            ))}
          </Select>
        </label>
        <label className="grid gap-1 text-[12px] text-muted">
          What happens
          <Select value={kind} onChange={(e) => setKind(e.target.value as FaultSpec["kind"])}>
            {RUNTIME_KINDS.map((k) => (
              <option key={k.value} value={k.value}>
                {k.label}
              </option>
            ))}
          </Select>
        </label>
        <label className="grid gap-1 text-[12px] text-muted">
          How often
          <Select value={rule} onChange={(e) => setRule(e.target.value as NonNullable<FaultSpec["rule"]>)}>
            <option value="every_nth">Every Nth call</option>
            <option value="percent">A percent of calls</option>
            <option value="next_n">The next N calls</option>
          </Select>
        </label>
        <label className="grid gap-1 text-[12px] text-muted">
          {nLabel}
          <input className="w-20 rounded-base border border-line bg-bg px-2 py-1.5 text-ui" inputMode="numeric" value={n} onChange={(e) => setN(e.target.value.replace(/\D/g, ""))} />
        </label>
        {kind === "status" && (
          <label className="grid gap-1 text-[12px] text-muted">
            Status code
            <input className="w-20 rounded-base border border-line bg-bg px-2 py-1.5 text-ui" inputMode="numeric" value={status} onChange={(e) => setStatus(e.target.value.replace(/\D/g, ""))} />
          </label>
        )}
        {(kind === "delay" || kind === "timeout") && (
          <label className="grid gap-1 text-[12px] text-muted">
            Delay (ms)
            <input className="w-24 rounded-base border border-line bg-bg px-2 py-1.5 text-ui" inputMode="numeric" value={delay} onChange={(e) => setDelay(e.target.value.replace(/\D/g, ""))} />
          </label>
        )}
        <Button type="submit" disabled={create.isPending}>
          {create.isPending ? "Adding…" : "Add fault"}
        </Button>
      </div>
      <p className="mt-2 text-[12px] text-muted">A new fault starts switched off.</p>
    </form>
  );
}

function Presets({ mocks, onDone, onError }: { mocks: MockOption[]; onDone: () => void; onError: (e: unknown) => void }) {
  const [mockId, setMockId] = React.useState("");
  const [pending, setPending] = React.useState<FaultPresetName | null>(null);
  const rules = useQuery({ queryKey: ["fault-presets"], queryFn: ({ signal }) => fetchFaultPresets(signal), staleTime: Infinity });
  const target = mockId || mocks[0]?.id;
  const apply = useMutation({
    mutationFn: (p: FaultPresetName) => applyFaultPreset(target!, p),
    onSuccess: () => {
      setPending(null);
      onDone();
    },
    onError,
  });

  if (mocks.length === 0) return null;
  const detail = pending ? rules.data?.presets?.[pending] ?? [] : [];
  return (
    <section className="mt-4 max-w-[980px] border border-line p-3" aria-label="Fault presets">
      <h2 className="mb-2 text-ui font-semibold">Presets</h2>
      <div className="flex flex-wrap items-end gap-3">
        <label className="grid gap-1 text-[12px] text-muted">
          Mock
          <Select value={target} onChange={(e) => setMockId(e.target.value)}>
            {mocks.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name}
              </option>
            ))}
          </Select>
        </label>
        {PRESETS.map((p) => (
          <Button key={p.name} variant="secondary" title={p.blurb} onClick={() => setPending(p.name)} aria-pressed={pending === p.name}>
            {p.label}
          </Button>
        ))}
      </div>
      {pending && (
        <div className="mt-3" role="group" aria-label="Confirm preset">
          <p className="text-muted">This will:</p>
          <ul className="mt-1 list-disc pl-5">
            {detail.map((r, i) => (
              <li key={i}>{r.label}</li>
            ))}
          </ul>
          <div className="mt-2 flex gap-2">
            <Button disabled={apply.isPending} onClick={() => apply.mutate(pending)}>
              {apply.isPending ? "Applying…" : "Apply preset"}
            </Button>
            <Button variant="ghost" onClick={() => setPending(null)}>
              Cancel
            </Button>
          </div>
        </div>
      )}
    </section>
  );
}

function describeProfile(p: NonNullable<Definition["endpoints"][number]["faults"]>): string {
  const kinds = [...new Set(p.steps.filter((s) => s.kind !== "none").map((s) => KIND_TEXT[s.kind] ?? s.kind))];
  return `${kinds.join(", ")}, ${p.mode === "probability" ? "chosen by weight" : "in sequence"}`;
}
