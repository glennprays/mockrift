import { useInfiniteQuery } from "@tanstack/react-query";

import { fetchActivity, type ActivityEntry } from "@/lib/api";
import { when } from "@/lib/format";
import { Button } from "@/components/ui/button";
import { PageFrame, PageTable, TableRow } from "@/shell/PageFrame";
import { groupEntries } from "./sentences";

const COLS = "grid-cols-[150px_120px_1fr_130px] max-stack:grid-cols-1";

function who(e: ActivityEntry): string {
  switch (e.actorKind) {
    case "admin-token":
      return "Admin token";
    case "token":
      return `${e.actorName} (token)`;
    case "local":
      return "Local";
    default:
      return e.actorName;
  }
}

/** A plain log: time, who, action, mock. Agent actions show who approved them. */
export function ActivityPage() {
  const activity = useInfiniteQuery({
    queryKey: ["activity"],
    queryFn: ({ pageParam, signal }) => fetchActivity(undefined, pageParam, 50, signal),
    initialPageParam: undefined as number | undefined,
    getNextPageParam: (last) => (last.next >= 0 ? last.next : undefined),
    refetchInterval: 10_000,
  });
  const items = groupEntries(activity.data?.pages.flatMap((p) => p.items) ?? []);

  return (
    <PageFrame title="Activity" intro="Who changed what, newest first. Repeated saves of one item are grouped. Agent actions show who approved them.">
      <PageTable columns={COLS} head={["Time", "Who", "Action", "Mock"]} label="Activity">
        {activity.isPending && <p className="px-3 py-2 text-muted">Loading activity</p>}
        {activity.isError && (
          <p className="px-3 py-2 text-del" role="alert">
            Could not load activity.
          </p>
        )}
        {activity.isSuccess && items.length === 0 && <p className="px-3 py-2 text-muted">Nothing has happened yet.</p>}
        {items.map(({ entry: e, key, text }) => (
          <TableRow key={key} columns={COLS} testId={`activity-${e.id}`}>
            <span className="font-mono text-mono text-muted">{when(e.occurredAt)}</span>
            <span>{who(e)}</span>
            <span>
              {text}
              {e.approvedBy && <span className="text-muted"> approved by {e.approvedBy === "setting" ? "a setting" : e.approvedBy}</span>}
            </span>
            <span className="truncate">{e.mockSlug ?? ""}</span>
          </TableRow>
        ))}
      </PageTable>
      {activity.hasNextPage && (
        <div className="mt-3">
          <Button disabled={activity.isFetchingNextPage} onClick={() => void activity.fetchNextPage()}>
            Older activity
          </Button>
        </div>
      )}
    </PageFrame>
  );
}
