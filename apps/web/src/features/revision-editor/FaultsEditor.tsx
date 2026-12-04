import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";
import { FAULT_KINDS, type FaultKind, type FaultProfile, type FaultStep } from "@/lib/api";

const LABELS: Record<FaultKind, string> = {
  none: "Normal response",
  status: "Error status",
  delay: "Extra delay",
  timeout: "Timeout (hold response)",
  connection_reset: "Connection reset",
  empty_response: "Empty response",
  malformed_response: "Malformed response",
};

const NETWORK: FaultKind[] = ["connection_reset", "empty_response", "malformed_response"];

/** Resets fields that do not belong to the new kind, so saved JSON stays valid. */
function stepFor(kind: FaultKind, prev: FaultStep, weighted: boolean): FaultStep {
  const next: FaultStep = { kind };
  if (kind === "status") {
    next.status = prev.status ?? 503;
  }
  if (kind === "delay") {
    next.delayMs = prev.delayMs ?? 1000;
  }
  if (kind === "timeout") {
    next.delayMs = prev.delayMs;
  }
  if (weighted) {
    next.weight = prev.weight ?? 1;
  }
  return next;
}

export function FaultsEditor({
  index,
  faults,
  isCreate,
  errorFor,
  onChange,
}: {
  index: number;
  faults: FaultProfile | undefined;
  isCreate: boolean;
  errorFor: Record<string, string>;
  onChange: (next: FaultProfile | undefined) => void;
}) {
  const id = `ep-${index}-faults`;
  if (!faults) {
    return (
      <div>
        <Button
          variant="outline"
          size="sm"
          onClick={() => onChange({ mode: "sequence", steps: [{ kind: "status", status: 503 }] })}
        >
          Add fault profile
        </Button>
      </div>
    );
  }
  const weighted = faults.mode === "probability";
  const setStep = (j: number, patch: Partial<FaultStep>) =>
    onChange({ ...faults, steps: faults.steps.map((s, k) => (k === j ? { ...s, ...patch } : s)) });
  const errors = Object.entries(errorFor).filter(([k]) => k === "faults" || k.startsWith("faults/"));

  return (
    <fieldset className="space-y-2 rounded-md border p-3" data-testid={`faults-${index}`}>
      <legend className="px-1 text-xs font-medium text-muted-foreground">Fault profile</legend>
      <div className="flex flex-wrap items-end gap-3">
        <div className="space-y-1">
          <Label htmlFor={`${id}-mode`}>Mode</Label>
          <Select
            id={`${id}-mode`}
            value={faults.mode}
            onChange={(e) => {
              const mode = e.target.value as FaultProfile["mode"];
              onChange({
                mode,
                ...(mode === "sequence" && faults.repeat ? { repeat: true } : {}),
                steps: faults.steps.map((s) => {
                  const { weight: _w, ...rest } = s;
                  void _w;
                  return mode === "probability" ? { ...rest, weight: 1 } : rest;
                }),
              });
            }}
            className="w-40"
          >
            <option value="sequence">Sequence</option>
            <option value="probability">Probability</option>
          </Select>
        </div>
        {!weighted && (
          <label className="flex items-center gap-1 pb-2 text-sm">
            <input
              type="checkbox"
              checked={faults.repeat === true}
              onChange={(e) => onChange({ ...faults, repeat: e.target.checked ? true : undefined })}
            />
            Repeat
          </label>
        )}
        <Button variant="ghost" size="sm" onClick={() => onChange(undefined)}>
          Remove fault profile
        </Button>
      </div>
      {faults.steps.map((step, j) => (
        <div key={j} className="flex flex-wrap items-end gap-2" data-testid={`fault-step-${index}-${j}`}>
          <div className="space-y-1">
            <Label htmlFor={`${id}-${j}-kind`}>Kind</Label>
            <Select
              id={`${id}-${j}-kind`}
              value={step.kind}
              onChange={(e) => onChange({ ...faults, steps: faults.steps.map((s, k) => (k === j ? stepFor(e.target.value as FaultKind, s, weighted) : s)) })}
              className="w-56"
            >
              {FAULT_KINDS.map((k) => (
                <option key={k} value={k}>
                  {LABELS[k]}
                </option>
              ))}
            </Select>
          </div>
          {step.kind === "status" && (
            <>
              <div className="space-y-1">
                <Label htmlFor={`${id}-${j}-status`}>Status</Label>
                <Input
                  id={`${id}-${j}-status`}
                  type="number"
                  value={step.status ?? ""}
                  onChange={(e) => setStep(j, { status: e.target.value === "" ? undefined : Number(e.target.value) })}
                  className="w-24"
                />
              </div>
              <div className="space-y-1">
                <Label htmlFor={`${id}-${j}-retry`}>Retry-After (s)</Label>
                <Input
                  id={`${id}-${j}-retry`}
                  type="number"
                  value={step.retryAfterSeconds ?? ""}
                  onChange={(e) =>
                    setStep(j, { retryAfterSeconds: e.target.value === "" ? undefined : Number(e.target.value) })
                  }
                  className="w-28"
                />
              </div>
            </>
          )}
          {(step.kind === "delay" || step.kind === "timeout") && (
            <div className="space-y-1">
              <Label htmlFor={`${id}-${j}-delay`}>{step.kind === "delay" ? "Delay (ms)" : "Timeout (ms)"}</Label>
              <Input
                id={`${id}-${j}-delay`}
                type="number"
                value={step.delayMs ?? ""}
                placeholder={step.kind === "timeout" ? "30000" : undefined}
                onChange={(e) => setStep(j, { delayMs: e.target.value === "" ? undefined : Number(e.target.value) })}
                className="w-28"
              />
            </div>
          )}
          {isCreate && (step.kind === "timeout" || NETWORK.includes(step.kind)) && (
            <label className="flex items-center gap-1 pb-2 text-sm">
              <input
                type="checkbox"
                checked={step.commit ?? step.kind === "timeout"}
                onChange={(e) => setStep(j, { commit: e.target.checked })}
              />
              Commit the request anyway
            </label>
          )}
          {weighted && (
            <div className="space-y-1">
              <Label htmlFor={`${id}-${j}-weight`}>Weight</Label>
              <Input
                id={`${id}-${j}-weight`}
                type="number"
                min={1}
                value={step.weight ?? 1}
                onChange={(e) => setStep(j, { weight: Number(e.target.value) })}
                className="w-24"
              />
            </div>
          )}
          <Button
            variant="ghost"
            size="sm"
            disabled={faults.steps.length === 1}
            aria-label={`Remove fault step ${j + 1}`}
            onClick={() => onChange({ ...faults, steps: faults.steps.filter((_, k) => k !== j) })}
          >
            Remove step
          </Button>
        </div>
      ))}
      <Button
        variant="outline"
        size="sm"
        onClick={() => onChange({ ...faults, steps: [...faults.steps, weighted ? { kind: "none", weight: 1 } : { kind: "none" }] })}
      >
        Add step
      </Button>
      {errors.map(([k, m]) => (
        <p key={k} className="text-xs text-destructive" role="alert">
          {m}
        </p>
      ))}
    </fieldset>
  );
}
