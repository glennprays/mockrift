import * as React from "react";

import type { ApiErrorBody, EntityDef, EntityTransition } from "@/lib/api";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/combo";
import { DurationInput } from "@/components/ui/duration-input";

type ServerErrors = ApiErrorBody["error"]["details"];

/** Collects server errors for one entity into a subfield -> message record ("_self" for the entity itself). */
function entityPointer(index: number, errors: ServerErrors): Record<string, string> {
  const out: Record<string, string> = {};
  const prefix = `/entities/${index}`;
  for (const e of errors) {
    const p = e.pointer ?? "";
    if (p === prefix) {
      out["_self"] = `${e.code}: ${e.message}`;
    } else if (p.startsWith(prefix + "/")) {
      out[p.slice(prefix.length + 1)] = `${e.code}: ${e.message}`;
    }
  }
  return out;
}

/** Error element id; aria-describedby on the control must reference the same id. */
function errorId(index: number, field: string): string {
  return `entity-${index}-${field.replace(/[^a-zA-Z0-9-]/g, "-")}-error`;
}

/** Default entity for "Add entity": transfer first, then entity2, entity3, … */
function newEntity(existing: EntityDef[]): EntityDef {
  const taken = new Set(existing.map((e) => e.type));
  let type = "transfer";
  for (let n = 2; taken.has(type); n++) {
    type = `entity${n}`;
  }
  return {
    type,
    states: ["PROCESSING", "SUCCESS"],
    initialState: "PROCESSING",
    transitions: [{ from: "PROCESSING", to: "SUCCESS", afterMs: 10000 }],
  };
}

export function EntitiesEditor({
  entities,
  onChange,
  errors,
  webhookNames = [],
}: {
  entities: EntityDef[];
  onChange: (next: EntityDef[]) => void;
  errors: ServerErrors;
  webhookNames?: string[];
}) {
  return (
    <Card data-testid="entities-editor">
      <CardHeader>
        <CardTitle className="text-ui">State</CardTitle>
        <CardDescription className="text-small">
          Each call to a create endpoint starts one item. It moves through these states on its own.
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-4">
        {entities.length === 0 ? (
          <p className="text-ui text-muted" data-testid="entities-empty">
            No states. Endpoints return fixed responses.
          </p>
        ) : (
          entities.map((entity, i) => (
            <EntitySection
              key={i}
              index={i}
              entity={entity}
              errorFor={entityPointer(i, errors)}
              webhookNames={webhookNames}
              onChange={(patch) => onChange(entities.map((e, j) => (j === i ? { ...e, ...patch } : e)))}
              onRemove={() => onChange(entities.filter((_, j) => j !== i))}
            />
          ))
        )}
        <Button variant="secondary" size="sm" onClick={() => onChange([...entities, newEntity(entities)])}>
          Add a state flow
        </Button>
      </CardContent>
    </Card>
  );
}

function EntitySection({
  index,
  entity,
  errorFor,
  webhookNames,
  onChange,
  onRemove,
}: {
  index: number;
  entity: EntityDef;
  webhookNames: string[];
  errorFor: Record<string, string>;
  onChange: (patch: Partial<EntityDef>) => void;
  onRemove: () => void;
}) {
  const transitions = entity.transitions ?? [];
  // Errors without their own control (e.g. TRANSITION_CYCLE on /transitions) show under the heading.
  const sectionErrors = Object.entries(errorFor).filter(
    ([field]) =>
      !(
        field === "type" ||
        field === "states" ||
        field.startsWith("states/") ||
        field === "initialState" ||
        /^transitions\/\d+\/(from|to|afterMs|emits(\/.*)?)$/.test(field)
      ),
  );
  const statesError = errorFor["states"] ?? Object.entries(errorFor).find(([f]) => f.startsWith("states/"))?.[1];

  function setTransitions(next: EntityTransition[]) {
    onChange({ transitions: next.length > 0 ? next : undefined });
  }

  return (
    <section
      className="space-y-3 rounded-base border p-3"
      aria-labelledby={`entity-${index}-heading`}
      data-testid={`entity-section-${index}`}
    >
      <div className="flex items-center justify-between">
        <h3 id={`entity-${index}-heading`} className="text-ui font-medium">
          Flow {index + 1}
        </h3>
        <Button variant="ghost" size="sm" onClick={onRemove} aria-label={`Remove flow ${index + 1}`}>
          Remove
        </Button>
      </div>
      {sectionErrors.length > 0 && (
        <div role="alert" className="space-y-0.5">
          {sectionErrors.map(([field, message]) => (
            <p key={field} className="text-small text-del">
              {message}
            </p>
          ))}
        </div>
      )}

      <div className="grid gap-3 sm:grid-cols-3">
        <div className="space-y-1">
          <Label htmlFor={`entity-${index}-type`}>Name</Label>
          <Input
            id={`entity-${index}-type`}
            data-testid={`entity-type-${index}`}
            value={entity.type}
            onChange={(e) => onChange({ type: e.target.value })}
            className="font-mono"
            aria-invalid={errorFor["type"] != null}
            aria-describedby={errorFor["type"] != null ? errorId(index, "type") : undefined}
          />
          {errorFor["type"] && (
            <p id={errorId(index, "type")} className="text-small text-del">
              {errorFor["type"]}
            </p>
          )}
        </div>
        <div className="space-y-1 sm:col-span-2">
          <Label htmlFor={`entity-${index}-state-add`}>States</Label>
          <StateList
            index={index}
            states={entity.states}
            onChange={(states) => {
              const patch: Partial<EntityDef> = { states };
              // renaming or removing a state keeps transitions and the initial state pointing at something real
              onChange(patch);
            }}
            invalid={statesError != null}
            errorId={statesError != null ? errorId(index, "states") : undefined}
          />
          {statesError && (
            <p id={errorId(index, "states")} className="text-small text-del">
              {statesError}
            </p>
          )}
        </div>
      </div>

      <div className="space-y-1">
        <Label htmlFor={`entity-${index}-initial`}>Initial state</Label>
        <Select
          id={`entity-${index}-initial`}
          label="Initial state"
          value={entity.initialState}
          onChange={(v) => onChange({ initialState: v })}
          options={[
            ...(entity.states.includes(entity.initialState) ? [] : [{ value: entity.initialState, label: entity.initialState || "(none)" }]),
            ...entity.states.map((st) => ({ value: st, label: st })),
          ]}
          className="max-w-xs font-mono"
          invalid={errorFor["initialState"] != null}
          describedBy={errorFor["initialState"] != null ? errorId(index, "initialState") : undefined}
        />
        {errorFor["initialState"] && (
          <p id={errorId(index, "initialState")} className="text-small text-del">
            {errorFor["initialState"]}
          </p>
        )}
      </div>

      <fieldset className="space-y-2">
        <legend className="text-small font-medium text-muted">Moves between states</legend>
        {transitions.length === 0 && (
          <p className="text-small text-muted">No moves: items stay in their initial state.</p>
        )}
        {transitions.map((t, j) => (
          <TransitionRow
            key={j}
            entityIndex={index}
            index={j}
            transition={t}
            states={entity.states}
            webhookNames={webhookNames}
            errorFor={errorFor}
            onChange={(patch) => setTransitions(transitions.map((u, k) => (k === j ? { ...u, ...patch } : u)))}
            onRemove={() => setTransitions(transitions.filter((_, k) => k !== j))}
          />
        ))}
        <Button
          variant="outline"
          size="sm"
          onClick={() =>
            setTransitions([
              ...transitions,
              { from: entity.states[0] ?? "", to: entity.states[1] ?? entity.states[0] ?? "", afterMs: 1000 },
            ])
          }
        >
          Add move
        </Button>
      </fieldset>
    </section>
  );
}

const TRANSITION_FIELDS: Array<{ key: "from" | "to" | "afterMs"; label: string }> = [
  { key: "from", label: "From" },
  { key: "to", label: "To" },
  { key: "afterMs", label: "After" },
];

function TransitionRow({
  entityIndex,
  index,
  transition,
  states,
  webhookNames,
  errorFor,
  onChange,
  onRemove,
}: {
  entityIndex: number;
  index: number;
  transition: EntityTransition;
  states: string[];
  webhookNames: string[];
  errorFor: Record<string, string>;
  onChange: (patch: Partial<EntityTransition>) => void;
  onRemove: () => void;
}) {
  const idBase = `entity-${entityIndex}-transition-${index}`;

  return (
    <div className="space-y-1" data-testid={idBase}>
      <div className="flex flex-wrap items-end gap-2">
        {TRANSITION_FIELDS.map(({ key, label }) => {
          const field = `transitions/${index}/${key}`;
          const invalid = errorFor[field] != null;
          const describedBy = invalid ? errorId(entityIndex, field) : undefined;
          if (key === "afterMs") {
            return (
              <div key={key} className="space-y-1">
                <Label htmlFor={`${idBase}-${key}`}>{label}</Label>
                <DurationInput
                  id={`${idBase}-${key}`}
                  label={label}
                  valueMs={transition.afterMs}
                  max={3_600_000}
                  onChange={(ms) => onChange({ afterMs: ms })}
                  className="w-32"
                  invalid={invalid}
                  describedBy={describedBy}
                />
              </div>
            );
          }
          const current = transition[key];
          return (
            <div key={key} className="space-y-1">
              <Label htmlFor={`${idBase}-${key}`}>{label}</Label>
              <Select
                id={`${idBase}-${key}`}
                label={label}
                value={current}
                onChange={(v) => onChange({ [key]: v })}
                options={[
                  ...(states.includes(current) ? [] : [{ value: current, label: current || "(none)" }]),
                  ...states.map((st) => ({ value: st, label: st })),
                ]}
                className="w-40 font-mono"
                invalid={invalid}
                describedBy={describedBy}
              />
            </div>
          );
        })}
        <div className="space-y-1">
          <Label htmlFor={`${idBase}-emits`}>Emits</Label>
          <Select
            id={`${idBase}-emits`}
            label="Emits"
            value={transition.emits?.webhook ?? ""}
            onChange={(v) =>
              onChange({
                emits: v === "" ? undefined : { webhook: v, eventType: transition.emits?.eventType ?? "transfer.completed" },
              })
            }
            options={[
              { value: "", label: "Nothing" },
              ...(transition.emits && !webhookNames.includes(transition.emits.webhook)
                ? [{ value: transition.emits.webhook, label: transition.emits.webhook }]
                : []),
              ...webhookNames.map((n) => ({ value: n, label: n })),
            ]}
            className="w-40 font-mono"
          />
        </div>
        {transition.emits && (
          <div className="space-y-1">
            <Label htmlFor={`${idBase}-event-type`}>Event type</Label>
            <Input
              id={`${idBase}-event-type`}
              value={transition.emits.eventType}
              onChange={(e) => onChange({ emits: { ...transition.emits!, eventType: e.target.value } })}
              className="w-48 font-mono"
            />
          </div>
        )}
        <Button variant="ghost" size="sm" onClick={onRemove} aria-label={`Remove move ${index + 1}`}>
          Remove move
        </Button>
      </div>
      {TRANSITION_FIELDS.map(({ key }) => {
        const field = `transitions/${index}/${key}`;
        return errorFor[field] ? (
          <p key={key} id={errorId(entityIndex, field)} className="text-small text-del">
            {errorFor[field]}
          </p>
        ) : null;
      })}
    </div>
  );
}

/** States as a list: one row per state with rename and remove, and an add field. No comma-separated text. */
function StateList({
  index,
  states,
  onChange,
  invalid,
  errorId: describedBy,
}: {
  index: number;
  states: string[];
  onChange: (next: string[]) => void;
  invalid: boolean;
  errorId?: string;
}) {
  const [draft, setDraft] = React.useState("");
  const clean = (v: string) => v.trim().toUpperCase().replace(/[^A-Z0-9_]+/g, "_");
  function add() {
    const name = clean(draft);
    if (name !== "" && !states.includes(name)) {
      onChange([...states, name]);
    }
    setDraft("");
  }
  return (
    <div className="space-y-1" data-testid={`entity-states-${index}`}>
      <ul className="flex flex-wrap gap-1.5" aria-label="States">
        {states.map((st, i) => (
          <li key={i} className="flex items-center border border-line bg-field">
            <input
              aria-label={`State ${i + 1}`}
              value={st}
              onChange={(e) => onChange(states.map((x, j) => (j === i ? clean(e.target.value) || x : x)))}
              className="w-32 bg-transparent px-2 py-1 font-mono text-mono"
              aria-invalid={invalid}
              aria-describedby={describedBy}
              size={Math.max(6, st.length)}
            />
            <button
              type="button"
              aria-label={`Remove state ${st}`}
              className="px-1.5 text-faint hover:text-ink"
              disabled={states.length <= 1}
              onClick={() => onChange(states.filter((_, j) => j !== i))}
            >
              ×
            </button>
          </li>
        ))}
      </ul>
      <div className="flex gap-1.5">
        <Input
          id={`entity-${index}-state-add`}
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter") {
              e.preventDefault();
              add();
            }
          }}
          placeholder="New state, for example SUCCESS"
          className="max-w-xs font-mono"
        />
        <Button size="sm" onClick={add} disabled={clean(draft) === ""}>
          Add state
        </Button>
      </div>
    </div>
  );
}
