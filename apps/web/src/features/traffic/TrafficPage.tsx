import * as React from "react";
import { useQuery } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/select";
import { fetchTraffic, listMocks, type TrafficKind, type TrafficPageData, type TrafficRow } from "@/lib/v2";
import { PageFrame } from "@/shell/PageFrame";
import { rowId, TrafficFeed } from "./TrafficFeed";

const KINDS: { value: TrafficKind; label: string }[] = [
  { value: "all", label: "Everything" },
  { value: "call", label: "Calls" },
  { value: "state", label: "State changes" },
  { value: "webhook", label: "Webhooks" },
];

/** Calls, state changes and webhooks across all mocks, newest first. */
export function TrafficPage() {
  const [mockId, setMockId] = React.useState("all");
  const [kind, setKind] = React.useState<TrafficKind>("all");
  const [session, setSession] = React.useState("all");
  const [unmatched, setUnmatched] = React.useState(false);
  const [page, setPage] = React.useState(0);
  const [open, setOpen] = React.useState<TrafficRow | null>(null);
  const mocks = useQuery({ queryKey: ["v2", "mocks"], queryFn: ({ signal }) => listMocks(signal) });

  const feed = useQuery<TrafficPageData>({
    queryKey: ["v2", "traffic", mockId, kind, session, unmatched, page],
    refetchInterval: 3000,
    placeholderData: (prev) => prev,
    queryFn: ({ signal }) => fetchTraffic({ mockId: mockId === "all" ? undefined : mockId, kind, session, unmatched, page }, signal),
  });
  const hours = feed.data?.retentionHours;
  const reset = () => {
    setPage(0);
    setOpen(null);
  };
  const sessions = feed.data?.sessions ?? [];

  return (
    <PageFrame title="Traffic" intro={`Calls, state changes and webhooks across all mocks, newest first.${hours ? ` Kept for ${hours >= 48 ? `${Math.round(hours / 24)} days` : `${hours} hours`}.` : ""}`}>
      <div className="mb-3 flex flex-wrap gap-1.5">
        <label className="sr-only" htmlFor="traffic-mock">Mock</label>
        <Select id="traffic-mock" value={mockId} onChange={(e) => { setMockId(e.target.value); setSession("all"); reset(); }}>
          <option value="all">All mocks</option>
          {(mocks.data?.items ?? []).map((m) => (
            <option key={m.id} value={m.id}>{m.name}</option>
          ))}
        </Select>
        <label className="sr-only" htmlFor="traffic-kind">Kind</label>
        <Select id="traffic-kind" value={kind} onChange={(e) => { setKind(e.target.value as TrafficKind); reset(); }} disabled={unmatched}>
          {KINDS.map((k) => (
            <option key={k.value} value={k.value}>{k.label}</option>
          ))}
        </Select>
        <label className="sr-only" htmlFor="traffic-session">Session</label>
        <Select id="traffic-session" value={session} onChange={(e) => { setSession(e.target.value); reset(); }}>
          <option value="all">All sessions</option>
          {sessions.map((s) => (
            <option key={s} value={s}>{s}</option>
          ))}
        </Select>
        <Button aria-pressed={unmatched} variant={unmatched ? "default" : "secondary"} onClick={() => { setUnmatched((v) => !v); reset(); }}>
          Unmatched only
        </Button>
      </div>
      <div className="max-w-[1040px] border border-line font-mono text-mono" role="table" aria-label="Traffic">
        <div role="row" className="grid grid-cols-[64px_110px_92px_72px_1fr_90px_56px] items-center gap-2.5 border-b border-line bg-bar px-3.5 py-2 font-sans text-[12px] text-muted">
          <span>Time</span>
          <span>Mock</span>
          <span>Session</span>
          <span>Kind</span>
          <span>What happened</span>
          <span className="text-right">Result</span>
          <span className="text-right">Took</span>
        </div>
        {feed.isError && <p className="px-3.5 py-2 font-sans text-del" role="alert">Could not load traffic.</p>}
        {feed.isSuccess && feed.data.items.length === 0 && (
          <p className="px-3.5 py-2 font-sans text-muted">{unmatched ? "Every call matched an endpoint." : "Nothing yet. Send a call to a mock URL, or press Send on an endpoint."}</p>
        )}
        <TrafficFeed rows={feed.data?.items ?? []} withMock selected={open ? rowId(open) : null} onSelect={setOpen} />
      </div>
      <div className="mt-2 flex gap-1.5">
        <Button variant="ghost" size="sm" disabled={page === 0} onClick={() => { setPage((p) => p - 1); setOpen(null); }}>Newer</Button>
        <Button variant="ghost" size="sm" disabled={!feed.data?.hasMore} onClick={() => { setPage((p) => p + 1); setOpen(null); }}>Older</Button>
      </div>
    </PageFrame>
  );
}
