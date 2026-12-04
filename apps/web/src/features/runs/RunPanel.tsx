import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import * as React from "react";

import { fetchActiveRun, resetRun } from "@/lib/api";
import { Button } from "@/components/ui/button";
import { IntegerInput } from "@/components/ui/integer-input";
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
    <div className="mb-4 space-y-2 rounded-base border p-3" data-testid="run-panel">
      {run.isPending ? (
        <p className="text-ui text-muted">Loading run…</p>
      ) : noRun ? (
        <p className="text-ui text-muted" data-testid="run-none">
          Not published. There is no state to reset.
        </p>
      ) : run.isError ? (
        <p role="alert" className="text-ui text-del">
          {(run.error as Error).message}
        </p>
      ) : (
        <p className="text-ui" data-testid="run-info">
          State since {run.data.startedAt} · revision {run.data.revision} · seed {run.data.seed}
        </p>
      )}
      <div className="flex flex-wrap items-end gap-2">
        <div className="space-y-1">
          <Label htmlFor="run-seed">Seed (optional)</Label>
          <IntegerInput
            id="run-seed"
            value={seed.trim() === "" ? null : Number(seed)}
            onChange={(v) => setSeed(v === null ? "" : String(v))}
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
                "Reset state? Current state is cleared: items stop, pending state changes and webhooks are cancelled. History is kept.",
              )
            ) {
              reset.mutate();
            }
          }}
        >
          {reset.isPending ? "Resetting…" : "Reset state"}
        </Button>
      </div>
      {error && (
        <p role="alert" className="text-small text-del">
          {error}
        </p>
      )}
    </div>
  );
}
