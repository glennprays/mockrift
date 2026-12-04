import { useQuery } from "@tanstack/react-query";

import { fetchRequests, type RequestLogItem } from "@/lib/api";
import { clock, methodClass, methodShort, statusClass } from "@/lib/format";
import { useServerInfo, mockUrl } from "@/shell/ServerInfo";

/** One traffic row in the shared grid: time, kind, what happened, status, duration. */
export function TrafficRow({ item, mockName }: { item: RequestLogItem; mockName?: string }) {
  const path = (() => {
    try {
      return new URL(item.url, "http://x").pathname.replace(/^\/s\/[^/]+/, "") || "/";
    } catch {
      return item.url;
    }
  })();
  return (
    <div
      className={
        "grid items-center gap-2.5 border-b border-line px-3.5 py-1.5 hover:bg-side " +
        (mockName ? "grid-cols-[64px_110px_40px_1fr_44px_56px]" : "grid-cols-[64px_40px_1fr_44px_52px]")
      }
      data-testid={`traffic-row-${item.id}`}
    >
      <span className="text-muted">{clock(item.occurredAt)}</span>
      {mockName && <span className="truncate font-sans">{mockName}</span>}
      <span className={"font-mono text-small font-medium " + methodClass(item.method)}>{methodShort(item.method)}</span>
      <span className="truncate">
        {path} {!item.matched && <span className="text-muted">no endpoint matched</span>}
      </span>
      <span className={"text-right " + statusClass(item.status)}>{item.status}</span>
      <span className="text-right text-muted">{item.latencyMs} ms</span>
    </div>
  );
}

/** Calls arriving at this mock, newest first. Empty state names the URL to call. */
export function TrafficPane({ mockId, slug, endpointPath }: { mockId: string; slug: string; endpointPath?: string }) {
  const info = useServerInfo();
  const requests = useQuery({
    queryKey: ["requests", mockId, undefined, 0],
    queryFn: ({ signal }) => fetchRequests(mockId, undefined, 0, 50, signal),
    refetchInterval: 3000,
    placeholderData: (prev) => prev,
  });
  const items = (requests.data?.items ?? []).filter((i) => {
    if (!endpointPath) return true;
    try {
      return new URL(i.url, "http://x").pathname.replace(/^\/s\/[^/]+/, "") === endpointPath || !i.matched;
    } catch {
      return true;
    }
  });

  return (
    <section className="flex min-h-0 flex-col overflow-hidden border-t border-line" aria-label="Traffic">
      <div className="flex items-center gap-3.5 border-b border-line px-3.5 py-2">
        <b className="font-semibold">Traffic</b>
        <span className="text-muted">{endpointPath ? "This endpoint, live" : "This mock, live"}</span>
        <span className="ml-auto text-muted">{requests.data ? `${requests.data.total} calls` : ""}</span>
      </div>
      <div className="min-h-0 overflow-auto font-mono text-mono">
        {requests.isError && (
          <p className="px-3.5 py-2 text-del" role="alert">
            Could not load traffic.
          </p>
        )}
        {requests.isSuccess && items.length === 0 && (
          <p className="px-3.5 py-2 font-sans text-muted" data-testid="traffic-empty">
            No calls yet. Send one to <span className="font-mono text-mono text-ink">{mockUrl(info.data?.listenerBaseUrl, slug)}</span>, or press Try it.
          </p>
        )}
        {items.map((item) => (
          <TrafficRow key={item.id} item={item} />
        ))}
      </div>
    </section>
  );
}
