import { useQuery } from "@tanstack/react-query";
import * as React from "react";

import { fetchInstances, type Instance } from "@/lib/api";
import { RunPanel } from "@/features/runs/RunPanel";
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
        <CardTitle>Instances</CardTitle>
        <CardDescription>State of each entity in the run serving the published revision.</CardDescription>
        {run && (
          <p className="text-xs text-muted-foreground" data-testid="instances-run">
            Run started {run.startedAt} · revision {run.revision}
          </p>
        )}
      </CardHeader>
      <CardContent>
        {instances.isPending ? (
          <p className="text-sm text-muted-foreground">Loading…</p>
        ) : instances.isError ? (
          <p role="alert" className="text-sm text-destructive">
            {(instances.error as Error).message}
          </p>
        ) : run === null ? (
          <p className="text-sm text-muted-foreground" data-testid="instances-no-run">
            No published revision is being served. Publish a definition with a state model to start a run.
          </p>
        ) : total === 0 ? (
          <p className="text-sm text-muted-foreground" data-testid="instances-empty">
            No instances yet. Send a request to a create endpoint, for example from the Playground.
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
            <span className="text-xs text-muted-foreground">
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
      <TableCell className="font-mono text-xs">{item.entityType}</TableCell>
      <TableCell className="font-mono text-xs">{item.key}</TableCell>
      <TableCell>
        <Badge variant="outline">{item.state}</Badge>
      </TableCell>
      <TableCell className="font-mono">{item.version}</TableCell>
      <TableCell className="font-mono text-xs">{item.createdAt}</TableCell>
      <TableCell className="font-mono text-xs">
        {item.nextTransition ? `${item.nextTransition.targetState} at ${item.nextTransition.dueAt}` : "none"}
      </TableCell>
    </TableRow>
  );
}
