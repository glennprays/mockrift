import { useInfiniteQuery } from "@tanstack/react-query";

import { fetchActivity, type ActivityEntry } from "@/lib/api";
import { when } from "@/lib/format";
import { Button } from "@/components/ui/button";
import { PageFrame, PageTable, TableRow } from "@/shell/PageFrame";

const COLS = "grid-cols-[110px_120px_1fr_130px] max-stack:grid-cols-1";

const ACTIONS: Record<string, string> = {
  "mock.create": "Created the mock",
  "mock.rename": "Renamed the mock",
  "mock.archive": "Archived the mock",
  "mock.publish": "Published a revision",
  "draft.create": "Opened a draft",
  "draft.save": "Saved the draft",
  "state.reset": "Reset state",
  "signing_secret.rotate": "Rotated the webhook signing secret",
  "signing_secret.set": "Set the webhook signing secret",
  "session.sign_in": "Signed in",
  "sessions.sign_out_everyone": "Signed everyone out",
  "team_password.change": "Changed the team password",
  "team_password.bootstrap": "Set the team password at first start",
  "token.create": "Created an API token",
  "token.revoke": "Revoked an API token",
};

function describe(e: ActivityEntry): string {
  const base = ACTIONS[e.action] ?? e.action.replace(/[._]/g, " ");
  const d = e.details as Record<string, unknown>;
  if (e.action === "mock.publish" && d.revision != null) return `Published revision ${String(d.revision)}`;
  if (e.action === "draft.create" && d.revision != null) return `Opened draft ${String(d.revision)}`;
  if ((e.action === "token.create" || e.action === "token.revoke") && d.name) return `${base} ${String(d.name)}`;
  if (e.action === "sessions.sign_out_everyone" && d.count != null) return `${base} (${String(d.count)} sessions)`;
  return base;
}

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
  const items = activity.data?.pages.flatMap((p) => p.items) ?? [];

  return (
    <PageFrame title="Activity" intro="Who changed what. Agent actions show who approved them.">
      <PageTable columns={COLS} head={["Time", "Who", "Action", "Mock"]} label="Activity">
        {activity.isPending && <p className="px-3 py-2 text-muted">Loading activity</p>}
        {activity.isError && (
          <p className="px-3 py-2 text-del" role="alert">
            Could not load activity.
          </p>
        )}
        {activity.isSuccess && items.length === 0 && <p className="px-3 py-2 text-muted">Nothing has happened yet.</p>}
        {items.map((e) => (
          <TableRow key={e.id} columns={COLS} testId={`activity-${e.id}`}>
            <span className="font-mono text-mono text-muted">{when(e.occurredAt)}</span>
            <span>{who(e)}</span>
            <span>
              {describe(e)}
              {e.approvedBy && <span className="text-muted"> approved by {e.approvedBy}</span>}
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
