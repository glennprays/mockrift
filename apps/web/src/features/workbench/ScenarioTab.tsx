import * as React from "react";
import { AgentNote } from "./AgentNote";
import { useQuery, useQueryClient } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { DurationInput } from "@/components/ui/duration-input";
import { Input } from "@/components/ui/input";
import { IntegerInput } from "@/components/ui/integer-input";
import { Select } from "@/components/ui/combo";
import {
  createItem,
  EFFECT_KINDS,
  fetchMock,
  fetchStatus,
  saveItem,
  SaveError,
  timeLeft,
  turnOffScenario,
  turnOnScenario,
  type EndpointItem,
  type FieldError,
  type MockView,
  type ScenarioItem,
} from "@/lib/v2";
import { slugify } from "@/lib/format";
import { isDirtyTab, useWorkspace, type ScenarioTab as Tab } from "@/shell/workspace";
import { useAuth } from "@/shell/auth";
import { Switch } from "@/shell/Switch";
import { ChangesDialog, ConflictDialog } from "./SaveFlow";
import { ErrorLine, FieldErrorsProvider, useFieldError, useFieldErrors } from "./fields";
import { DurationMenu, untilFor, type Duration } from "./ScenarioDuration";

type Effect = ScenarioItem["effects"][number];

function ago(iso: string): string {
  const mins = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 60000));
  return mins < 1 ? "just now" : mins === 1 ? "1 min ago" : `${mins} min ago`;
}

/** One scenario: a name, a header value, effects, and turning it on for everyone. */
export function ScenarioTabView({ tab }: { tab: Tab }) {
  const workspace = useWorkspace();
  const queryClient = useQueryClient();
  const auth = useAuth();
  const draft = tab.draft;
  const [errors, setErrors] = React.useState<FieldError[]>([]);
  const [saveError, setSaveError] = React.useState<string | undefined>();
  const [conflict, setConflict] = React.useState<{ by: string; at: string; revision: number; theirs: ScenarioItem } | null>(null);
  const [comparing, setComparing] = React.useState(false);
  const [slugEdited, setSlugEdited] = React.useState(draft.slug !== "");
  const dirty = isDirtyTab(tab);
  const view = useQuery({ queryKey: ["v2", "mock", tab.mockId], queryFn: ({ signal }) => fetchMock(tab.mockId, signal) });
  const update = (fn: (s: ScenarioItem) => ScenarioItem) => workspace.updateScenario(tab.id, fn);

  async function persist(force = false) {
    setSaveError(undefined);
    try {
      const item = { ...draft, slug: draft.slug || slugify(draft.name) };
      const out = tab.itemId === null ? await createItem(tab.mockId, "scenario", item) : await saveItem(tab.mockId, "scenario", tab.itemId, tab.base, item, { force });
      const saved = out.item as unknown as ScenarioItem & { id: string };
      workspace.markScenarioSaved(tab.id, { itemId: saved.id, item: saved, base: out.revision });
      setErrors([]);
      setConflict(null);
      await queryClient.invalidateQueries({ queryKey: ["v2"] });
    } catch (e) {
      if (!(e instanceof SaveError)) {
        setSaveError("Could not reach the server. Your changes are kept in this tab.");
      } else if (e.code === "VALIDATION") {
        setErrors(e.fields);
      } else if (e.code === "SAVE_CONFLICT") {
        const d = e.details[0] as { item: ScenarioItem; revision: number; by: string; at: string };
        setConflict({ by: d.by, at: d.at, revision: d.revision, theirs: d.item });
      } else {
        setSaveError(e.message);
      }
    }
  }

  React.useEffect(() => {
    function onKey(e: KeyboardEvent) {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "s") {
        e.preventDefault();
        if (!auth.offline) void persist();
      }
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

  return (
    <FieldErrorsProvider value={errors}>
      <div className="flex min-h-0 flex-1 flex-col" data-testid="scenario-tab">
        <div className="flex flex-wrap items-center gap-2 px-4 pt-2.5">
          <span className="text-muted">{view.data?.mock.name ?? ""} /</span>
          <b className="font-semibold">{draft.name || "New scenario"}</b>
          <span className="text-muted">scenario</span>
          <span className="ml-auto" />
          <Button variant="default" onClick={() => void persist()} disabled={auth.offline || (!dirty && tab.itemId !== null)} aria-keyshortcuts="Control+S">
            Save
          </Button>
        </div>
        <div className="min-h-0 flex-1 overflow-auto px-4 py-3">
          <div className="grid max-w-[900px] gap-3">
            {tab.note?.kind === "agent" && <AgentNote />}
            <Header draft={draft} update={update} slugEdited={slugEdited} setSlugEdited={setSlugEdited} tabKey={tab.id} />
            {tab.itemId !== null && <Everyone tab={tab} />}
            <Effects draft={draft} update={update} view={view.data} />
          </div>
        </div>
        {saveError && (
          <p role="alert" className="border-t border-line px-4 py-1.5 text-del">
            {saveError}
          </p>
        )}
      </div>
      {conflict && comparing && <ChangesDialog live={conflict.theirs} mine={draft} onClose={() => setComparing(false)} />}
      {conflict && !comparing && (
        <ConflictDialog
          by={conflict.by}
          ago={ago(conflict.at)}
          revision={conflict.revision}
          onClose={() => setConflict(null)}
          onViewChanges={() => setComparing(true)}
          onLoadTheirs={() => {
            workspace.markScenarioSaved(tab.id, { itemId: tab.itemId!, item: conflict.theirs, base: conflict.revision });
            setConflict(null);
          }}
          onKeepMine={() => void persist(true)}
        />
      )}
    </FieldErrorsProvider>
  );
}

function Header({ draft, update, slugEdited, setSlugEdited, tabKey }: { draft: ScenarioItem; update: (f: (s: ScenarioItem) => ScenarioItem) => void; slugEdited: boolean; setSlugEdited: (b: boolean) => void; tabKey: string }) {
  const nameError = useFieldError("name");
  const slugError = useFieldError("slug");
  const shown = slugEdited ? draft.slug : slugify(draft.name);
  return (
    <div className="grid max-w-[640px] grid-cols-[170px_minmax(0,1fr)] rounded-base border border-line">
      <label htmlFor={`${tabKey}-name`} className="border-r border-b border-line px-2.5 py-[7px] text-muted">
        Name
      </label>
      <div className="border-b border-line px-1.5 py-1">
        <Input id={`${tabKey}-name`} value={draft.name} aria-invalid={nameError ? true : undefined} placeholder="Insufficient balance" onChange={(e) => update((s) => ({ ...s, name: e.target.value, slug: slugEdited ? s.slug : slugify(e.target.value) }))} className="border-0 bg-transparent" />
        <ErrorLine id="scenario-name-err" message={nameError} />
      </div>
      <label htmlFor={`${tabKey}-slug`} className="border-r border-line px-2.5 py-[7px] text-muted">
        Header value
      </label>
      <div className="px-1.5 py-1">
        <div className="flex items-center gap-1.5">
          <span className="pl-1 font-mono text-mono text-faint">Mockrift-Scenario:</span>
          <Input id={`${tabKey}-slug`} value={shown} aria-invalid={slugError ? true : undefined} onChange={(e) => { setSlugEdited(true); update((s) => ({ ...s, slug: slugify(e.target.value) })); }} className="border-0 bg-transparent font-mono text-mono" />
        </div>
        <ErrorLine id="scenario-slug-err" message={slugError} />
      </div>
    </div>
  );
}

function Everyone({ tab }: { tab: Tab }) {
  const queryClient = useQueryClient();
  const status = useQuery({ queryKey: ["v2", "status"], queryFn: ({ signal }) => fetchStatus(signal), refetchInterval: 15000 });
  const mine = status.data?.scenarios.find((a) => a.scenarioId === tab.itemId);
  const [duration, setDuration] = React.useState<Duration>("1h");
  const [error, setError] = React.useState<string | undefined>();
  async function change(on: boolean) {
    setError(undefined);
    try {
      if (on) await turnOnScenario(tab.mockId, tab.itemId!, untilFor(duration));
      else await turnOffScenario(tab.mockId, tab.itemId!);
      await queryClient.invalidateQueries({ queryKey: ["v2", "status"] });
    } catch (e) {
      setError(e instanceof SaveError ? e.message : "Could not reach the server.");
    }
  }
  return (
    <div className="flex max-w-[640px] flex-wrap items-center gap-2.5 rounded-base border border-line px-3 py-2" data-testid="everyone">
      <Switch checked={!!mine} onChange={(on) => void change(on)} label="On for everyone" />
      <span>{mine ? <span className="text-accent-line">On for everyone, by {mine.by}, {timeLeft(mine.until)}</span> : "Turn on for everyone"}</span>
      <span className="ml-auto" />
      {!mine && <DurationMenu value={duration} onChange={setDuration} />}
      {error && (
        <p role="alert" className="w-full text-del">
          {error}
        </p>
      )}
    </div>
  );
}

function Effects({ draft, update, view }: { draft: ScenarioItem; update: (f: (s: ScenarioItem) => ScenarioItem) => void; view: MockView | undefined }) {
  const errors = useFieldErrors("effects");
  const endpoints = view?.endpoints ?? [];
  const resources = view?.resources ?? [];
  function add() {
    const first = endpoints[0];
    const effect: Effect = first
      ? { kind: "status", target: { endpointId: first.id }, params: { status: 503 }, pattern: { type: "always" } }
      : { kind: "webhook_drop", target: { resourceId: resources[0]?.id }, params: {}, pattern: { type: "always" } };
    update((s) => ({ ...s, effects: [...s.effects, effect] }));
  }
  return (
    <div className="grid gap-1.5">
      <span className="font-semibold">Effects</span>
      {draft.effects.length === 0 && <p className="text-muted">No effects yet. An effect changes one endpoint or one resource&apos;s webhooks while the scenario applies.</p>}
      {draft.effects.map((e, i) => (
        <EffectRow key={e.id ?? i} i={i} effect={e} endpoints={endpoints} resources={resources} onChange={(p) => update((s) => ({ ...s, effects: s.effects.map((x, j) => (j === i ? { ...x, ...p } : x)) }))} onRemove={() => update((s) => ({ ...s, effects: s.effects.filter((_, j) => j !== i) }))} />
      ))}
      <div>
        <Button size="sm" onClick={add} disabled={endpoints.length === 0 && resources.length === 0}>
          + Add effect
        </Button>
      </div>
      {errors.map((m, i) => (
        <p key={i} role="alert" className="text-small text-del">
          {m}
        </p>
      ))}
    </div>
  );
}

function EffectRow({ i, effect, endpoints, resources, onChange, onRemove }: {
  i: number;
  effect: Effect;
  endpoints: EndpointItem[];
  resources: Array<{ id?: string; name: string; states: string[] }>;
  onChange: (p: Partial<Effect>) => void;
  onRemove: () => void;
}) {
  const kind = EFFECT_KINDS.find((k) => k.value === effect.kind) ?? EFFECT_KINDS[0]!;
  const target = effect.target;
  const ep = endpoints.find((e) => e.id === target.endpointId);
  const res = resources.find((r) => r.id === target.resourceId);
  const p = effect.params;
  const pattern = effect.pattern;
  return (
    <div className="grid gap-1.5 rounded-base border border-line p-2" role="group" aria-label={`Effect ${i + 1}`}>
      <div className="flex flex-wrap items-center gap-2">
        <Select
          label="Effect"
          value={effect.kind}
          options={EFFECT_KINDS.map((k) => ({ value: k.value, label: k.label }))}
          onChange={(v) => {
            const next = EFFECT_KINDS.find((k) => k.value === v)!;
            onChange({
              kind: v,
              target: next.target === "endpoint" ? { endpointId: target.endpointId ?? endpoints[0]?.id } : { resourceId: target.resourceId ?? resources[0]?.id },
              params: v === "status" ? { status: 503 } : v === "delay" ? { delayMs: 1000 } : v === "timeout" ? { delayMs: 30_000 } : v === "use_response" ? { responseId: (ep ?? endpoints[0])?.responses[0]?.id ?? "" } : v === "move_to_state" ? { state: (res ?? resources[0])?.states[0] ?? "" } : {},
            });
          }}
          className="w-64"
        />
        {kind.target === "endpoint" ? (
          <Select label="Endpoint" value={target.endpointId ?? ""} options={endpoints.map((e) => ({ value: e.id!, label: `${e.method} ${e.path}` }))} onChange={(v) => onChange({ target: { endpointId: v } })} className="w-56" />
        ) : (
          <Select label="Resource" value={target.resourceId ?? ""} options={resources.map((r) => ({ value: r.id!, label: `${r.name} webhooks` }))} onChange={(v) => onChange({ target: { resourceId: v } })} className="w-56" />
        )}
        {effect.kind === "use_response" && (
          <Select label="Response" value={String(p.responseId ?? "")} options={(ep?.responses ?? []).map((r) => ({ value: r.id!, label: `${r.status} ${r.rule ? "with a rule" : "Default"}` }))} onChange={(v) => onChange({ params: { responseId: v } })} className="w-44" />
        )}
        {(effect.kind === "delay" || effect.kind === "timeout") && <DurationInput label="Delay" valueMs={Number(p.delayMs ?? 0)} max={60_000} onChange={(ms) => onChange({ params: { delayMs: ms } })} className="w-24" />}
        {effect.kind === "status" && <IntegerInput aria-label="Status" value={Number(p.status ?? 0)} onChange={(v) => onChange({ params: { status: v ?? 0 } })} className="w-20" />}
        {effect.kind === "move_to_state" && <Select label="State" value={String(p.state ?? "")} options={(res?.states ?? []).map((s) => ({ value: s, label: s }))} onChange={(v) => onChange({ params: { state: v } })} className="w-40" />}
        <button type="button" aria-label={`Remove effect ${i + 1}`} className="px-1 text-faint hover:text-ink" onClick={onRemove}>
          ×
        </button>
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-muted">Applies</span>
        <Select
          label="Pattern"
          value={pattern.type}
          options={[{ value: "always", label: "Always" }, { value: "every_nth", label: "Every Nth call" }, { value: "percent", label: "Percent of calls" }, { value: "next_n", label: "The next N calls" }]}
          onChange={(v) => onChange({ pattern: v === "always" ? { type: "always" } : { type: v as "every_nth", n: pattern.n ?? (v === "percent" ? 50 : 3) } })}
          className="w-48"
        />
        {pattern.type !== "always" && <IntegerInput aria-label="Pattern number" value={pattern.n ?? 1} onChange={(v) => onChange({ pattern: { ...pattern, n: v ?? 1 } })} className="w-20" />}
      </div>
    </div>
  );
}
