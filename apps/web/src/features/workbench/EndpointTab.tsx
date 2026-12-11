import * as React from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/combo";
import { clock, methodClass } from "@/lib/format";
import { parseCurl } from "@/lib/curl";
import { cn } from "@/lib/utils";
import {
  createItem,
  createMock,
  fetchMock,
  listCalls,
  fetchStatus,
  resetSession,
  listMocks,
  saveItem,
  sendPreview,
  timeLeft,
  type Activation,
  type ScenarioItem,
  sentence,
  SaveError,
  type EndpointItem,
  type FieldError,
  type Json,
  type MockCall,
  type PreviewResult,
} from "@/lib/v2";
import { useServerInfo, mockUrl } from "@/shell/ServerInfo";
import { isDirtyTab, useWorkspace, type EndpointTab as Tab } from "@/shell/workspace";
import { useAuth } from "@/shell/auth";
import { ChangesDialog, ConflictDialog, ResetDialog, SaveToDialog, type ResetDetail } from "./SaveFlow";
import { ResponsesEditor, statusColor } from "./ResponsesEditor";
import { DataEditor, IdempotencyEditor } from "./DataEditor";
import { FieldErrorsProvider, useFieldError } from "./fields";

const METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"].map((m) => ({ value: m, label: m }));

function ago(iso: string): string {
  const mins = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 60000));
  return mins < 1 ? "just now" : mins === 1 ? "1 min ago" : `${mins} min ago`;
}

type Held =
  | { kind: "save-to" }
  | { kind: "conflict"; by: string; at: string; revision: number; theirs: EndpointItem }
  | { kind: "reset"; details: ResetDetail[]; force: boolean }
  | { kind: "changes"; theirs: EndpointItem };

/** One endpoint tab: crumb, request bar, one sentence, Responses, and the lower pane with Result and Traffic. */
export function EndpointTabView({ tab }: { tab: Tab }) {
  const workspace = useWorkspace();
  const queryClient = useQueryClient();
  const auth = useAuth();
  const info = useServerInfo();
  const draft = tab.draft;
  const [errors, setErrors] = React.useState<FieldError[]>([]);
  const [held, setHeld] = React.useState<Held | null>(null);
  const [saveError, setSaveError] = React.useState<string | undefined>();
  const [result, setResult] = React.useState<PreviewResult | null>(null);
  const [sendError, setSendError] = React.useState<string | null>(null);
  const [sub, setSub] = React.useState<"responses" | "data" | "scenarios" | "idem">("responses");
  const offline = auth.offline;
  const dirty = isDirtyTab(tab);

  const mocks = useQuery({ queryKey: ["v2", "mocks"], queryFn: ({ signal }) => listMocks(signal) });
  const mockView = useQuery({
    queryKey: ["v2", "mock", tab.mockId],
    queryFn: ({ signal }) => fetchMock(tab.mockId!, signal),
    enabled: tab.mockId !== null,
  });
  const mock = mockView.data?.mock;
  const resources = mockView.data?.resources ?? [];
  const slug = mock?.slug ?? "";
  const host = tab.mockId ? mockUrl(info.data?.listenerBaseUrl, slug) : "";

  const update = (next: EndpointItem) => workspace.updateDraft(tab.id, () => next);

  // ---- Send -------------------------------------------------------------------------------------------------
  const send = useMutation({
    mutationFn: async () => {
      const example = (draft.responses.find((r) => r.rule === null) ?? draft.responses[0])?.exampleRequest;
      return sendPreview({
        mockId: tab.mockId,
        endpointId: tab.itemId,
        endpoint: draft,
        request: {
          method: draft.method,
          path: samplePath(draft.path),
          headers: example?.headers ?? {},
          body: example?.body ?? undefined,
        },
      });
    },
    onSuccess: (r) => {
      setResult(r);
      setSendError(null);
      setErrors([]);
      if (tab.mockId) void queryClient.invalidateQueries({ queryKey: ["v2", "calls", tab.mockId] });
    },
    onError: (e) => {
      if (e instanceof SaveError && e.fields.length > 0) setErrors(e.fields);
      setSendError(e instanceof SaveError ? e.message : "Could not reach the server.");
    },
  });

  // ---- Save -------------------------------------------------------------------------------------------------
  async function persist(mockId: string, flags: { force?: boolean; confirmReset?: boolean } = {}) {
    setSaveError(undefined);
    try {
      const view = tab.mockId === mockId ? mockView.data : await fetchMock(mockId);
      const out =
        tab.itemId === null
          ? await createItem(mockId, "endpoint", draft, flags)
          : await saveItem(mockId, "endpoint", tab.itemId, tab.base, draft, flags);
      const item = out.item as unknown as EndpointItem & { id: string };
      workspace.markSaved(tab.id, { mockId, itemId: item.id, item, base: out.revision });
      setErrors([]);
      setHeld(null);
      void view;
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
        const d = e.details[0] as { item: EndpointItem; revision: number; by: string; at: string };
        setHeld({ kind: "conflict", by: d.by, at: d.at, revision: d.revision, theirs: d.item });
      } else if (e.code === "RESET_REQUIRED") {
        setHeld({ kind: "reset", details: e.details as unknown as ResetDetail[], force: !!flags.force });
      } else {
        setSaveError(e.message);
        setHeld(null);
      }
    }
  }

  const saveTo = useMutation({
    mutationFn: async (target: { mockId: string } | { name: string; slug: string }) => {
      let mockId: string;
      if ("mockId" in target) mockId = target.mockId;
      else mockId = (await createMock(target.name, target.slug)).mock.id;
      await persist(mockId);
    },
  });

  function save() {
    if (offline) return;
    if (tab.mockId === null) setHeld({ kind: "save-to" });
    else void persist(tab.mockId);
  }

  // Ctrl+S saves, Ctrl+Enter sends, only while this tab is on screen.
  React.useEffect(() => {
    function onKey(e: KeyboardEvent) {
      if (!(e.ctrlKey || e.metaKey)) return;
      if (e.key.toLowerCase() === "s") {
        e.preventDefault();
        save();
      } else if (e.key === "Enter") {
        e.preventDefault();
        if (!offline) send.mutate();
      }
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

  // ---- request bar ------------------------------------------------------------------------------------------
  function onPath(text: string) {
    if (text.trim().startsWith("curl")) {
      const parsed = parseCurl(text, host || undefined);
      if (parsed) {
        update({
          ...draft,
          method: METHODS.some((m) => m.value === parsed.method) ? parsed.method : draft.method,
          path: parsed.path.split("?")[0] ?? "",
          // the pasted body and headers become the first response's example request
          responses: draft.responses.map((r, i) =>
            i === 0 ? { ...r, exampleRequest: { headers: parsed.headers, body: parsed.body as Json } } : r,
          ),
        });
        return;
      }
    }
    update({ ...draft, path: text });
  }
  const calls = useQuery({
    queryKey: ["v2", "calls", tab.mockId, tab.itemId],
    queryFn: ({ signal }) => listCalls(tab.mockId!, { endpointId: tab.itemId ?? undefined, limit: 30 }, signal),
    enabled: tab.mockId !== null && tab.itemId !== null,
    refetchInterval: 3000,
  });

  const theirsText = held && (held.kind === "conflict" || held.kind === "changes") ? JSON.stringify(strip(held.theirs), null, 2) : "";
  const fromAgent = tab.note?.kind === "agent";
  const status = useQuery({ queryKey: ["v2", "status"], queryFn: ({ signal }) => fetchStatus(signal), enabled: tab.mockId !== null, refetchInterval: 15000 });
  const touching = (mockView.data?.scenarios ?? []).filter((s) => tab.itemId !== null && s.effects.some((e) => e.target.endpointId === tab.itemId));
  const resetPreview = useMutation({
    mutationFn: async () => {
      if (!tab.mockId || !result) return;
      await resetSession(tab.mockId, result.sessionKey);
    },
    onSuccess: () => {
      setResult(null);
      setSendError(null);
      if (tab.mockId) void queryClient.invalidateQueries({ queryKey: ["v2", "calls", tab.mockId] });
    },
  });
  const crumb = tab.mockId === null ? "Not saved to a mock yet" : `${mock?.name ?? ""} /`;

  return (
    <FieldErrorsProvider value={errors}>
      <div className="flex min-h-0 flex-1 flex-col" data-testid="endpoint-tab">
        <div className="flex flex-wrap items-center gap-2 px-4 pt-2.5">
          <span className="text-muted" data-testid="crumb">
            {crumb}
          </span>
          {tab.mockId !== null && <b className="font-semibold">{draft.name || `${draft.method} ${draft.path}`}</b>}
          <span className="ml-auto" />
          {tab.mockId !== null && (
            <Button onClick={() => workspace.openMock(tab.mockId!, "history")}>History</Button>
          )}
          <Button variant="default" onClick={save} disabled={offline || (!dirty && tab.itemId !== null)} aria-keyshortcuts="Control+S">
            Save
          </Button>
        </div>

        <div className="relative mx-4 mt-2.5 flex rounded-base border border-line bg-field" role="group" aria-label="Request">
          {tab.mockId === null ? (
            <div className="flex w-[104px] items-stretch border-r border-line">
              <Select label="Method" value={draft.method} options={METHODS} onChange={(v) => update({ ...draft, method: v })} className="w-full [&>button]:h-full [&>button]:border-0 [&>button]:bg-transparent [&>button]:font-mono [&>button]:font-medium" />
            </div>
          ) : (
            <span className={cn("flex items-center border-r border-line px-2.5 font-mono font-medium", methodClass(draft.method))}>{draft.method}</span>
          )}
          {host && <span className="hidden items-center pl-2.5 font-mono text-faint min-[900px]:flex">{host}</span>}
          <input
            aria-label="Path"
            value={draft.path}
            placeholder="/path, or paste a cURL command"
            onChange={(e) => onPath(e.target.value)}
            onPaste={(e) => {
              const text = e.clipboardData.getData("text");
              if (text.trim().startsWith("curl")) {
                e.preventDefault();
                onPath(text);
              }
            }}
            className="min-w-0 flex-1 bg-transparent px-2.5 py-2 font-mono text-[13px] outline-none"
          />
          {tab.mockId !== null && (
            <Button className="rounded-none border-l border-line" onClick={() => void navigator.clipboard?.writeText(`${host}${draft.path}`)}>
              Copy URL
            </Button>
          )}
          <Button variant="default" className="rounded-l-none" onClick={() => send.mutate()} disabled={offline || send.isPending} aria-keyshortcuts="Control+Enter">
            Send
          </Button>
        </div>
        <PathError />

        <p className="max-w-[110ch] px-4 pt-2 text-muted" data-testid="sentence">
          {tab.note?.kind === "call" ? tab.note.text : sentence(draft, resources)}
        </p>

        <div className="mt-2.5 flex gap-[18px] overflow-x-auto border-b border-line px-4" role="tablist" aria-label="Endpoint sections">
          <SubTab label="Responses" count={draft.responses.length} selected={sub === "responses"} onClick={() => setSub("responses")} />
          <SubTab label="Data" selected={sub === "data"} onClick={() => setSub("data")} />
          <SubTab label="Scenarios" count={touching.length || undefined} selected={sub === "scenarios"} onClick={() => setSub("scenarios")} />
          <SubTab label="Idempotency" selected={sub === "idem"} onClick={() => setSub("idem")} />
        </div>

        <div className="grid min-h-0 flex-1 grid-rows-[minmax(0,1fr)_minmax(170px,38%)]">
          <div className="overflow-auto">
            {sub === "responses" && <ResponsesEditor endpoint={draft} onChange={update} fromAgent={fromAgent} tabKey={tab.id} />}
            {sub === "data" && (
              <DataEditor
                endpoint={draft}
                resources={resources}
                onChange={update}
                tabKey={tab.id}
                onOpenResource={(id) => {
                  const r = resources.find((x) => x.id === id);
                  if (r && mockView.data) workspace.openResource({ mockId: tab.mockId!, itemId: id, item: r, base: mockView.data.currentRevision });
                }}
              />
            )}
            {sub === "scenarios" && (
              <ScenariosPane
                saved={tab.itemId !== null}
                scenarios={touching}
                activations={(status.data?.scenarios ?? []).filter((a) => a.mockId === tab.mockId)}
                onOpen={(s) => mockView.data && workspace.openScenario({ mockId: tab.mockId!, itemId: s.id!, item: s, base: mockView.data.currentRevision })}
              />
            )}
            {sub === "idem" && <IdempotencyEditor endpoint={draft} onChange={update} tabKey={tab.id} />}
          </div>
          <div className="grid min-h-0 grid-cols-2 border-t border-line max-[900px]:grid-cols-1">
            <ResultPane result={result} error={sendError} pending={send.isPending} onReset={tab.mockId && result ? () => resetPreview.mutate() : undefined} resetting={resetPreview.isPending} />
            <TrafficList calls={calls.data?.items ?? []} saved={tab.mockId !== null && tab.itemId !== null} url={`${host}${draft.path}`} />
          </div>
        </div>

        {saveError && (
          <p role="alert" className="border-t border-line px-4 py-1.5 text-del">
            {saveError}
          </p>
        )}
      </div>

      {held?.kind === "save-to" && (
        <SaveToDialog
          mocks={mocks.data?.items ?? []}
          busy={saveTo.isPending}
          error={saveError}
          onClose={() => setHeld(null)}
          onPick={(m) => saveTo.mutate({ mockId: m.id })}
          onCreate={(name, slug) => saveTo.mutate({ name, slug })}
        />
      )}
      {held?.kind === "conflict" && (
        <ConflictDialog
          by={held.by}
          ago={ago(held.at)}
          revision={held.revision}
          onClose={() => setHeld(null)}
          onViewChanges={() => setHeld({ kind: "changes", theirs: held.theirs })}
          onLoadTheirs={() => {
            workspace.markSaved(tab.id, { mockId: tab.mockId!, itemId: tab.itemId!, item: held.theirs, base: held.revision });
            setHeld(null);
          }}
          onKeepMine={() => void persist(tab.mockId!, { force: true })}
        />
      )}
      {held?.kind === "changes" && <ChangesDialog mine={JSON.stringify(strip(draft), null, 2)} theirs={theirsText} onClose={() => setHeld(null)} />}
      {held?.kind === "reset" && (
        <ResetDialog
          details={held.details}
          busy={false}
          onClose={() => setHeld(null)}
          onConfirm={() => void persist(tab.mockId!, { confirmReset: true, force: held.force })}
        />
      )}
    </FieldErrorsProvider>
  );
}

function PathError() {
  const path = useFieldError("path");
  const method = useFieldError("method");
  const m = path ?? method;
  return m ? (
    <p role="alert" className="px-4 pt-1 text-del">
      {m}
    </p>
  ) : null;
}

function SubTab({ label, count, selected, onClick }: { label: string; count?: number; selected?: boolean; onClick?: () => void }) {
  return (
    <button type="button" role="tab" aria-selected={selected} onClick={onClick} className={cn("-mb-px border-b-2 pb-2", selected ? "border-accent-line text-ink" : "border-transparent text-muted")}>
      {label}
      {count !== undefined && <small className="ml-1 text-[11px] text-muted">{count}</small>}
    </button>
  );
}

function ScenariosPane({ saved, scenarios, activations, onOpen }: { saved: boolean; scenarios: ScenarioItem[]; activations: Activation[]; onOpen: (s: ScenarioItem) => void }) {
  return (
    <div className="grid max-w-[900px] gap-2 px-4 py-3" data-testid="endpoint-scenarios">
      <p className="text-muted">Scenarios that change this endpoint. They are edited in the Scenarios tab of the mock.</p>
      {!saved && <p className="text-muted">Save this endpoint first; scenarios refer to saved endpoints.</p>}
      {saved && scenarios.length === 0 && <p className="text-muted">No scenario changes this endpoint.</p>}
      {scenarios.length > 0 && (
        <div className="rounded-base border border-line" role="list">
          {scenarios.map((s) => {
            const on = activations.find((a) => a.scenarioId === s.id);
            return (
              <div key={s.id} role="listitem" className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-3 border-t border-line px-3 py-2 first:border-t-0">
                <span>
                  <b className="font-medium">{s.name}</b>
                  <span className="block text-muted">
                    Mockrift-Scenario: <span className="font-mono text-mono">{s.slug}</span>
                    {on ? `, on for everyone, by ${on.by}, ${timeLeft(on.until)}` : ""}
                  </span>
                </span>
                <Button size="sm" onClick={() => onOpen(s)}>
                  Open scenario
                </Button>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}

function ResultPane({ result, error, pending, onReset, resetting }: { result: PreviewResult | null; error: string | null; pending: boolean; onReset?: () => void; resetting: boolean }) {
  return (
    <section className="flex min-h-0 flex-col" aria-label="Result">
      <div className="flex items-center gap-2.5 border-b border-line px-3.5 py-[7px]">
        <b className="font-semibold">Result</b>
        <span className="text-muted">Your preview data</span>
        <span className="ml-auto" />
        {onReset && (
          <Button size="sm" onClick={onReset} disabled={resetting}>
            Reset my preview data
          </Button>
        )}
        {result && (
          <>
            <span className={cn("font-mono text-mono", statusColor(result.status))} data-testid="result-status">
              {result.status}
            </span>
            <span className="font-mono text-mono text-muted">{result.timeMs} ms</span>
          </>
        )}
      </div>
      <div className="min-h-0 overflow-auto px-3.5 py-2">
        {pending && <p className="text-muted">Sending</p>}
        {error && (
          <p role="alert" className="text-del">
            {error}
          </p>
        )}
        {!pending && !error && !result && <p className="text-muted">Press Send to try this endpoint. Nothing is saved.</p>}
        {result && (
          <pre className="m-0 whitespace-pre-wrap break-words font-mono text-mono" data-testid="result-body">
            {pretty(result.body)}
          </pre>
        )}
      </div>
    </section>
  );
}

function TrafficList({ calls, saved, url }: { calls: MockCall[]; saved: boolean; url: string }) {
  return (
    <section className="flex min-h-0 flex-col border-l border-line max-[900px]:border-l-0 max-[900px]:border-t" aria-label="Traffic">
      <div className="flex items-center gap-2.5 border-b border-line px-3.5 py-[7px]">
        <b className="font-semibold">Traffic</b>
        <span className="text-muted">This endpoint, live</span>
      </div>
      <div className="min-h-0 overflow-auto px-3.5 py-1 font-mono text-[12px]">
        {calls.length === 0 && (
          <p className="py-1 font-sans text-[13px] text-muted" data-testid="traffic-empty">
            {saved ? (
              <>
                No calls yet. Send one, or call <span className="font-mono text-mono text-ink">{url}</span>.
              </>
            ) : (
              "Save this endpoint to see the calls it receives."
            )}
          </p>
        )}
        {calls.map((c) => (
          <div key={c.id} className="grid grid-cols-[62px_46px_1fr_40px_56px] items-center gap-2.5 border-b border-line py-[5px]">
            <span className="text-[11px] text-muted">{clock(c.at)}</span>
            <span className={methodClass(c.method)}>{c.method}</span>
            <span className="truncate">
              {c.preview ? "preview" : c.matched ? c.path : "no endpoint matched"}
              {(c.scenarios ?? []).length > 0 ? ` (${(c.scenarios ?? []).join(", ")})` : ""}
            </span>
            <span className={statusColor(c.status)}>{c.status}</span>
            <span className="text-right text-muted">{c.durationMs} ms</span>
          </div>
        ))}
      </div>
    </section>
  );
}

function pretty(body: string): string {
  try {
    return JSON.stringify(JSON.parse(body), null, 2);
  } catch {
    return body;
  }
}

/** Example values for path parameters so Send never asks for a form: /orders/{id} becomes /orders/1. */
export function samplePath(path: string): string {
  return path.replace(/\{[^}]+\}/g, "1") || "/";
}

function strip(item: EndpointItem): unknown {
  const { touchedRevision: _t, updatedBy: _u, updatedAt: _a, ...rest } = item;
  void _t;
  void _u;
  void _a;
  return rest;
}
