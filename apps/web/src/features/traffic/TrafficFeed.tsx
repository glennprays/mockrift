import * as React from "react";
import { useQuery } from "@tanstack/react-query";

import { explainRequest, fetchDeliveryAttempts, type TrafficRow } from "@/lib/api";
import { clock, errorText, methodClass, methodShort, statusClass } from "@/lib/format";

const GRID = "grid-cols-[64px_110px_72px_1fr_90px_56px]";
const KIND_TEXT: Record<string, string> = { call: "Call", state: "State", webhook: "Webhook" };

function pathOf(u: string): string {
  try {
    return new URL(u, "http://x").pathname.replace(/^\/s\/[^/]+/, "") || "/";
  } catch {
    return u;
  }
}

function describe(r: TrafficRow): string {
  if (r.kind === "call") return pathOf(r.detail);
  if (r.kind === "state") return `${r.label} ${r.detail} ${r.state ?? ""}`;
  return `${r.label} to ${r.detail}`;
}

function result(r: TrafficRow): { text: string; cls: string } {
  if (r.kind === "call") return { text: String(r.code ?? ""), cls: statusClass(r.code ?? 0) };
  if (r.kind === "webhook") {
    const bad = r.state === "DEAD";
    return { text: r.state === "DONE" ? "Delivered" : bad ? "Failed" : "Waiting", cls: bad ? "text-del" : r.state === "DONE" ? "text-get" : "text-muted" };
  }
  return { text: "Done", cls: "text-muted" };
}

/** Time-ordered rows with a text kind on each; a row opens its detail. */
export function TrafficFeed({ rows, withMock, selected, onSelect }: { rows: TrafficRow[]; withMock: boolean; selected: string | null; onSelect: (r: TrafficRow | null) => void }) {
  return (
    <>
      {rows.map((r) => {
        const id = `${r.kind}:${r.key}`;
        const res = result(r);
        return (
          <button
            key={id}
            type="button"
            aria-expanded={selected === id}
            data-testid={`traffic-${id}`}
            onClick={() => onSelect(selected === id ? null : r)}
            className={`grid w-full items-center gap-2.5 border-b border-line px-3.5 py-1.5 text-left hover:bg-side ${withMock ? GRID : "grid-cols-[64px_72px_1fr_90px_56px]"} ${selected === id ? "bg-side" : ""}`}
          >
            <span className="text-muted">{clock(r.at)}</span>
            {withMock && <span className="truncate font-sans">{r.mockName}</span>}
            <span className="font-sans text-muted">
              {r.kind === "call" ? <span className={"font-mono font-medium " + methodClass(r.label)}>{methodShort(r.label)}</span> : KIND_TEXT[r.kind]}
            </span>
            <span className="truncate">
              {describe(r)} {r.kind === "call" && r.matched === false && <span className="text-muted">no endpoint matched</span>}
              {r.kind === "webhook" && r.errorCode && <span className="text-muted"> {r.errorCode}</span>}
            </span>
            <span className={"text-right " + res.cls}>{res.text}</span>
            <span className="text-right text-muted">{r.ms == null ? "" : `${r.ms} ms`}</span>
          </button>
        );
      })}
    </>
  );
}

/** What is behind a row: an unmatched call explains itself; a webhook shows every attempt with its headers. */
export function TrafficDetail({ row }: { row: TrafficRow }) {
  if (row.kind === "call") return <CallDetail row={row} />;
  if (row.kind === "webhook") return <WebhookDetail row={row} />;
  return (
    <p className="px-3.5 py-2 font-sans text-muted">
      {row.label} {row.detail} moved {row.state}.
    </p>
  );
}

function CallDetail({ row }: { row: TrafficRow }) {
  const why = useQuery({
    queryKey: ["explain", row.mockId, row.key],
    queryFn: ({ signal }) => explainRequest(row.mockId, row.key, signal),
    enabled: row.matched === false,
  });
  return (
    <div className="px-3.5 py-2 font-sans" data-testid="traffic-detail">
      <p>
        <span className="font-mono text-mono">{row.label} {pathOf(row.detail)}</span> answered {row.code} in {row.ms} ms.
      </p>
      {row.matched === false && (
        <div className="mt-1.5">
          {why.isPending && <p className="text-muted">Working out why</p>}
          {why.isError && <p className="text-del" role="alert">{errorText(why.error)}</p>}
          {why.data && (
            <>
              {why.data.closestEndpoint && <p>Closest endpoint: <span className="font-mono text-mono">{why.data.closestEndpoint}</span></p>}
              <ul className="mt-1 list-disc pl-5">
                {why.data.reasons.map((x) => (
                  <li key={x}>{x}</li>
                ))}
              </ul>
            </>
          )}
        </div>
      )}
    </div>
  );
}

function WebhookDetail({ row }: { row: TrafficRow }) {
  const attempts = useQuery({
    queryKey: ["attempts", row.mockId, row.key],
    queryFn: ({ signal }) => fetchDeliveryAttempts(row.mockId, row.key, signal),
  });
  return (
    <div className="px-3.5 py-2 font-sans" data-testid="traffic-detail">
      {attempts.isPending && <p className="text-muted">Loading attempts</p>}
      {attempts.isError && <p className="text-del" role="alert">{errorText(attempts.error)}</p>}
      {attempts.data?.items.length === 0 && <p className="text-muted">No attempt has been made yet.</p>}
      {attempts.data?.items.map((a, i) => (
        <div key={a.attemptId} className="mb-2">
          <p>
            Attempt {i + 1}: {a.outcome.toLowerCase()}
            {a.responseCode != null && `, receiver answered ${a.responseCode}`}
            {a.durationMs != null && ` in ${a.durationMs} ms`}
          </p>
          <dl className="mt-0.5 grid grid-cols-[170px_1fr] gap-x-3 font-mono text-mono text-muted">
            {Object.entries(a.headers).map(([k, v]) => (
              <React.Fragment key={k}>
                <dt>{k}</dt>
                <dd className="truncate text-ink">{v}</dd>
              </React.Fragment>
            ))}
          </dl>
        </div>
      ))}
    </div>
  );
}
