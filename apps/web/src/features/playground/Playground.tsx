import * as React from "react";
import { useMutation } from "@tanstack/react-query";

import { runPlayground, type PlaygroundResult } from "@/lib/api";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";

const METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE"] as const;

export function Playground({ sandboxId }: { sandboxId: string }) {
  const [method, setMethod] = React.useState<string>("GET");
  const [path, setPath] = React.useState("/");
  const [headerKey, setHeaderKey] = React.useState("");
  const [headerValue, setHeaderValue] = React.useState("");
  const [headers, setHeaders] = React.useState<Record<string, string>>({});
  const [body, setBody] = React.useState("");

  const run = useMutation({
    mutationFn: () => runPlayground(sandboxId, method, path, headers, body.trim() === "" ? undefined : body),
  });

  function addHeader() {
    const k = headerKey.trim();
    if (k) {
      setHeaders((h) => ({ ...h, [k]: headerValue }));
      setHeaderKey("");
      setHeaderValue("");
    }
  }

  return (
    <Card data-testid="playground">
      <CardHeader>
        <CardTitle>Playground</CardTitle>
        <CardDescription>
          Sends a request to the mock listener for this sandbox and shows the raw response.
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-3">
        <div className="flex gap-2">
          <Select value={method} onChange={(e) => setMethod(e.target.value)} className="w-24" aria-label="Method">
            {METHODS.map((m) => (
              <option key={m} value={m}>
                {m}
              </option>
            ))}
          </Select>
          <Input
            value={path}
            onChange={(e) => setPath(e.target.value)}
            placeholder="/echo?msg=hi"
            className="flex-1 font-mono"
            aria-label="Path"
          />
          <Button onClick={() => run.mutate()} disabled={run.isPending}>
            {run.isPending ? "Sending…" : "Send"}
          </Button>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <Input
            value={headerKey}
            onChange={(e) => setHeaderKey(e.target.value)}
            placeholder="Header name"
            className="w-44 font-mono text-xs"
            aria-label="Header name"
          />
          <Input
            value={headerValue}
            onChange={(e) => setHeaderValue(e.target.value)}
            placeholder="Header value"
            className="w-52 font-mono text-xs"
            aria-label="Header value"
          />
          <Button variant="outline" size="sm" onClick={addHeader} type="button">
            Add header
          </Button>
          {Object.entries(headers).map(([k, v]) => (
            <Badge key={k} variant="secondary" className="font-mono">
              {k}: {v}
              <button
                type="button"
                aria-label={`Remove header ${k}`}
                className="ml-1"
                onClick={() =>
                  setHeaders((h) => {
                    const next = { ...h };
                    delete next[k];
                    return next;
                  })
                }
              >
                ×
              </button>
            </Badge>
          ))}
        </div>

        {(method === "POST" || method === "PUT" || method === "PATCH") && (
          <div className="space-y-1">
            <Label htmlFor="pg-body">Request body</Label>
            <textarea
              id="pg-body"
              value={body}
              onChange={(e) => setBody(e.target.value)}
              rows={3}
              className="flex w-full rounded-md border bg-transparent p-3 font-mono text-xs shadow-xs outline-none focus-visible:border-ring focus-visible:ring-ring/50 focus-visible:ring-[3px]"
              placeholder='{"referenceId":"R-1"}'
            />
          </div>
        )}

        {run.isError && (
          <p role="alert" className="text-sm text-destructive" data-testid="playground-error">
            {(run.error as Error).message}
          </p>
        )}

        {run.data && <ResponsePanel result={run.data} />}
      </CardContent>
    </Card>
  );
}

function ResponsePanel({ result }: { result: PlaygroundResult }) {
  return (
    <div className="space-y-2" data-testid="playground-response">
      <div className="flex items-center gap-3">
        <Badge variant={result.status < 400 ? "success" : "destructive"}>HTTP {result.status}</Badge>
        <span className="text-xs text-muted-foreground">{result.latencyMs} ms</span>
      </div>
      <div className="grid gap-3 md:grid-cols-[240px_1fr]">
        <div className="rounded-md border p-3">
          <p className="mb-1 text-xs font-medium text-muted-foreground">Response headers</p>
          <pre className="max-h-40 overflow-auto text-xs">{JSON.stringify(result.headers, null, 2)}</pre>
        </div>
        <div className="rounded-md border p-3">
          <p className="mb-1 text-xs font-medium text-muted-foreground">Response body</p>
          <pre className="max-h-40 overflow-auto whitespace-pre-wrap text-xs" data-testid="playground-body">
            {result.bodySnippet}
          </pre>
        </div>
      </div>
    </div>
  );
}
