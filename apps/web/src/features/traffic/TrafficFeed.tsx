import * as React from "react";
import { useQuery } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { clock, errorText, methodClass, methodShort, statusClass } from "@/lib/format";
import { endpointFromCall, fetchCall, getDelivery, type EndpointItem, type Json, type TrafficRow } from "@/lib/v2";
import { useWorkspace } from "@/shell/workspace";

const GRID = "grid-cols-[64px_110px_92px_72px_1fr_90px_56px]";
const GRID_ONE = "grid-cols-[64px_72px_1fr_90px_56px]";
const KIND_TEXT: Record<string, string> = { call: "Call", state: "State", webhook: "Webhook" };

function describe(r: TrafficRow): string {
  if (r.kind === "call") return r.detail;
  if (r.kind === "state") return `${r.label} ${r.detail}`;
  return `${r.label} to ${r.detail}`;
}

function result(r: TrafficRow): { text: string; cls: string } {
  if (r.kind === "call") return { text: String(r.code ?? ""), cls: statusClass(r.code ?? 0) };
  if (r.kind === "webhook") {
    const bad = r.state === "DEAD";
    const text = r.state === "DONE" ? "Delivered" : bad ? "Failed" : r.state === "CANCELLED" ? "Cancelled" : r.state === "NONE" ? "No receiver" : "Waiting";
    return { text, cls: bad ? "text-del" : r.state === "DONE" ? "text-get" : "text-muted" };
  }
  return { text: "Done", cls: "text-muted" };
}

export const rowId = (r: TrafficRow) => `${r.kind}:${r.key}`;

/** Time-ordered rows with a text kind on each; a row opens its detail. Scenario effects name the scenario. */
export function TrafficFeed({ rows, withMock, selected, onSelect }: { rows: TrafficRow[]; withMock: boolean; selected: string | null; onSelect: (r: TrafficRow | null) => void }) {
  return (
    <>
      {rows.map((r) => {
        const id = rowId(r);
        const res = result(r);
        return (
          <React.Fragment key={id}>
            <button
              type="button"
              aria-expanded={selected === id}
              data-testid={`traffic-${id}`}
              onClick={() => onSelect(selected === id ? null : r)}
              className={`grid w-full items-center gap-2.5 border-b border-line px-3.5 py-1.5 text-left hover:bg-side ${withMock ? GRID : GRID_ONE} ${selected === id ? "bg-side" : ""}`}
            >
              <span className="text-muted">{clock(r.at)}</span>
              {withMock && <span className="truncate font-sans">{r.mockName}</span>}
              {withMock && <span className="truncate font-sans text-muted">{r.session}</span>}
              <span className="font-sans text-muted">
                {r.kind === "call" ? <span className={"font-mono font-medium " + methodClass(r.label)}>{methodShort(r.label)}</span> : KIND_TEXT[r.kind]}
              </span>
              <span className="truncate">
                {describe(r)}
                {r.kind === "call" && r.preview && <span className="text-muted"> sent from the editor</span>}
                {r.kind === "call" && !r.preview && r.matched === false && <span className="text-muted"> no endpoint matched</span>}
                {r.scenarios.length > 0 && <span className="text-accent-line"> {r.scenarios.join(", ")}</span>}
                {r.kind === "webhook" && r.errorCode && <span className="text-muted"> {r.errorCode}</span>}
              </span>
              <span className={"text-right " + res.cls}>{res.text}</span>
              <span className="text-right text-muted">{r.ms == null ? "" : `${r.ms} ms`}</span>
            </button>
            {selected === id && (
              <div className="border-b border-line bg-side">
                <TrafficDetail row={r} />
              </div>
            )}
          </React.Fragment>
        );
      })}
    </>
  );
}

/** What is behind a row: the whole call, why it matched or not, and for webhooks every attempt with its headers. */
export function TrafficDetail({ row }: { row: TrafficRow }) {
  if (row.kind === "call") return <CallDetail row={row} />;
  if (row.kind === "webhook") return <WebhookDetail row={row} />;
  return (
    <p className="px-3.5 py-2 font-sans text-muted" data-testid="traffic-detail">
      {row.label} moved {row.detail} in session {row.session}.
      {row.scenarios.length > 0 && ` Caused by the scenario ${row.scenarios.join(", ")}.`}
    </p>
  );
}

function pretty(v: unknown): string {
  if (typeof v !== "string") return JSON.stringify(v, null, 2);
  try {
    return JSON.stringify(JSON.parse(v), null, 2);
  } catch {
    return v;
  }
}

function Block({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <div className="mt-2">
      <p className="text-small text-muted">{title}</p>
      {children}
    </div>
  );
}

function Headers({ headers }: { headers: Record<string, unknown> | undefined }) {
  const entries = Object.entries(headers ?? {});
  if (entries.length === 0) return <p className="text-muted">No headers.</p>;
  return (
    <dl className="grid grid-cols-[170px_1fr] gap-x-3 font-mono text-mono text-muted">
      {entries.map(([k, v]) => (
        <React.Fragment key={k}>
          <dt>{k}</dt>
          <dd className="truncate text-ink">{String(v)}</dd>
        </React.Fragment>
      ))}
    </dl>
  );
}

function CallDetail({ row }: { row: TrafficRow }) {
  const workspace = useWorkspace();
  const call = useQuery({ queryKey: ["v2", "call", row.key], queryFn: ({ signal }) => fetchCall(row.key, signal) });
  const [error, setError] = React.useState<string | null>(null);
  const c = call.data;
  const req = c?.request as { headers?: Record<string, unknown>; query?: Record<string, unknown>; body?: string; truncated?: boolean } | undefined;
  const res = c?.response as { headers?: Record<string, unknown>; body?: string; truncated?: boolean; fault?: string } | undefined;
  const why = c?.explanation as { closest?: string; reason?: string; summary?: string } | null | undefined;

  async function create() {
    setError(null);
    try {
      const r = await endpointFromCall(row.key);
      workspace.newEndpoint(r.endpoint as unknown as Partial<EndpointItem>, { kind: "call", text: `Filled from an unmatched call: ${r.source}. Not saved yet.` });
    } catch (e) {
      setError(errorText(e));
    }
  }

  return (
    <div className="px-3.5 py-2 font-sans" data-testid="traffic-detail">
      <p>
        <span className="font-mono text-mono">{row.label} {row.detail}</span> answered {row.code} in {row.ms} ms
        {c && ` against revision ${c.revision}`}.
      </p>
      {call.isPending && <p className="text-muted">Loading the call</p>}
      {call.isError && <p className="text-del" role="alert">{errorText(call.error)}</p>}
      {c && !c.matched && (
        <div className="mt-1.5" data-testid="traffic-why">
          <p>{why?.summary ?? "No endpoint matched."}</p>
          {why?.closest && (
            <p>
              Closest: <span className="font-mono text-mono">{why.closest}</span>
              {why.reason ? `, ${why.reason}` : ""}
            </p>
          )}
          <div className="mt-1.5">
            <Button onClick={() => void create()}>Create endpoint from this call</Button>
          </div>
          {error && <p className="mt-1 text-del" role="alert">{error}</p>}
        </div>
      )}
      {c && c.matched && (
        <p className="text-muted">
          Matched {c.endpointId ? "an endpoint" : "no endpoint"}
          {c.responseId ? " and one of its responses" : ""}.
          {(c.scenarios ?? []).length > 0 && ` Scenario effects: ${(c.scenarios ?? []).join(", ")}.`}
        </p>
      )}
      {c && (
        <div className="grid gap-x-6 gap-y-0 md:grid-cols-2">
          <div>
            <Block title="Request">
              <Headers headers={req?.headers} />
              {req?.body ? <pre className="mt-1 max-h-48 overflow-auto border border-line bg-bg p-2 font-mono text-mono">{pretty(req.body)}</pre> : <p className="text-muted">No body.</p>}
              {req?.truncated && <p className="text-muted">Body cut at 16 KiB.</p>}
            </Block>
          </div>
          <div>
            <Block title="Response">
              <Headers headers={res?.headers} />
              {res?.body ? <pre className="mt-1 max-h-48 overflow-auto border border-line bg-bg p-2 font-mono text-mono">{pretty(res.body)}</pre> : <p className="text-muted">No body.</p>}
              {res?.truncated && <p className="text-muted">Body cut at 16 KiB.</p>}
              {res?.fault && <p className="text-muted">Fault: {res.fault.replace(/_/g, " ")}.</p>}
            </Block>
          </div>
        </div>
      )}
    </div>
  );
}

function WebhookDetail({ row }: { row: TrafficRow }) {
  const delivery = useQuery({ queryKey: ["v2", "delivery", row.mockId, row.key], queryFn: ({ signal }) => getDelivery(row.mockId, row.key, signal) });
  return (
    <div className="px-3.5 py-2 font-sans" data-testid="traffic-detail">
      {delivery.isPending && <p className="text-muted">Loading attempts</p>}
      {delivery.isError && <p className="text-del" role="alert">{errorText(delivery.error)}</p>}
      {delivery.data && (
        <>
          <p className="text-small text-muted">Payload</p>
          <pre className="max-h-40 overflow-auto border border-line bg-bg p-2 font-mono text-mono">{JSON.stringify(delivery.data.payload as Json, null, 2)}</pre>
          {delivery.data.attempts.length === 0 && <p className="mt-1 text-muted">No attempt has been made yet.</p>}
          {delivery.data.attempts.map((a, i) => (
            <div key={a.attemptId} className="mt-2">
              <p>
                Attempt {i + 1}: {a.outcome.toLowerCase()}
                {a.responseCode != null && `, receiver answered ${a.responseCode}`}
                {a.durationMs != null && ` in ${a.durationMs} ms`}
              </p>
              <dl className="mt-0.5 grid grid-cols-[170px_1fr] gap-x-3 font-mono text-mono text-muted">
                <dt>Mockrift-Event-Id</dt>
                <dd className="truncate text-ink">{delivery.data.eventId}</dd>
                <dt>Mockrift-Attempt-Id</dt>
                <dd className="truncate text-ink">{a.attemptId}</dd>
                <dt>Mockrift-Timestamp</dt>
                <dd className="truncate text-ink">{a.timestamp}</dd>
                {a.signature && (
                  <>
                    <dt>Mockrift-Signature</dt>
                    <dd className="truncate text-ink">{a.signature}</dd>
                  </>
                )}
              </dl>
            </div>
          ))}
        </>
      )}
    </div>
  );
}
