import * as React from "react";
import { useQuery } from "@tanstack/react-query";

import { fetchTraffic, type TrafficPage as TrafficPageData, type TrafficRow } from "@/lib/api";
import { useServerInfo, mockUrl } from "@/shell/ServerInfo";
import { TrafficDetail, TrafficFeed } from "./TrafficFeed";

/** Calls arriving at this mock, newest first. Empty state names the URL to call. */
export function TrafficPane({ mockId, slug, endpointPath }: { mockId: string; slug: string; endpointPath?: string }) {
  const info = useServerInfo();
  const [open, setOpen] = React.useState<TrafficRow | null>(null);
  const feed = useQuery<TrafficPageData>({
    queryKey: ["traffic", mockId, "all", false, 0, "pane"],
    queryFn: ({ signal }) => fetchTraffic({ mockId, size: 50 }, signal),
    refetchInterval: 3000,
    placeholderData: (prev) => prev,
  });
  const items = (feed.data?.items ?? []).filter((r) => !endpointPath || r.kind !== "call" || pathOfRow(r.detail) === endpointPath || r.matched === false);

  return (
    <section className="flex min-h-0 flex-col overflow-hidden border-t border-line" aria-label="Traffic">
      <div className="flex items-center gap-3.5 border-b border-line px-3.5 py-2">
        <b className="font-semibold">Traffic</b>
        <span className="text-muted">{endpointPath ? "This endpoint, live" : "This mock, live"}</span>
        <span className="ml-auto text-muted">{feed.data ? `${items.length} shown` : ""}</span>
      </div>
      <div className="min-h-0 overflow-auto font-mono text-mono">
        {feed.isError && (
          <p className="px-3.5 py-2 text-del" role="alert">
            Could not load traffic.
          </p>
        )}
        {feed.isSuccess && items.length === 0 && (
          <p className="px-3.5 py-2 font-sans text-muted" data-testid="traffic-empty">
            No calls yet. Send one to <span className="font-mono text-mono text-ink">{mockUrl(info.data?.listenerBaseUrl, slug)}</span>, or press Try it.
          </p>
        )}
        <TrafficFeed rows={items} withMock={false} selected={open ? `${open.kind}:${open.key}` : null} onSelect={setOpen} />
        {open && <div className="border-b border-line bg-side"><TrafficDetail row={open} /></div>}
      </div>
    </section>
  );
}

function pathOfRow(u: string): string {
  try {
    return new URL(u, "http://x").pathname.replace(/^\/s\/[^/]+/, "") || "/";
  } catch {
    return u;
  }
}
