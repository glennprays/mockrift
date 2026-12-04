import { Button } from "@/components/ui/button";
import { IntegerInput } from "@/components/ui/integer-input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/combo";
import { DurationInput } from "@/components/ui/duration-input";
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
          Add a fault rule
        </Button>
      </div>
    );
  }
  const weighted = faults.mode === "probability";
  const setStep = (j: number, patch: Partial<FaultStep>) =>
    onChange({ ...faults, steps: faults.steps.map((s, k) => (k === j ? { ...s, ...patch } : s)) });
  const errors = Object.entries(errorFor).filter(([k]) => k === "faults" || k.startsWith("faults/"));

  return (
    <fieldset className="space-y-2 rounded-base border p-3" data-testid={`faults-${index}`}>
      <legend className="px-1 text-small font-medium text-muted">Faults in this revision</legend>
      <div className="flex flex-wrap items-end gap-3">
        <div className="space-y-1">
          <Label htmlFor={`${id}-mode`}>Mode</Label>
          <Select
            id={`${id}-mode`}
            label="Mode"
            value={faults.mode}
            onChange={(v) => {
              const mode = v as FaultProfile["mode"];
              onChange({
                mode,
                ...(mode === "sequence" && faults.repeat ? { repeat: true } : {}),
                steps: faults.steps.map((st) => {
                  const { weight: _w, ...rest } = st;
                  void _w;
                  return mode === "probability" ? { ...rest, weight: 1 } : rest;
                }),
              });
            }}
            options={[
              { value: "sequence", label: "Sequence", hint: "one step per call, in order" },
              { value: "probability", label: "Probability", hint: "chosen by weight" },
            ]}
            className="w-56"
          />
        </div>
        {!weighted && (
          <label className="flex items-center gap-1 pb-2 text-ui">
            <input
              type="checkbox"
              checked={faults.repeat === true}
              onChange={(e) => onChange({ ...faults, repeat: e.target.checked ? true : undefined })}
            />
            Repeat
          </label>
        )}
        <Button variant="ghost" size="sm" onClick={() => onChange(undefined)}>
          Remove fault rule
        </Button>
      </div>
      {faults.steps.map((step, j) => (
        <div key={j} className="flex flex-wrap items-end gap-2" data-testid={`fault-step-${index}-${j}`}>
          <div className="space-y-1">
            <Label htmlFor={`${id}-${j}-kind`}>Kind</Label>
            <Select
              id={`${id}-${j}-kind`}
              label="Kind"
              value={step.kind}
              onChange={(v) => onChange({ ...faults, steps: faults.steps.map((st, k) => (k === j ? stepFor(v as FaultKind, st, weighted) : st)) })}
              options={FAULT_KINDS.map((k) => ({ value: k, label: LABELS[k] }))}
              className="w-64"
            />
          </div>
          {step.kind === "status" && (
            <>
              <div className="space-y-1">
                <Label htmlFor={`${id}-${j}-status`}>Status</Label>
                <IntegerInput
                  id={`${id}-${j}-status`}
                  value={step.status}
                  onChange={(v) => setStep(j, { status: v ?? undefined })}
                  className="w-24"
                />
              </div>
              <div className="space-y-1">
                <Label htmlFor={`${id}-${j}-retry`}>Retry-After (s)</Label>
                <IntegerInput
                  id={`${id}-${j}-retry`}
                  value={step.retryAfterSeconds}
                  onChange={(v) => setStep(j, { retryAfterSeconds: v ?? undefined })}
                  className="w-28"
                />
              </div>
            </>
          )}
          {(step.kind === "delay" || step.kind === "timeout") && (
            <div className="space-y-1">
              <Label htmlFor={`${id}-${j}-delay`}>{step.kind === "delay" ? "Extra delay" : "Hold for"}</Label>
              <DurationInput
                id={`${id}-${j}-delay`}
                label={step.kind === "delay" ? "Extra delay" : "Hold for"}
                valueMs={step.delayMs ?? (step.kind === "timeout" ? 30_000 : 0)}
                max={60_000}
                onChange={(ms) => setStep(j, { delayMs: ms })}
                className="w-28"
              />
            </div>
          )}
          {isCreate && (step.kind === "timeout" || NETWORK.includes(step.kind)) && (
            <label className="flex items-center gap-1 pb-2 text-ui">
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
              <IntegerInput
                id={`${id}-${j}-weight`}
                value={step.weight ?? 1}
                onChange={(v) => setStep(j, { weight: v ?? 1 })}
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
        <p key={k} className="text-small text-del" role="alert">
          {m}
        </p>
      ))}
    </fieldset>
  );
}
