import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import * as React from "react";

import { fetchActiveRun, resetRun } from "@/lib/api";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";

/** Shows the active run and its seed; reset starts a clean run, history stays (ADR-0009). */
export function RunPanel({ sandboxId }: { sandboxId: string }) {
  const queryClient = useQueryClient();
  const [seed, setSeed] = React.useState("");
  const [error, setError] = React.useState<string | null>(null);
  const run = useQuery({
    queryKey: ["active-run", sandboxId],
    queryFn: ({ signal }) => fetchActiveRun(sandboxId, signal),
    retry: false,
  });
  const noRun = run.isError && (run.error as { code?: string }).code === "NO_ACTIVE_RUN";

  const reset = useMutation({
    mutationFn: () => resetRun(sandboxId, seed.trim() === "" ? undefined : Number(seed)),
    onSuccess: async () => {
      setError(null);
      setSeed("");
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["active-run", sandboxId] }),
        queryClient.invalidateQueries({ queryKey: ["instances", sandboxId] }),
        queryClient.invalidateQueries({ queryKey: ["deliveries", sandboxId] }),
      ]);
    },
    onError: (err) => setError((err as { message?: string }).message ?? "reset failed"),
  });

  const seedInvalid = seed.trim() !== "" && !/^\d+$/.test(seed.trim());

  return (
    <div className="mb-4 space-y-2 rounded-md border p-3" data-testid="run-panel">
      {run.isPending ? (
        <p className="text-sm text-muted-foreground">Loading run…</p>
      ) : noRun ? (
        <p className="text-sm text-muted-foreground" data-testid="run-none">
          No published revision is being served.
        </p>
      ) : run.isError ? (
        <p role="alert" className="text-sm text-destructive">
          {(run.error as Error).message}
        </p>
      ) : (
        <p className="text-sm" data-testid="run-info">
          Run started {run.data.startedAt} · revision {run.data.revision} · seed {run.data.seed}
        </p>
      )}
      <div className="flex flex-wrap items-end gap-2">
        <div className="space-y-1">
          <Label htmlFor="run-seed">Seed (optional)</Label>
          <Input
            id="run-seed"
            type="number"
            min={0}
            value={seed}
            onChange={(e) => setSeed(e.target.value)}
            className="w-44"
            aria-invalid={seedInvalid}
          />
        </div>
        <Button
          variant="outline"
          size="sm"
          disabled={noRun || run.isPending || seedInvalid || reset.isPending}
          onClick={() => {
            if (
              window.confirm(
                "Reset starts a new run: current instances stop, pending transitions and callbacks are cancelled. History is kept.",
              )
            ) {
              reset.mutate();
            }
          }}
        >
          {reset.isPending ? "Resetting…" : "Reset run"}
        </Button>
      </div>
      {error && (
        <p role="alert" className="text-xs text-destructive">
          {error}
        </p>
      )}
    </div>
  );
}
