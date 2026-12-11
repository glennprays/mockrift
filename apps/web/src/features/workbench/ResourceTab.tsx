import * as React from "react";
import { AgentNote } from "./AgentNote";
import { useQuery, useQueryClient } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { DurationInput } from "@/components/ui/duration-input";
import { Input } from "@/components/ui/input";
import { Select } from "@/components/ui/combo";
import { cn } from "@/lib/utils";
import {
  createItem,
  createItems,
  fetchMock,
  listCrudEndpoints,
  listRecords,
  listSessions,
  saveItem,
  SaveError,
  type FieldError,
  type Json,
  type ResourceItem,
} from "@/lib/v2";
import { isDirtyTab, useWorkspace, type ResourceTab as Tab } from "@/shell/workspace";
import { useAuth } from "@/shell/auth";
import { ChangesDialog, ConflictDialog, ResetDialog, type ResetDetail } from "./SaveFlow";
import { ErrorLine, FieldErrorsProvider, useFieldError, useFieldErrors } from "./fields";

type Sub = "records" | "states" | "endpoints";
type Conflict = { kind: "conflict"; by: string; at: string; revision: number; theirs: ResourceItem };
type Held = Conflict | { kind: "changes"; back: Conflict } | { kind: "reset"; details: ResetDetail[] };

function ago(iso: string): string {
  const mins = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 60000));
  return mins < 1 ? "just now" : mins === 1 ? "1 min ago" : `${mins} min ago`;
}

export function ResourceTabView({ tab }: { tab: Tab }) {
  const workspace = useWorkspace();
  const auth = useAuth();
  const queryClient = useQueryClient();
  const draft = tab.draft;
  const [sub, setSub] = React.useState<Sub>("records");
  const [errors, setErrors] = React.useState<FieldError[]>([]);
  const [held, setHeld] = React.useState<Held | null>(null);
  const [saveError, setSaveError] = React.useState<string | undefined>();
  const dirty = isDirtyTab(tab);
  const view = useQuery({ queryKey: ["v2", "mock", tab.mockId], queryFn: ({ signal }) => fetchMock(tab.mockId, signal) });
  const mock = view.data?.mock;
  const update = (fn: (r: ResourceItem) => ResourceItem) => workspace.updateResource(tab.id, fn);

  async function persist(flags: { force?: boolean; confirmReset?: boolean } = {}) {
    setSaveError(undefined);
    try {
      const out = tab.itemId === null ? await createItem(tab.mockId, "resource", draft, flags) : await saveItem(tab.mockId, "resource", tab.itemId, tab.base, draft, flags);
      const item = out.item as unknown as ResourceItem & { id: string };
      workspace.markResourceSaved(tab.id, { itemId: item.id, item, base: out.revision });
      setErrors([]);
      setHeld(null);
      await queryClient.invalidateQueries({ queryKey: ["v2"] });
    } catch (e) {
      if (!(e instanceof SaveError)) {
        setSaveError("Could not reach the server. Your changes are kept in this tab.");
        return;
      }
      if (e.code === "VALIDATION") {
        setErrors(e.fields);
        setHeld(null);
      } else if (e.code === "SAVE_CONFLICT") {
        const d = e.details[0] as { item: ResourceItem; revision: number; by: string; at: string };
        setHeld({ kind: "conflict", by: d.by, at: d.at, revision: d.revision, theirs: d.item });
      } else if (e.code === "RESET_REQUIRED") {
        setHeld({ kind: "reset", details: e.details as unknown as ResetDetail[] });
      } else {
        setSaveError(e.message);
      }
    }
  }

  React.useEffect(() => {
    function onKey(e: KeyboardEvent) {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "s") {
        e.preventDefault();
        if (!auth.offline) void persist();
      }
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

  return (
    <FieldErrorsProvider value={errors}>
      <div className="flex min-h-0 flex-1 flex-col" data-testid="resource-tab">
        <div className="flex flex-wrap items-center gap-2 px-4 pt-2.5">
          <span className="text-muted">{mock?.name ?? ""} /</span>
          <b className="font-semibold">{draft.name || "New resource"}</b>
          <span className="text-muted">resource</span>
          <span className="ml-auto" />
          <Button variant="default" onClick={() => void persist()} disabled={auth.offline || (!dirty && tab.itemId !== null)} aria-keyshortcuts="Control+S">
            Save
          </Button>
        </div>
        {tab.note?.kind === "agent" && (
          <div className="mx-4 mt-2.5">
            <AgentNote />
          </div>
        )}
        <NameField draft={draft} update={update} tabKey={tab.id} />
        <div className="mt-2.5 flex gap-[18px] border-b border-line px-4" role="tablist" aria-label="Resource sections">
          {(["records", "states", "endpoints"] as Sub[]).map((s) => (
            <button key={s} type="button" role="tab" aria-selected={sub === s} onClick={() => setSub(s)} className={cn("-mb-px border-b-2 pb-2", sub === s ? "border-accent-line text-ink" : "border-transparent text-muted")}>
              {s === "records" ? "Records" : s === "states" ? "States" : "Endpoints"}
            </button>
          ))}
        </div>
        <div className="min-h-0 flex-1 overflow-auto">
          {sub === "records" && <RecordsPane tab={tab} update={update} />}
          {sub === "states" && <StatesPane tab={tab} update={update} endpoints={view.data?.endpoints ?? []} />}
          {sub === "endpoints" && <EndpointsPane tab={tab} />}
        </div>
        {saveError && (
          <p role="alert" className="border-t border-line px-4 py-1.5 text-del">
            {saveError}
          </p>
        )}
      </div>
      {held?.kind === "conflict" && (
        <ConflictDialog
          by={held.by}
          ago={ago(held.at)}
          revision={held.revision}
          onClose={() => setHeld(null)}
          onViewChanges={() => setHeld({ kind: "changes", back: held })}
          onLoadTheirs={() => {
            workspace.markResourceSaved(tab.id, { itemId: tab.itemId!, item: held.theirs, base: held.revision });
            setHeld(null);
          }}
          onKeepMine={() => void persist({ force: true })}
        />
      )}
      {held?.kind === "changes" && <ChangesDialog live={held.back.theirs} mine={draft} onClose={() => setHeld(held.back)} />}
      {held?.kind === "reset" && <ResetDialog details={held.details} busy={false} onClose={() => setHeld(null)} onConfirm={() => void persist({ confirmReset: true })} />}
    </FieldErrorsProvider>
  );
}

function NameField({ draft, update, tabKey }: { draft: ResourceItem; update: (f: (r: ResourceItem) => ResourceItem) => void; tabKey: string }) {
  const error = useFieldError("name");
  return (
    <div className="px-4 pt-2.5">
      <label htmlFor={`${tabKey}-name`} className="sr-only">
        Resource name
      </label>
      <Input id={`${tabKey}-name`} value={draft.name} placeholder="Name, for example transfers" aria-invalid={error ? true : undefined} onChange={(e) => update((r) => ({ ...r, name: e.target.value }))} className="max-w-[360px] font-mono text-mono" />
      <ErrorLine id="name-err" message={error} />
    </div>
  );
}

// ---- Records ---------------------------------------------------------------------------------------------------

type View = "initial" | string;

function RecordsPane({ tab, update }: { tab: Tab; update: (f: (r: ResourceItem) => ResourceItem) => void }) {
  const [view, setView] = React.useState<View>("initial");
  const sessions = useQuery({ queryKey: ["v2", "sessions", tab.mockId], queryFn: ({ signal }) => listSessions(tab.mockId, signal), refetchInterval: 5000 });
  const live = useQuery({
    queryKey: ["v2", "records", tab.mockId, view, tab.itemId],
    queryFn: ({ signal }) => listRecords(tab.mockId, view, tab.itemId!, signal),
    enabled: view !== "initial" && tab.itemId !== null,
    refetchInterval: 3000,
  });
  const options = [{ value: "initial", label: "Initial data" }, ...(sessions.data?.items ?? []).map((s) => ({ value: s.key, label: s.key === "shared" ? "Live: shared" : `Live: ${s.key}` }))];
  return (
    <div className="grid gap-3 px-4 py-3" data-testid="records-pane">
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-muted">Records</span>
        <Select label="Records view" value={view} options={options} onChange={setView} className="w-56" />
        {view === "initial" && (
          <Button size="sm" onClick={() => update((r) => ({ ...r, initialRecords: [...r.initialRecords, { id: "" }] }))}>
            + Add record
          </Button>
        )}
      </div>
      {view === "initial" ? <InitialTable tab={tab} update={update} /> : <LiveTable rows={live.data?.items ?? []} loading={live.isPending} />}
    </div>
  );
}

function columnsOf(rows: Array<Record<string, Json>>, skip: string[] = []): string[] {
  const cols: string[] = [];
  for (const r of rows) for (const k of Object.keys(r)) if (!cols.includes(k) && !skip.includes(k)) cols.push(k);
  return cols;
}

function InitialTable({ tab, update }: { tab: Tab; update: (f: (r: ResourceItem) => ResourceItem) => void }) {
  const rows = tab.draft.initialRecords;
  const errors = useFieldErrors("initialRecords");
  const [extra, setExtra] = React.useState<string[]>([]);
  const cols = ["id", ...columnsOf(rows, ["id"]), ...extra.filter((c) => c !== "id")].filter((c, i, a) => a.indexOf(c) === i);
  function set(i: number, key: string, text: string) {
    update((r) => ({
      ...r,
      initialRecords: r.initialRecords.map((row, j) => {
        if (j !== i) return row;
        const next = { ...row };
        if (text === "") delete next[key];
        else next[key] = parseCell(text);
        if (key === "id") next.id = text;
        return next;
      }),
    }));
  }
  return (
    <div className="grid gap-2">
      {rows.length === 0 ? (
        <p className="text-muted">No initial records. Every session starts empty.</p>
      ) : (
        <div className="max-w-full overflow-x-auto rounded-base border border-line" role="table" aria-label="Initial records">
          <div role="row" className="grid border-b border-line bg-bar text-[12px] text-muted" style={{ gridTemplateColumns: `repeat(${cols.length}, minmax(120px, 1fr)) 32px` }}>
            {cols.map((c) => (
              <span key={c} role="columnheader" className="px-2.5 py-2">
                {c}
              </span>
            ))}
            <span />
          </div>
          {rows.map((row, i) => (
            <div key={i} role="row" className="grid border-b border-line last:border-b-0" style={{ gridTemplateColumns: `repeat(${cols.length}, minmax(120px, 1fr)) 32px` }}>
              {cols.map((c) => (
                <input
                  key={c}
                  aria-label={`${c} of record ${i + 1}`}
                  value={cellText(row[c])}
                  placeholder={c === "id" ? "generated" : ""}
                  onChange={(e) => set(i, c, e.target.value)}
                  className="border-r border-line bg-transparent px-2.5 py-1.5 font-mono text-mono placeholder:text-faint"
                />
              ))}
              <button type="button" aria-label={`Remove record ${i + 1}`} className="text-faint hover:text-ink" onClick={() => update((r) => ({ ...r, initialRecords: r.initialRecords.filter((_, j) => j !== i) }))}>
                ×
              </button>
            </div>
          ))}
        </div>
      )}
      <AddColumn onAdd={(name) => setExtra((x) => [...x, name])} />
      {errors.map((m, i) => (
        <p key={i} role="alert" className="text-small text-del">
          {m}
        </p>
      ))}
      <p className="text-muted">Every session starts from this data. Changing it asks before clearing live data.</p>
    </div>
  );
}

function AddColumn({ onAdd }: { onAdd: (name: string) => void }) {
  const [name, setName] = React.useState("");
  return (
    <form
      className="flex items-center gap-1.5"
      onSubmit={(e) => {
        e.preventDefault();
        if (name.trim()) onAdd(name.trim());
        setName("");
      }}
    >
      <Input aria-label="New field name" value={name} placeholder="New field" onChange={(e) => setName(e.target.value)} className="w-40 font-mono text-mono" />
      <Button size="sm" type="submit" disabled={name.trim() === ""}>
        Add field
      </Button>
    </form>
  );
}

function cellText(v: Json | undefined): string {
  return v === undefined || v === null ? "" : typeof v === "string" ? v : JSON.stringify(v);
}
function parseCell(text: string): Json {
  if (/^-?\d+(\.\d+)?$/.test(text) || text === "true" || text === "false") return JSON.parse(text) as Json;
  return text;
}

function LiveTable({ rows, loading }: { rows: Array<Record<string, Json>>; loading: boolean }) {
  const cols = ["id", "state", ...columnsOf(rows, ["id", "state", "createdAt", "updatedAt", "callbackUrl"])];
  if (loading) return <p className="text-muted">Loading</p>;
  if (rows.length === 0) return <p className="text-muted">No records in this session yet.</p>;
  return (
    <div className="max-w-full overflow-x-auto rounded-base border border-line" role="table" aria-label="Live records">
      <div role="row" className="grid border-b border-line bg-bar text-[12px] text-muted" style={{ gridTemplateColumns: `repeat(${cols.length}, minmax(120px, 1fr))` }}>
        {cols.map((c) => (
          <span key={c} role="columnheader" className="px-2.5 py-2">
            {c}
          </span>
        ))}
      </div>
      {rows.map((r, i) => (
        <div key={i} role="row" className="grid border-b border-line last:border-b-0" style={{ gridTemplateColumns: `repeat(${cols.length}, minmax(120px, 1fr))` }}>
          {cols.map((c) => (
            <span key={c} role="cell" className="truncate px-2.5 py-1.5 font-mono text-mono">
              {cellText(r[c])}
            </span>
          ))}
        </div>
      ))}
    </div>
  );
}

// ---- States ----------------------------------------------------------------------------------------------------

type Change = ResourceItem["stateChanges"][number];

function StatesPane({ tab, update, endpoints }: { tab: Tab; update: (f: (r: ResourceItem) => ResourceItem) => void; endpoints: Array<{ id?: string; method: string; path: string }> }) {
  const draft = tab.draft;
  const [newState, setNewState] = React.useState("");
  const initialError = useFieldError("initialState");
  const statesError = useFieldErrors("states");
  const stateOptions = draft.states.map((s) => ({ value: s, label: s }));
  function addState() {
    const name = newState.trim().toUpperCase();
    if (!name || draft.states.includes(name)) return;
    update((r) => ({ ...r, states: [...r.states, name], initialState: r.initialState ?? name }));
    setNewState("");
  }
  function removeState(s: string) {
    update((r) => {
      const states = r.states.filter((x) => x !== s);
      return { ...r, states, initialState: r.initialState === s ? (states[0] ?? null) : r.initialState, stateChanges: r.stateChanges.filter((c) => c.from !== s && c.to !== s) };
    });
  }
  function addChange() {
    const [from, to] = [draft.states[0], draft.states[1] ?? draft.states[0]];
    if (!from || !to) return;
    update((r) => ({ ...r, stateChanges: [...r.stateChanges, { from, to, trigger: { type: "after", afterMs: 10_000 }, emits: null }] }));
  }
  const setChange = (i: number, patch: Partial<Change>) => update((r) => ({ ...r, stateChanges: r.stateChanges.map((c, j) => (j === i ? { ...c, ...patch } : c)) }));
  return (
    <div className="grid max-w-[900px] gap-3 px-4 py-3" data-testid="states-pane">
      <div className="grid gap-1.5">
        <span className="font-semibold">States</span>
        <div className="flex flex-wrap items-center gap-1.5">
          {draft.states.map((s) => (
            <span key={s} className="inline-flex items-center gap-1 rounded-base border border-line px-2 py-0.5 font-mono text-mono">
              {s}
              <button type="button" aria-label={`Remove state ${s}`} className="text-faint hover:text-ink" onClick={() => removeState(s)}>
                ×
              </button>
            </span>
          ))}
          <form
            className="flex items-center gap-1.5"
            onSubmit={(e) => {
              e.preventDefault();
              addState();
            }}
          >
            <Input aria-label="New state" value={newState} placeholder="NEW STATE" onChange={(e) => setNewState(e.target.value)} className="w-40 font-mono text-mono" />
            <Button size="sm" type="submit" disabled={newState.trim() === ""}>
              Add state
            </Button>
          </form>
        </div>
        {statesError.map((m, i) => (
          <p key={i} role="alert" className="text-small text-del">
            {m}
          </p>
        ))}
      </div>
      {draft.states.length > 0 && (
        <div className="flex items-center gap-2">
          <span className="text-muted">Starting state</span>
          <Select label="Starting state" value={draft.initialState ?? ""} options={stateOptions} onChange={(v) => update((r) => ({ ...r, initialState: v }))} className="w-48" invalid={!!initialError} />
          <ErrorLine id="initial-err" message={initialError} />
        </div>
      )}
      <div className="grid gap-1.5">
        <span className="font-semibold">State changes</span>
        {draft.stateChanges.length === 0 && <p className="text-muted">{draft.states.length < 2 ? "Add at least two states to describe a change." : "No state changes. Records stay where they start."}</p>}
        {draft.stateChanges.map((c, i) => (
          <ChangeRow key={c.id ?? i} i={i} change={c} states={stateOptions} endpoints={endpoints} onChange={(p) => setChange(i, p)} onRemove={() => update((r) => ({ ...r, stateChanges: r.stateChanges.filter((_, j) => j !== i) }))} />
        ))}
        <div>
          <Button size="sm" onClick={addChange} disabled={draft.states.length < 1}>
            + Add state change
          </Button>
        </div>
      </div>
    </div>
  );
}

function ChangeRow({ i, change, states, endpoints, onChange, onRemove }: {
  i: number;
  change: Change;
  states: Array<{ value: string; label: string }>;
  endpoints: Array<{ id?: string; method: string; path: string }>;
  onChange: (p: Partial<Change>) => void;
  onRemove: () => void;
}) {
  const at = `stateChanges[${i}]`;
  const errors = useFieldErrors(at);
  const trigger = change.trigger;
  return (
    <div className="grid gap-1 rounded-base border border-line p-2" role="group" aria-label={`State change ${i + 1}`}>
      <div className="flex flex-wrap items-center gap-2">
        <Select label="From" value={change.from} options={states} onChange={(v) => onChange({ from: v })} className="w-36" />
        <span className="text-muted">to</span>
        <Select label="To" value={change.to} options={states} onChange={(v) => onChange({ to: v })} className="w-36" />
        <Select
          label="When"
          value={trigger.type}
          options={[{ value: "after", label: "After a time" }, { value: "call", label: "On a call" }, { value: "scenario", label: "When a scenario says so" }]}
          onChange={(v) => onChange({ trigger: v === "after" ? { type: "after", afterMs: 10_000 } : v === "call" ? { type: "call", endpointId: endpoints[0]?.id ?? "" } : { type: "scenario" } })}
          className="w-52"
        />
        {trigger.type === "after" && <DurationInput label="After" valueMs={trigger.afterMs} max={7 * 86_400_000} onChange={(ms) => onChange({ trigger: { type: "after", afterMs: ms } })} className="w-24" />}
        {trigger.type === "call" && (
          <Select label="Call" value={trigger.endpointId} options={endpoints.map((e) => ({ value: e.id!, label: `${e.method} ${e.path}` }))} onChange={(v) => onChange({ trigger: { type: "call", endpointId: v } })} className="w-56" />
        )}
        <Input aria-label="Event sent" value={change.emits ?? ""} placeholder="event, for example transfer.completed" onChange={(e) => onChange({ emits: e.target.value === "" ? null : e.target.value })} className="w-64 font-mono text-mono" />
        <button type="button" aria-label={`Remove state change ${i + 1}`} className="px-1 text-faint hover:text-ink" onClick={onRemove}>
          ×
        </button>
      </div>
      {errors.map((m, k) => (
        <p key={k} role="alert" className="text-small text-del">
          {m}
        </p>
      ))}
    </div>
  );
}

// ---- Endpoints -------------------------------------------------------------------------------------------------

function EndpointsPane({ tab }: { tab: Tab }) {
  const workspace = useWorkspace();
  const queryClient = useQueryClient();
  const [picked, setPicked] = React.useState<Record<string, boolean>>({});
  const [busy, setBusy] = React.useState(false);
  const [error, setError] = React.useState<string | undefined>();
  const view = useQuery({ queryKey: ["v2", "mock", tab.mockId], queryFn: ({ signal }) => fetchMock(tab.mockId, signal) });
  const crud = useQuery({
    queryKey: ["v2", "crud", tab.mockId, tab.itemId, view.data?.currentRevision],
    queryFn: ({ signal }) => listCrudEndpoints(tab.mockId, tab.itemId!, signal),
    enabled: tab.itemId !== null,
  });
  const used = (view.data?.endpoints ?? []).filter((e) => e.data.resourceId === tab.itemId);
  const missing = (crud.data?.items ?? []).filter((c) => !c.exists);
  async function addPicked() {
    setBusy(true);
    setError(undefined);
    try {
      const items = missing.filter((m) => picked[m.key] !== false).map((m) => ({ kind: "endpoint" as const, item: m.item }));
      if (items.length > 0) await createItems(tab.mockId, items);
      setPicked({});
      await queryClient.invalidateQueries({ queryKey: ["v2"] });
    } catch (e) {
      setError(e instanceof SaveError ? e.message : "Could not reach the server.");
    } finally {
      setBusy(false);
    }
  }
  if (tab.itemId === null) return <p className="px-4 py-3 text-muted">Save the resource first. Then it can offer its CRUD endpoints.</p>;
  return (
    <div className="grid max-w-[820px] gap-3 px-4 py-3" data-testid="endpoints-pane">
      <div className="grid gap-1">
        <span className="font-semibold">Endpoints that use {tab.draft.name}</span>
        {used.length === 0 && <p className="text-muted">None yet.</p>}
        {used.map((e) => (
          <button key={e.id} type="button" className="flex items-center gap-2 py-0.5 text-left hover:text-ink" onClick={() => workspace.openEndpoint({ mockId: tab.mockId, itemId: e.id!, item: e, base: view.data!.currentRevision })}>
            <span className="w-12 font-mono text-small font-medium text-muted">{e.method}</span>
            <span className="font-mono text-mono">{e.path}</span>
          </button>
        ))}
      </div>
      {missing.length > 0 && (
        <div className="grid gap-1.5">
          <span className="font-semibold">Add the missing CRUD endpoints</span>
          {missing.map((m) => (
            <label key={m.key} className="flex items-center gap-2">
              <button type="button" role="switch" aria-checked={picked[m.key] !== false} aria-label={`Add ${m.item.method} ${m.item.path}`} className="mr-switch" onClick={() => setPicked((p) => ({ ...p, [m.key]: p[m.key] === false }))} />
              <span className="w-14 font-mono text-small font-medium text-muted">{m.item.method}</span>
              <span className="font-mono text-mono">{m.item.path}</span>
              <span className="text-muted">{m.item.name}</span>
            </label>
          ))}
          <div>
            <Button variant="default" disabled={busy || missing.every((m) => picked[m.key] === false)} onClick={() => void addPicked()}>
              Add endpoints
            </Button>
          </div>
        </div>
      )}
      {missing.length === 0 && used.length > 0 && <p className="text-muted">Every CRUD endpoint exists.</p>}
      {error && (
        <p role="alert" className="text-del">
          {error}
        </p>
      )}
    </div>
  );
}

