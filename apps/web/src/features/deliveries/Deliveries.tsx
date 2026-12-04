import { useMutation, useQuery } from "@tanstack/react-query";
import * as React from "react";

import { fetchDeliveries, setCallbackSigningSecret, type Delivery } from "@/lib/api";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";

import { describeError } from "./delivery-errors";

const PAGE_SIZE = 20;
const MAX_SECRET_LENGTH = 128;

function errorMessage(err: unknown): string {
  const e = err as { message?: unknown } | null;
  return e && typeof e.message === "string" && e.message.length > 0 ? e.message : "request failed";
}

export function Deliveries({ sandboxId }: { sandboxId: string }) {
  return (
    <div className="space-y-4">
      <SigningSecretCard sandboxId={sandboxId} />
      <DeliveryTable sandboxId={sandboxId} />
    </div>
  );
}

/** Write-only: the server never returns the secret, so the field always starts empty. */
function SigningSecretCard({ sandboxId }: { sandboxId: string }) {
  const [secret, setSecret] = React.useState("");
  const [formError, setFormError] = React.useState<string | null>(null);
  const [saved, setSaved] = React.useState(false);

  const save = useMutation({
    mutationFn: (value: string) => setCallbackSigningSecret(sandboxId, value),
    onSuccess: () => {
      setSecret("");
      setFormError(null);
      setSaved(true);
    },
    onError: (err) => {
      setSaved(false);
      setFormError(errorMessage(err));
    },
  });

  function submit(e: React.FormEvent) {
    e.preventDefault();
    setSaved(false);
    if (secret.trim() === "" || secret.length > MAX_SECRET_LENGTH) {
      setFormError(`Enter a secret of 1 to ${MAX_SECRET_LENGTH} characters.`);
      return;
    }
    save.mutate(secret);
  }

  return (
    <Card data-testid="signing-secret">
      <CardHeader>
        <CardTitle>Signing secret</CardTitle>
        <CardDescription>
          Callbacks are signed with HMAC-SHA256 using this secret. It is write-only: Mockrift never shows it again, so
          keep a copy for your receiver. Saving a new value rotates it for every later attempt. Without a secret, no
          callback is sent.
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-3">
        <form className="flex flex-wrap items-end gap-3" onSubmit={submit}>
          <div className="space-y-1.5">
            <Label htmlFor="signing-secret-input">New secret</Label>
            <Input
              id="signing-secret-input"
              type="password"
              autoComplete="off"
              spellCheck={false}
              value={secret}
              onChange={(e) => setSecret(e.target.value)}
              className="w-72 font-mono"
              aria-invalid={formError != null}
              aria-describedby={formError ? "signing-secret-error" : undefined}
            />
          </div>
          <Button type="submit" disabled={save.isPending}>
            {save.isPending ? "Saving…" : "Save secret"}
          </Button>
        </form>
        {formError && (
          <p id="signing-secret-error" role="alert" className="text-sm text-destructive">
            {formError}
          </p>
        )}
        {saved && (
          <p role="status" className="text-sm text-muted-foreground" data-testid="signing-secret-saved">
            Secret saved. Callbacks sent from now on are signed with it.
          </p>
        )}
        <p className="text-xs text-muted-foreground">
          Verify <code className="font-mono">Mockrift-Signature</code> = <code className="font-mono">v1=</code>hex
          HMAC-SHA256(secret, <code className="font-mono">Mockrift-Timestamp</code> + &quot;.&quot; + body), and
          deduplicate on <code className="font-mono">Mockrift-Event-Id</code>: delivery is at-least-once.
        </p>
      </CardContent>
    </Card>
  );
}

function DeliveryTable({ sandboxId }: { sandboxId: string }) {
  const [page, setPage] = React.useState(0);
  const deliveries = useQuery({
    queryKey: ["deliveries", sandboxId, page],
    queryFn: ({ signal }) => fetchDeliveries(sandboxId, page, PAGE_SIZE, signal),
    refetchInterval: 2000,
    placeholderData: (prev) => prev,
  });

  const run = deliveries.data?.run ?? null;
  const total = deliveries.data?.total ?? 0;
  const pageCount = Math.max(1, Math.ceil(total / PAGE_SIZE));

  return (
    <Card data-testid="deliveries">
      <CardHeader>
        <CardTitle>Deliveries</CardTitle>
        <CardDescription>
          Callbacks emitted by state transitions in the run serving the published revision, newest first.
        </CardDescription>
        {run && (
          <p className="text-xs text-muted-foreground" data-testid="deliveries-run">
            Run started {run.startedAt} · revision {run.revision}
          </p>
        )}
      </CardHeader>
      <CardContent>
        {deliveries.isPending ? (
          <p className="text-sm text-muted-foreground">Loading…</p>
        ) : deliveries.isError ? (
          <p role="alert" className="text-sm text-destructive">
            {errorMessage(deliveries.error)}
          </p>
        ) : run === null ? (
          <p className="text-sm text-muted-foreground" data-testid="deliveries-no-run">
            No published revision is being served. Publish a definition whose transitions emit a webhook.
          </p>
        ) : total === 0 ? (
          <p className="text-sm text-muted-foreground" data-testid="deliveries-empty">
            No callbacks yet. A callback is queued when a transition with an emits webhook commits.
          </p>
        ) : (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Event</TableHead>
                <TableHead>Entity</TableHead>
                <TableHead>Status</TableHead>
                <TableHead>Attempts</TableHead>
                <TableHead>Last result</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {deliveries.data.items.map((item) => (
                <DeliveryRow key={item.eventId} item={item} />
              ))}
            </TableBody>
          </Table>
        )}
        {total > 0 && (
          <div className="mt-4 flex items-center justify-between" data-testid="deliveries-pagination">
            <span className="text-xs text-muted-foreground">
              Page {page + 1} of {pageCount} · {total} total
            </span>
            <div className="flex gap-2">
              <Button
                variant="outline"
                size="sm"
                disabled={page === 0 || deliveries.isPending}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
              >
                Previous page
              </Button>
              <Button
                variant="outline"
                size="sm"
                disabled={page + 1 >= pageCount || deliveries.isPending}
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

const STATUS_VARIANT: Record<Delivery["status"], "success" | "destructive" | "secondary" | "outline"> = {
  DONE: "success",
  DEAD: "destructive",
  CANCELLED: "secondary",
  PENDING: "outline",
  LEASED: "outline",
};

const STATUS_LABEL: Record<Delivery["status"], string> = {
  DONE: "Delivered",
  DEAD: "Failed",
  CANCELLED: "Cancelled",
  PENDING: "Waiting",
  LEASED: "Sending",
};

function DeliveryRow({ item }: { item: Delivery }) {
  const reason = describeError(item.lastErrorCode);
  return (
    <TableRow data-testid={`delivery-row-${item.eventId}`}>
      <TableCell className="align-top">
        <div className="text-sm">{item.eventType}</div>
        <div className="font-mono text-xs text-muted-foreground break-all" title={item.eventId}>
          {item.eventId}
        </div>
        <div className="font-mono text-[11px] text-muted-foreground">{item.occurredAt}</div>
      </TableCell>
      <TableCell className="align-top">
        <div className="font-mono text-xs">{item.entityType}</div>
        <div className="font-mono text-xs text-muted-foreground break-all">{item.entityKey}</div>
      </TableCell>
      <TableCell className="align-top">
        <Badge variant={STATUS_VARIANT[item.status]}>{STATUS_LABEL[item.status]}</Badge>
        <div className="mt-1 font-mono text-[11px] text-muted-foreground">{item.status}</div>
        {item.nextAttemptAt && (
          <div className="mt-1 text-[11px] text-muted-foreground">
            next at <span className="font-mono">{item.nextAttemptAt}</span>
          </div>
        )}
      </TableCell>
      <TableCell className="align-top font-mono">
        {item.attempts} / {item.maxAttempts}
      </TableCell>
      <TableCell className="max-w-xs align-top text-xs whitespace-normal">
        {reason ? (
          <>
            <span>{reason}</span>
            <span className="ml-1 font-mono text-muted-foreground">({item.lastErrorCode})</span>
          </>
        ) : item.status === "DONE" ? (
          <span>Receiver answered {item.lastResponseCode ?? "2xx"}</span>
        ) : (
          <span className="text-muted-foreground">none yet</span>
        )}
      </TableCell>
    </TableRow>
  );
}
