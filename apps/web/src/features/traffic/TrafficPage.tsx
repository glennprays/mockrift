import * as React from "react";
import { useQuery } from "@tanstack/react-query";

import { fetchRequests, fetchSandboxes, type RequestLogItem } from "@/lib/api";
import { PageFrame } from "@/shell/PageFrame";
import { Button } from "@/components/ui/button";
import { TrafficRow } from "./TrafficPane";

/**
 * Calls across all mocks, newest first. Webhook deliveries and state changes join this view with the Traffic read
 * model (stage 5); until then the list is the persisted request log.
 */
export function TrafficPage() {
  const [mockId, setMockId] = React.useState<string>("all");
  const [unmatched, setUnmatched] = React.useState(false);
  const mocks = useQuery({ queryKey: ["sandboxes", "traffic"], queryFn: ({ signal }) => fetchSandboxes("ALL", 0, 100, signal) });
  const list = mocks.data?.items ?? [];
  const targets = mockId === "all" ? list.filter((m) => m.status === "ACTIVE") : list.filter((m) => m.id === mockId);

  const calls = useQuery({
    queryKey: ["traffic", mockId, unmatched, targets.map((m) => m.id).join(",")],
    enabled: mocks.isSuccess,
    refetchInterval: 3000,
    queryFn: async ({ signal }) => {
      const pages = await Promise.all(
        targets.map(async (m) => {
          const res = await fetchRequests(m.id, unmatched ? false : undefined, 0, 50, signal);
          return res.items.map((item) => ({ item, mock: m.name }));
        }),
      );
      return pages.flat().sort((a, b) => b.item.occurredAt.localeCompare(a.item.occurredAt)).slice(0, 100) as Array<{ item: RequestLogItem; mock: string }>;
    },
  });

  return (
    <PageFrame title="Traffic" intro="Every call across all mocks, newest first. Kept for 7 days by default.">
      <div className="mb-3 flex flex-wrap gap-1.5">
        <label className="sr-only" htmlFor="traffic-mock">
          Mock
        </label>
        <select
          id="traffic-mock"
          value={mockId}
          onChange={(e) => setMockId(e.target.value)}
          className="rounded-base border border-line bg-field px-3 py-1.5 font-medium"
        >
          <option value="all">All mocks</option>
          {list.map((m) => (
            <option key={m.id} value={m.id}>
              {m.name}
            </option>
          ))}
        </select>
        <Button aria-pressed={unmatched} variant={unmatched ? "default" : "secondary"} onClick={() => setUnmatched((v) => !v)}>
          Unmatched only
        </Button>
      </div>
      <div className="max-w-[980px] border border-line font-mono text-mono" role="table" aria-label="Traffic">
        <div role="row" className="grid grid-cols-[64px_110px_40px_1fr_44px_56px] items-center gap-2.5 border-b border-line bg-bar px-3.5 py-2 font-sans text-[12px] text-muted">
          <span>Time</span>
          <span>Mock</span>
          <span />
          <span>What happened</span>
          <span>Status</span>
          <span>Took</span>
        </div>
        {calls.isError && (
          <p className="px-3.5 py-2 font-sans text-del" role="alert">
            Could not load traffic.
          </p>
        )}
        {calls.isSuccess && calls.data.length === 0 && (
          <p className="px-3.5 py-2 font-sans text-muted">No calls yet. Send one to a mock URL, or press Try it on an endpoint.</p>
        )}
        {calls.data?.map(({ item, mock }) => (
          <TrafficRow key={`${mock}-${item.id}`} item={item} mockName={mock} />
        ))}
      </div>
    </PageFrame>
  );
}
