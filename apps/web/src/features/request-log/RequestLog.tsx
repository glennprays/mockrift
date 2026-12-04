import { useQuery } from "@tanstack/react-query";
import * as React from "react";

import { fetchRequests, type RequestLogItem } from "@/lib/api";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "@/components/ui/card";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";

export function RequestLog({ sandboxId }: { sandboxId: string }) {
  const [matchedFilter, setMatchedFilter] = React.useState<boolean | undefined>(undefined);
  const [page, setPage] = React.useState(0);
  const requests = useQuery({
    queryKey: ["requests", sandboxId, matchedFilter, page],
    queryFn: ({ signal }) => fetchRequests(sandboxId, matchedFilter, page, 20, signal),
    refetchInterval: 3000,
    placeholderData: (prev) => prev,
  });

  const total = requests.data?.total ?? 0;
  const pageCount = Math.max(1, Math.ceil(total / 20));

  return (
    <Card data-testid="request-log">
      <CardHeader className="flex-row items-center justify-between space-y-0">
        <div>
          <CardTitle>Requests</CardTitle>
          <CardDescription>Live log of listener traffic; secrets are redacted before storage.</CardDescription>
        </div>
        <div className="flex gap-1">
          {(
            [
              ["All", undefined],
              ["Matched", true],
              ["Unmatched", false],
            ] as Array<[string, boolean | undefined]>
          ).map(([label, value]) => (
            <Button
              key={label}
              size="sm"
              variant={matchedFilter === value ? "default" : "outline"}
              aria-pressed={matchedFilter === value}
              onClick={() => {
                setMatchedFilter(value);
                setPage(0);
              }}
            >
              {label}
            </Button>
          ))}
        </div>
      </CardHeader>
      <CardContent>
        {requests.isPending ? (
          <p className="text-sm text-muted-foreground">Loading…</p>
        ) : requests.isError ? (
          <p role="alert" className="text-sm text-destructive">
            {(requests.error as Error).message}
          </p>
        ) : requests.data.items.length === 0 && total === 0 ? (
          <p className="text-sm text-muted-foreground" data-testid="request-log-empty">
            No requests logged yet — hit the mock listener or use the playground.
          </p>
        ) : (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Match</TableHead>
                <TableHead>Method</TableHead>
                <TableHead>URL</TableHead>
                <TableHead>Status</TableHead>
                <TableHead>Latency</TableHead>
                <TableHead>Endpoint</TableHead>
                <TableHead className="text-right">Details</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {requests.data.items.map((item) => (
                <LogRow key={item.id} item={item} />
              ))}
            </TableBody>
          </Table>
        )}
        {total > 0 && (
          <div className="mt-4 flex items-center justify-between" data-testid="request-log-pagination">
            <span className="text-xs text-muted-foreground">
              Page {page + 1} of {pageCount} · {total} total
            </span>
            <div className="flex gap-2">
              <Button
                variant="outline"
                size="sm"
                disabled={page === 0 || requests.isPending}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
              >
                Previous page
              </Button>
              <Button
                variant="outline"
                size="sm"
                disabled={page + 1 >= pageCount || requests.isPending}
                onClick={() => setPage((p) => p + 1)}
              >
                Next page
              </Button>
            </div>
          </div>
        )}
      </CardContent>
    </Card>
  );
}

function LogRow({ item }: { item: RequestLogItem }) {
  const [open, setOpen] = React.useState(false);
  return (
    <>
      <TableRow data-testid={`request-row-${item.id}`}>
        <TableCell>
          <Badge variant={item.matched ? "success" : "destructive"}>{item.matched ? "MATCHED" : "NO_MATCH"}</Badge>
        </TableCell>
        <TableCell className="font-mono text-xs">{item.method}</TableCell>
        <TableCell className="font-mono text-xs">{item.url}</TableCell>
        <TableCell className="font-mono">{item.status}</TableCell>
        <TableCell>{item.latencyMs} ms</TableCell>
        <TableCell className="font-mono text-xs">{item.endpointRef ?? "—"}</TableCell>
        <TableCell className="text-right">
          <Button variant="ghost" size="sm" aria-expanded={open} onClick={() => setOpen((v) => !v)}>
            {open ? "Hide" : "Details"}
          </Button>
        </TableCell>
      </TableRow>
      {open && (
        <TableRow>
          <TableCell colSpan={7}>
            <div className="grid gap-3 md:grid-cols-2">
              <Snippet title="Request" data={item.request} />
              <Snippet title="Response" data={item.response} />
            </div>
          </TableCell>
        </TableRow>
      )}
    </>
  );
}

function Snippet({
  title,
  data,
}: {
  title: string;
  data: { headers: Record<string, string>; bodySnippet: string; truncated: boolean };
}) {
  return (
    <div className="rounded-md border p-3">
      <p className="mb-1 text-xs font-medium text-muted-foreground">
        {title} {data.truncated && <Badge variant="secondary">truncated</Badge>}
      </p>
      <pre className="max-h-48 overflow-auto whitespace-pre-wrap text-xs">{JSON.stringify(data, null, 2)}</pre>
    </div>
  );
}
