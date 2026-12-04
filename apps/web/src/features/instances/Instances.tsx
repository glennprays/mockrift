import { RunPanel } from "@/features/runs/RunPanel";
import { useQuery } from "@tanstack/react-query";
import * as React from "react";

import { fetchInstances, type Instance } from "@/lib/api";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";

export function Instances({ sandboxId }: { sandboxId: string }) {
  const [page, setPage] = React.useState(0);
  const instances = useQuery({
    queryKey: ["instances", sandboxId, page],
    queryFn: ({ signal }) => fetchInstances(sandboxId, page, 20, signal),
    refetchInterval: 2000,
    placeholderData: (prev) => prev,
  });

  const run = instances.data?.run ?? null;
  const total = instances.data?.total ?? 0;
  const pageCount = Math.max(1, Math.ceil(total / 20));

  return (
    <>
    <RunPanel sandboxId={sandboxId} />
    <Card data-testid="instances">
      <CardHeader>
        <CardTitle>Current state</CardTitle>
        <CardDescription>State of each item since the last reset.</CardDescription>
        {run && (
          <p className="text-small text-muted" data-testid="instances-run">
            Since {run.startedAt} · revision {run.revision}
          </p>
        )}
      </CardHeader>
      <CardContent>
        {instances.isPending ? (
          <p className="text-ui text-muted">Loading…</p>
        ) : instances.isError ? (
          <p role="alert" className="text-ui text-del">
            {(instances.error as Error).message}
          </p>
        ) : run === null ? (
          <p className="text-ui text-muted" data-testid="instances-no-run">
            Not published. Publish a mock with states to start tracking them.
          </p>
        ) : total === 0 ? (
          <p className="text-ui text-muted" data-testid="instances-empty">
            No state yet. Send a call to a create endpoint, or press Try it.
          </p>
        ) : (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Entity</TableHead>
                <TableHead>Key</TableHead>
                <TableHead>State</TableHead>
                <TableHead>Version</TableHead>
                <TableHead>Created</TableHead>
                <TableHead>Next transition</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {instances.data.items.map((item) => (
                <InstanceRow key={item.entityType + ":" + item.key} item={item} />
              ))}
            </TableBody>
          </Table>
        )}
        {total > 0 && (
          <div className="mt-4 flex items-center justify-between" data-testid="instances-pagination">
            <span className="text-small text-muted">
              Page {page + 1} of {pageCount} · {total} total
            </span>
            <div className="flex gap-2">
              <Button
                variant="outline"
                size="sm"
                disabled={page === 0 || instances.isPending}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
              >
                Previous page
              </Button>
              <Button
                variant="outline"
                size="sm"
                disabled={page + 1 >= pageCount || instances.isPending}
                onClick={() => setPage((p) => p + 1)}
              >
                Next page
              </Button>
            </div>
          </div>
        )}
      </CardContent>
    </Card>
    </>
  );
}

function InstanceRow({ item }: { item: Instance }) {
  return (
    <TableRow data-testid={`instance-row-${item.key}`}>
      <TableCell className="font-mono text-small">{item.entityType}</TableCell>
      <TableCell className="font-mono text-small">{item.key}</TableCell>
      <TableCell>
        <Badge variant="outline">{item.state}</Badge>
      </TableCell>
      <TableCell className="font-mono">{item.version}</TableCell>
      <TableCell className="font-mono text-small">{item.createdAt}</TableCell>
      <TableCell className="font-mono text-small">
        {item.nextTransition ? `${item.nextTransition.targetState} at ${item.nextTransition.dueAt}` : "none"}
      </TableCell>
    </TableRow>
  );
}
