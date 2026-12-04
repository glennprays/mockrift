import * as React from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
  createDraft,
  downloadRevision,
  importIntoDraft,
  fetchRevisions,
  fetchRevision,
  previewPublish,
  publishDraft,
  updateDraft,
  validateDraft,
  type ApiErrorBody,
  type Definition,
  type EndpointDef,
  type EntityDef,
  type WebhookDef,
  type ValidationError,
} from "@/lib/api";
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
import { Select } from "@/components/ui/combo";
import { DurationInput } from "@/components/ui/duration-input";
import { describeEndpoint } from "@/lib/behavior";
import { EntitiesEditor } from "./EntitiesEditor";
import { FaultsEditor } from "./FaultsEditor";
import { AiDraftPanel } from "./AiDraftPanel";
import { ImportDialog, type ImportFormat } from "./ImportDialog";
import { WebhooksEditor } from "./WebhooksEditor";
import { dropDraft, recoverDraft, stashDraft } from "@/lib/local-draft";

const METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE"] as const;

type ServerErrors = ApiErrorBody["error"]["details"];
type MatchSection = "query" | "headers" | "bodyJsonPath";
const MATCH_SECTIONS: Array<{ id: MatchSection; label: string; keyHint: string }> = [
  { id: "query", label: "Query match", keyHint: "currency" },
  { id: "headers", label: "Header match", keyHint: "X-Channel" },
  { id: "bodyJsonPath", label: "Body JSONPath match", keyHint: "$.currency" },
];

function emptyEndpoint(): EndpointDef {
  return { method: "GET", path: "/", response: { status: 200 } };
}

/** Normalizes a ValidationMessage detail into a field pointer. */
function pointerOf(e: ValidationError): string {
  return e.pointer ?? "";
}

/**
 * Normalizes any thrown value into displayable errors. API failures carry the
 * canonical {code,message,details} shape; network/unknown failures become a
 * NETWORK_ERROR entry instead of crashing the handler.
 */
function toDisplayErrors(err: unknown): ServerErrors {
  const e = err as Partial<ApiErrorBody["error"]> | null;
  if (e && typeof e === "object" && typeof e.message === "string") {
    const details = Array.isArray(e.details) ? e.details : [];
    return details.length > 0
      ? details
      : [{ code: e.code ?? "ERROR", message: e.message }];
  }
  const message = err instanceof Error ? err.message : "request failed";
  return [{ code: "NETWORK_ERROR", message }];
}

function errorSummary(err: unknown): string {
  return toDisplayErrors(err)[0]?.message ?? "request failed";
}

export function RevisionEditor({
  sandboxId,
  onDirtyChange,
  offline = false,
}: {
  /** Saving and publishing are disabled while the server is unreachable; editing continues. */
  offline?: boolean;
  sandboxId: string;
  /** Reports unsaved edits so the tab strip, tree and status bar can mark them. */
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const queryClient = useQueryClient();
  const revisions = useQuery({ queryKey: ["revisions", sandboxId], queryFn: ({ signal }) => fetchRevisions(sandboxId, signal) });

  const openDraft = React.useMemo(
    () => revisions.data?.items.find((r) => r.status === "DRAFT") ?? null,
    [revisions.data],
  );
  const published = React.useMemo(
    () => revisions.data?.items.find((r) => r.status === "PUBLISHED") ?? null,
    [revisions.data],
  );

  const draft = useQuery({
    queryKey: ["revision", sandboxId, openDraft?.revision],
    queryFn: ({ signal }) => fetchRevision(sandboxId, openDraft!.revision, signal),
    enabled: openDraft != null,
  });

  const [definition, setDefinition] = React.useState<Definition | null>(null);
  const [etag, setEtag] = React.useState<string | null>(null);
  const [dirty, setDirty] = React.useState(false);
  const [jsonOpen, setJsonOpen] = React.useState(false);
  const [errors, setErrors] = React.useState<ServerErrors>([]);
  const [actionError, setActionError] = React.useState<string | null>(null);
  const [notice, setNotice] = React.useState<string | null>(null);
  // Loaded identity: sandboxId + revision. Guards against reusing editor state
  // when navigating between sandboxes whose open drafts share a revision number.
  const [loadedKey, setLoadedKey] = React.useState<string | null>(null);
  // Live identity for async guards: closures created in an earlier render
  // would otherwise compare against a stale loadedKey snapshot.
  const loadedKeyRef = React.useRef<string | null>(null);
  // Stable per-endpoint client keys so React unmounts/remounts cards on
  // add/remove instead of shifting local input state to the wrong endpoint.
  // Key sequence lives in state (not a ref) so render-phase updates stay pure.
  const [endpointKeys, setEndpointKeys] = React.useState<string[]>([]);
  const [keySeq, setKeySeq] = React.useState(0);
  const nextKeys = (count: number): { keys: string[]; seq: number } => {
    const keys = Array.from({ length: count }, (_, i) => `ek-${keySeq + i + 1}`);
    return { keys, seq: keySeq + count };
  };
  // Endpoint keys with invalid body JSON; blocks Save/Publish while non-empty.
  const [invalidBodies, setInvalidBodies] = React.useState<React.Key[]>([]);

  // Load draft content into editor state exactly once per sandbox+revision
  // (render-phase derivation, no setState-in-effect).
  const nextLoadedKey = draft.data ? `${draft.data.sandboxId}:${draft.data.revision}` : null;
  if (draft.data && nextLoadedKey !== loadedKey) {
    const loaded = (draft.data.definition ?? null) as Partial<Definition> | null;
    // Keep every field the editor does not edit (entities, scenarios,
    // extension keys, …) so a save never erases it.
    const normalized: Definition = {
      ...(loaded ?? {}),
      schemaVersion: loaded?.schemaVersion === "0.3" ? "0.3" : "0.2",
      name: typeof loaded?.name === "string" ? loaded.name : "",
      endpoints: Array.isArray(loaded?.endpoints) ? loaded.endpoints : [],
    };
    const recovered = recoverDraft(draft.data.sandboxId, draft.data.revision);
    const restore = recovered != null && recovered.baseChecksum === (draft.data.checksum ?? null);
    const start = restore ? recovered.definition : normalized;
    setLoadedKey(nextLoadedKey);
    setDefinition(start);
    setEtag(draft.data._etag ?? null);
    setDirty(restore);
    if (restore) {
      setNotice("Unsaved edits from before the page closed were restored.");
    } else if (recovered) {
      dropDraft(draft.data.sandboxId, draft.data.revision);
    }
    setInvalidBodies([]);
    const fresh = nextKeys(start.endpoints.length);
    setEndpointKeys(fresh.keys);
    setKeySeq(fresh.seq);
  }
  // Live identity for async guards, synced after commit (ref writes during
  // render are forbidden). Route changes invalidate the ref BEFORE the new
  // draft loads, so a stale in-flight response that resolves early in the new
  // sandbox can never match and apply.
  React.useEffect(() => {
    onDirtyChange?.(dirty);
  }, [dirty, onDirtyChange]);
  // Unsaved edits are mirrored to sessionStorage so an expired session or lost connection keeps them.
  React.useEffect(() => {
    if (dirty && definition && openDraft) {
      stashDraft(sandboxId, openDraft.revision, definition, draft.data?.checksum ?? null);
    }
  }, [dirty, definition, openDraft, sandboxId, draft.data?.checksum]);
  React.useEffect(() => {
    loadedKeyRef.current = null;
  }, [sandboxId, openDraft?.revision]);
  React.useEffect(() => {
    loadedKeyRef.current = nextLoadedKey;
  }, [nextLoadedKey]);

  function currentDraftDefinition(): Definition {
    if (!definition) {
      throw new Error("draft is still loading");
    }
    return {
      ...structuredClone(definition),
      // Preserve the exact field value: an empty name must reach the server
      // validator (schema requires minLength 1) instead of being masked here.
      name: definition.name,
      endpoints: definition.endpoints,
    };
  }

  async function persistCurrentDraft(): Promise<{ applied: boolean }> {
    if (!openDraft) {
      throw new Error("draft is not open");
    }
    // Capture the request identity: if the user navigates to another sandbox
    // or revision while the PUT is in flight, the stale response must not
    // overwrite the newly loaded editor state. Compare against the LIVE
    // identity (ref), not this closure's snapshot of loadedKey.
    const data = await updateDraft(sandboxId, openDraft.revision, etag ?? "", currentDraftDefinition());
    const applied = loadedKeyRef.current === `${sandboxId}:${openDraft.revision}`;
    if (applied) {
      setEtag(data._etag ?? null);
      setDefinition(data.definition as Definition);
      setDirty(false);
      dropDraft(sandboxId, openDraft.revision);
    }
    return { applied };
  }

  function mutate(fn: (def: Definition) => Definition) {
    if (!definition) {
      return;
    }
    const next = fn(structuredClone(definition));
    setDefinition(next);
    if (next.endpoints.length > endpointKeys.length) {
      const added = nextKeys(next.endpoints.length - endpointKeys.length);
      setEndpointKeys([...endpointKeys, ...added.keys]);
      setKeySeq(added.seq);
    }
    setDirty(true);
    setErrors([]);
    setActionError(null);
    setNotice(null);
  }

  function updateEndpoint(index: number, patch: Partial<EndpointDef>) {
    mutate((d) => {
      d.endpoints[index] = { ...d.endpoints[index], ...patch };
      return d;
    });
  }

  /**
   * A state model raises the schema version to 0.3 (never lowered
   * automatically; the server rejects entities under 0.2). Endpoint bindings
   * follow a renamed entity and are cleared when their entity is removed.
   */
  function updateEntities(next: EntityDef[]) {
    mutate((d) => {
      const previous = d.entities ?? [];
      const renamed = new Map<string, string>();
      if (next.length === previous.length) {
        previous.forEach((e, i) => {
          if (next[i] && next[i].type !== e.type) {
            renamed.set(e.type, next[i].type);
          }
        });
      }
      const remaining = new Set(next.map((e) => e.type));
      const endpoints = d.endpoints.map((ep) => {
        if (!ep.entity) {
          return ep;
        }
        const type = renamed.get(ep.entity.type) ?? ep.entity.type;
        return remaining.has(type) ? { ...ep, entity: { ...ep.entity, type } } : { ...ep, entity: undefined };
      });
      return {
        ...d,
        endpoints,
        entities: next.length > 0 ? next : undefined,
        schemaVersion: next.length > 0 ? "0.3" : d.schemaVersion,
      };
    });
  }

  /** Renaming a webhook updates the transitions that emit it; removing one clears them. */
  function updateWebhooks(next: WebhookDef[], renamed?: { from: string; to: string }) {
    mutate((d) => {
      const entities = (d.entities ?? []).map((en) => ({
        ...en,
        transitions: en.transitions?.map((t) => {
          if (!t.emits || !renamed || t.emits.webhook !== renamed.from) {
            return t;
          }
          if (renamed.to === "") {
            const { emits: _emits, ...rest } = t;
            void _emits;
            return rest;
          }
          return { ...t, emits: { ...t.emits, webhook: renamed.to } };
        }),
      }));
      return {
        ...d,
        entities: d.entities ? entities : d.entities,
        webhooks: next.length > 0 ? next : undefined,
        schemaVersion: next.length > 0 ? "0.3" : d.schemaVersion,
      };
    });
  }

  function removeEndpoint(index: number) {
    mutate((d) => {
      d.endpoints.splice(index, 1);
      return d;
    });
    // Key removal must match the spliced position, not the tail, so the
    // remaining cards keep their identity (and invalidBodies stays aligned).
    setEndpointKeys(endpointKeys.filter((_, i) => i !== index));
    setInvalidBodies((keys) => {
      const dropped = endpointKeys[index];
      return dropped == null ? keys : keys.filter((k) => k !== dropped);
    });
  }

  function markBodyValidity(key: React.Key | null, valid: boolean) {
    if (key == null) {
      return;
    }
    setInvalidBodies((keys) => (valid ? keys.filter((k) => k !== key) : keys.includes(key) ? keys : [...keys, key]));
  }

  /** Wraps a draft-scoped mutation body so stale failures are recognizable. */
  function withRequestKey<T>(key: string, run: () => Promise<T>): Promise<T> {
    return run().catch((err: unknown) => {
      const e = err as { requestKey?: string } | null;
      if (e != null && typeof e === "object" && !("requestKey" in e)) {
        Object.defineProperty(e, "requestKey", { value: key, enumerable: false });
      }
      throw err;
    });
  }

  const onMutationError = (err: unknown) => {
    // Stale failures (identity changed mid-flight) must not paint the new
    // sandbox's UI. Persist wraps the request key into the error object.
    const captured = (err as { requestKey?: string } | null)?.requestKey;
    if (captured != null && captured !== loadedKeyRef.current) {
      return;
    }
    setNotice(null);
    const display = toDisplayErrors(err);
    if (display.length > 1 || display[0]?.pointer != null) {
      setErrors(display);
      setActionError(null);
    } else {
      setErrors([]);
      setActionError(`${display[0]?.code ?? "ERROR"}: ${display[0]?.message ?? "request failed"}`);
    }
  };

  const save = useMutation({
    mutationFn: () => withRequestKey(`${sandboxId}:${openDraft!.revision}`, persistCurrentDraft),
    onSuccess: ({ applied }) => {
      // A superseded save (identity changed mid-flight) must not announce on
      // the newly loaded sandbox.
      if (applied) {
        setActionError(null);
        setNotice("Draft saved.");
      }
    },
    onError: onMutationError,
  });

  const validate = useMutation({
    mutationFn: async () => {
      const key = `${sandboxId}:${openDraft!.revision}`;
      if (dirty) {
        const { applied } = await withRequestKey(key, () => persistCurrentDraft());
        if (!applied) {
          return null; // superseded; onSuccess drops it
        }
      }
      return withRequestKey(key, () => validateDraft(sandboxId, openDraft!.revision));
    },
    onSuccess: (res) => {
      if (res == null) {
        return;
      }
      // Superseded results (identity changed mid-flight) are dropped.
      if (loadedKeyRef.current === null || loadedKeyRef.current !== `${sandboxId}:${openDraft?.revision}`) {
        return;
      }
      setActionError(null);
      setErrors(res.valid ? [] : res.errors);
      setNotice(res.valid ? "Definition is valid." : null);
    },
    onError: onMutationError,
  });

  const publish = useMutation({
    mutationFn: async () => {
      const key = `${sandboxId}:${openDraft!.revision}`;
      if (dirty) {
        const { applied } = await withRequestKey(key, () => persistCurrentDraft());
        if (!applied) {
          return null; // superseded; onSuccess drops it
        }
      }
      const preview = await withRequestKey(key, () => previewPublish(sandboxId, openDraft!.revision));
      const changes = preview.changes.map((c) => `- ${c.summary}`).join("\n");
      const question = preview.needsConfirmation
        ? `This change restarts the mock and clears ${preview.liveItems} items.\n${changes}\n\nPublish anyway?`
        : `Publish freezes this revision and installs it on the mock listener. Items and fault switches are kept.${changes ? "\n" + changes : ""}`;
      if (!window.confirm(question)) {
        return null;
      }
      await withRequestKey(key, () => publishDraft(sandboxId, openDraft!.revision, preview.needsConfirmation ? preview.checksum : undefined));
      return key;
    },
    onSuccess: (key) => {
      if (key !== loadedKeyRef.current) {
        return;
      }
      setActionError(null);
      setNotice("Revision published.");
      void queryClient.invalidateQueries({ queryKey: ["sandboxes"] });
      void queryClient.invalidateQueries({ queryKey: ["sandbox", sandboxId] });
      void queryClient.invalidateQueries({ queryKey: ["active-run", sandboxId] });
      return queryClient.invalidateQueries({ queryKey: ["revisions", sandboxId] });
    },
    onError: onMutationError,
  });
  const newDraft = useMutation({
    mutationFn: () => createDraft(sandboxId, published?.revision),
    onSuccess: () => {
      setActionError(null);
      void queryClient.invalidateQueries({ queryKey: ["sandboxes"] });
      void queryClient.invalidateQueries({ queryKey: ["sandbox", sandboxId] });
      return queryClient.invalidateQueries({ queryKey: ["revisions", sandboxId] });
    },
    onError: onMutationError,
  });

  const [importOpen, setImportOpen] = React.useState(false);
  const [importWarnings, setImportWarnings] = React.useState<string[]>([]);
  // Format of the last import, scoped to the draft it was made into.
  const [lastImport, setLastImport] = React.useState<{ key: string; format: string } | null>(null);
  const [aiMode, setAiMode] = React.useState<"generate" | "enrich">("generate");
  const doImport = useMutation({
    mutationFn: async ({ content, format }: { content: string; format: ImportFormat }) => {
      const key = `${sandboxId}:${openDraft!.revision}`;
      const res = await withRequestKey(key, () => importIntoDraft(sandboxId, openDraft!.revision, etag ?? "", content, format));
      return { key, res };
    },
    onSuccess: async ({ key, res }) => {
      if (key !== loadedKeyRef.current) {
        return;
      }
      setActionError(null);
      setErrors(res.errors);
      setImportWarnings(res.warnings);
      setLastImport({ key, format: res.detectedFormat });
      setNotice(`Imported ${res.detectedFormat} document.`);
      // Refetch first, then drop the loaded key so the fresh draft (and ETag) replaces editor state.
      await queryClient.invalidateQueries({ queryKey: ["revision", sandboxId, openDraft?.revision] });
      setLoadedKey(null);
    },
    onError: onMutationError,
  });

  const [aiOpen, setAiOpen] = React.useState(false);
  const applyProposal = useMutation({
    mutationFn: async (proposed: Definition) => {
      const key = `${sandboxId}:${openDraft!.revision}`;
      await withRequestKey(key, () => updateDraft(sandboxId, openDraft!.revision, etag ?? "", proposed));
      return { key };
    },
    onSuccess: async ({ key }) => {
      if (key !== loadedKeyRef.current) {
        return;
      }
      setActionError(null);
      setErrors([]);
      setNotice("AI proposal applied to the draft. Review it, then publish.");
      setAiOpen(false);
      await queryClient.invalidateQueries({ queryKey: ["revision", sandboxId, openDraft?.revision] });
      setLoadedKey(null);
    },
    onError: onMutationError,
  });

  // Identity gate: actions and editor are inert until the loaded editor state
  // matches the currently open draft of this sandbox (prevents stale
  // definition/ETag from the previous sandbox or revision being saved).
  const identityReady = openDraft != null && loadedKey === `${sandboxId}:${openDraft.revision}`;
  // While a save/validate/publish round-trip is in flight the editor inputs
  // are disabled: a local edit made after the request snapshot would be
  // clobbered by the response handler (setDefinition + setDirty(false)).
  const saving = save.isPending || validate.isPending || publish.isPending;
  const inputsDisabled = !identityReady || saving;

  async function download(format: "json" | "yaml") {
    const latest = revisions.data?.items[0];
    if (!latest) return;
    try {
      const blob = await downloadRevision(sandboxId, latest.revision, format);
      const href = URL.createObjectURL(blob);
      const link = document.createElement("a");
      link.href = href;
      link.download = `revision-${latest.revision}.${format}`;
      link.click();
      URL.revokeObjectURL(href);
    } catch (err) {
      setActionError(errorSummary(err));
    }
  }

  const actionButtons = openDraft ? (
    <div className="flex flex-wrap gap-2">
      <Button
        variant="outline"
        size="sm"
        onClick={() => {
          setAiMode("generate");
          setAiOpen((v) => !v);
        }}
        disabled={!identityReady || saving || doImport.isPending || applyProposal.isPending}
        aria-expanded={aiOpen}
      >
        Generate with AI
      </Button>
      <Button
        variant="outline"
        size="sm"
        onClick={() => setImportOpen((v) => !v)}
        disabled={!identityReady || saving || doImport.isPending}
        aria-expanded={importOpen}
      >
        Import
      </Button>
      <Button variant="outline" size="sm" aria-pressed={jsonOpen} onClick={() => setJsonOpen((v) => !v)}>
        {jsonOpen ? "Hide JSON" : "View JSON"}
      </Button>
      <Button
        variant="outline"
        size="sm"
        onClick={() => validate.mutate()}
        disabled={!identityReady || saving || invalidBodies.length > 0}
      >
        {validate.isPending ? "Validating…" : "Validate"}
      </Button>
      <Button
        variant="outline"
        size="sm"
        onClick={() => save.mutate()}
        disabled={!identityReady || saving || invalidBodies.length > 0 || offline}
      >
        {save.isPending ? "Saving…" : "Save draft"}
      </Button>
      <Button
        size="sm"
        onClick={() => publish.mutate()}
        disabled={!identityReady || saving || invalidBodies.length > 0 || offline}
      >
        {publish.isPending ? "Publishing…" : "Publish"}
      </Button>
    </div>
  ) : (
    <Button onClick={() => newDraft.mutate()} disabled={newDraft.isPending}>
      {newDraft.isPending ? "Opening…" : "New draft"}
    </Button>
  );

  if (revisions.isPending) {
    return (
      <section className="space-y-4" data-testid="revision-editor">
        <p className="text-ui text-muted">Loading revisions…</p>
      </section>
    );
  }
  if (revisions.isError) {
    return (
      <section className="space-y-4" data-testid="revision-editor">
        <p role="alert" className="text-ui text-del">{errorSummary(revisions.error)}</p>
      </section>
    );
  }

  // JSON preview of the current editor state
  const preview = definition ? JSON.stringify(definition, null, 2) : "";
  // Root-level /name errors anchor on the mock name input.
  const nameError = errors.find((e) => pointerOf(e) === "/name")?.message ?? null;

  return (
    <section className="space-y-4" data-testid="revision-editor">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-3 whitespace-nowrap">
          {revisions.data.items.length > 0 && (
            <span className="flex gap-2 text-small" data-testid="export-links">
              <button type="button" className="underline" onClick={() => void download("json")}>
                Download JSON
              </button>
              <button type="button" className="underline" onClick={() => void download("yaml")}>
                Download YAML
              </button>
            </span>
          )}
          {revisions.data.items.slice(0, 5).map((r) => (
            <Badge key={r.revision} variant={r.status === "PUBLISHED" ? "default" : "secondary"}>
              {r.status === "PUBLISHED" ? `rev ${r.revision}` : `Draft ${r.revision}`}
            </Badge>
          ))}
        </div>
        {actionButtons}
      </div>

      {importOpen && openDraft && (
        <ImportDialog
          disabled={!identityReady || saving || doImport.isPending}
          warnings={importWarnings}
          onClose={() => setImportOpen(false)}
          onImport={(content, format) => {
            if (dirty && !window.confirm("Import replaces the whole draft, including unsaved changes. Continue?")) {
              return;
            }
            doImport.mutate({ content, format });
          }}
        />
      )}

      {aiOpen && openDraft && definition && (
        <AiDraftPanel
          key={aiMode}
          current={currentDraftDefinition()}
          initialMode={aiMode}
          disabled={!identityReady || saving || doImport.isPending || applyProposal.isPending}
          onClose={() => setAiOpen(false)}
          onApply={(proposed) => {
            if (dirty && !window.confirm("Applying replaces the whole draft, including unsaved changes. Continue?")) {
              return;
            }
            applyProposal.mutate(proposed);
          }}
        />
      )}

      {notice && <p className="text-ui text-get" data-testid="editor-notice">{notice}</p>}
      {lastImport?.format === "openapi" && openDraft && lastImport.key === `${sandboxId}:${openDraft.revision}` && (
        <div>
          <Button
            variant="outline"
            size="sm"
            data-testid="enrich-after-import"
            disabled={!identityReady || saving || doImport.isPending || applyProposal.isPending}
            onClick={() => {
              setImportOpen(false);
              setAiMode("enrich");
              setAiOpen(true);
            }}
          >
            Enrich with AI
          </Button>
        </div>
      )}
      {actionError && (
        <p role="alert" className="text-ui text-del" data-testid="mutation-error">
          {actionError}
        </p>
      )}
      {errors.length > 0 && (
        <Card className="border-del" data-testid="validation-errors">
          <CardHeader>
            <CardTitle className="text-del">Validation failed</CardTitle>
            <CardDescription>{errors.length} problem{errors.length === 1 ? "" : "s"} found.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-1">
            {errors.map((e, i) => (
              <p key={i} className="text-ui text-del" role="alert">
                <span className="font-mono text-small">{e.pointer ?? "(definition)"}</span> — {e.code}: {e.message}
              </p>
            ))}
          </CardContent>
        </Card>
      )}

      {openDraft == null ? (
        <Card>
          <CardContent className="pt-6">
            <p className="text-ui text-muted" data-testid="no-open-draft">
              No open draft.{" "}
              {published
                ? `Latest published revision is ${published.revision} — open a new draft to iterate.`
                : "Create the first draft to define endpoints."}
            </p>
          </CardContent>
        </Card>
      ) : draft.isError ? (
        <p role="alert" className="text-ui text-del" data-testid="draft-error">
          {errorSummary(draft.error)}
        </p>
      ) : identityReady && definition ? (
        <fieldset disabled={inputsDisabled} className="min-w-0">
          <div className="grid gap-4 lg:grid-cols-[1fr_320px]">
          <div className="space-y-4">
            <div className="space-y-1.5">
              <Label htmlFor="mock-name">Mock name</Label>
              <Input
                id="mock-name"
                data-testid="mock-name-input"
                value={definition.name}
                onChange={(e) => mutate((d) => ({ ...d, name: e.target.value }))}
                className="max-w-sm"
                aria-invalid={nameError != null}
                aria-describedby={nameError != null ? "mock-name-error" : undefined}
              />
              {nameError && (
                <p id="mock-name-error" className="text-small text-del">
                  {nameError}
                </p>
              )}
            </div>

            <EntitiesEditor
              entities={definition.entities ?? []}
              onChange={updateEntities}
              errors={errors}
              webhookNames={(definition.webhooks ?? []).map((w) => w.name)}
            />
            <WebhooksEditor webhooks={definition.webhooks ?? []} errors={errors} onChange={updateWebhooks} />

            {definition.endpoints.map((ep, i) => (
              <EndpointCard
                key={endpointKeys[i] ?? i}
                index={i}
                endpoint={ep}
                entityTypes={(definition.entities ?? []).map((e) => e.type)}
                definition={definition}
                onChange={(patch) => updateEndpoint(i, patch)}
                onRemove={() => removeEndpoint(i)}
                onBodyValidityChange={(valid) => markBodyValidity(endpointKeys[i] ?? null, valid)}
                errorFor={fieldPointer(i, errors)}
              />
            ))}

            <Button
              variant="secondary"
              onClick={() =>
                mutate((d) => {
                  d.endpoints.push(emptyEndpoint());
                  return d;
                })
              }
            >
              Add endpoint
            </Button>
          </div>

          {jsonOpen && <Card>
            <CardHeader>
              <CardTitle className="text-ui">Mock as JSON</CardTitle>
              <CardDescription className="text-small">Read-only view of the draft as it is now.</CardDescription>
            </CardHeader>
            <CardContent>
              <pre className="max-h-96 overflow-auto rounded-base bg-field p-3 text-small" data-testid="definition-preview">
                {preview}
              </pre>
            </CardContent>
          </Card>}
          </div>
        </fieldset>
      ) : (
        <p className="text-ui text-muted">Loading draft…</p>
      )}
    </section>
  );
}

/** Collects server errors for one endpoint into a subfield -> message record. */
function fieldPointer(index: number, errors: ServerErrors): Record<string, string> {
  const out: Record<string, string> = {};
  const prefix = `/endpoints/${index}`;
  for (const e of errors) {
    const p = pointerOf(e);
    if (p === prefix) {
      out["_self"] = `${e.code}: ${e.message}`;
    } else if (p.startsWith(prefix + "/")) {
      out[p.slice(prefix.length + 1)] = `${e.code}: ${e.message}`;
    }
  }
  return out;
}

/** Renders one field-anchored validation message with an id for aria-describedby. */
function FieldError({ field, index, errorFor }: { field: string; index: number; errorFor: Record<string, string> }) {
  const message = errorFor[field];
  if (!message) {
    return null;
  }
  const id = `ep-${index}-${field.replace(/[^a-zA-Z0-9-]/g, "-")}-error`;
  return (
    <p id={id} className="text-small text-del">
      {message}
    </p>
  );
}

/** Editable key/value rows plus an add row; commits are atomic. */
function KeyValueEditor({
  section,
  entries,
  onCommit,
  fieldBase,
  index,
  errorFor,
}: {
  section: string;
  entries: Array<[string, string]>;
  onCommit: (from: string, to: string, value: string, remove: boolean) => void;
  fieldBase: string;
  index: number;
  errorFor: Record<string, string>;
}) {
  const [addKey, setAddKey] = React.useState("");
  const [addValue, setAddValue] = React.useState("");

  function add() {
    const key = addKey.trim();
    if (key) {
      // Add inserts even with an empty value; removal uses the × button.
      onCommit(key, key, addValue, false);
      setAddKey("");
      setAddValue("");
    }
  }

  function errorIdFor(field: string): string | undefined {
    return errorFor[`${fieldBase}/${field}`] != null
      ? `ep-${index}-${`${fieldBase}/${field}`.replace(/[^a-zA-Z0-9-]/g, "-")}-error`
      : undefined;
  }

  return (
    <div className="space-y-1">
      {entries.map(([k, v]) => (
        <div key={k} className="flex items-center gap-2">
          <Input
            defaultValue={k}
            placeholder="key"
            className="w-40 font-mono text-small"
            onBlur={(e) => {
              const newKey = e.target.value.trim();
              if (!newKey) {
                e.target.value = k; // empty edit reverts
              } else if (newKey !== k) {
                onCommit(k, newKey, v, false);
              }
            }}
            aria-label={`${section} key`}
            aria-invalid={errorFor[`${fieldBase}/${k}`] != null}
            aria-describedby={errorIdFor(k)}
          />
          <Input
            defaultValue={v}
            className="flex-1 font-mono text-small"
            // Local draft semantics: clearing/replacing is transient until blur,
            // so an empty intermediate value never deletes the row mid-edit.
            // Deletion is only via the × button.
            onBlur={(e) => {
              const next = e.target.value;
              if (next !== v) {
                onCommit(k, k, next, false);
              }
            }}
            onKeyDown={(e) => {
              if (e.key === "Enter") {
                (e.target as HTMLInputElement).blur();
              }
            }}
            aria-label={`${section} value`}
            aria-invalid={errorFor[`${fieldBase}/${k}`] != null}
            aria-describedby={errorIdFor(k)}
          />
          <Button variant="ghost" size="icon" aria-label={`Remove ${section} ${k}`} onClick={() => onCommit(k, k, "", true)}>
            ×
          </Button>
          <FieldError field={`${fieldBase}/${k}`} index={index} errorFor={errorFor} />
        </div>
      ))}
      <div className="flex items-center gap-2">
        <Input
          value={addKey}
          onChange={(e) => setAddKey(e.target.value)}
          placeholder={`+ ${section} key`}
          className="w-40 font-mono text-small"
          aria-label={`Add ${section} key`}
        />
        <Input
          value={addValue}
          onChange={(e) => setAddValue(e.target.value)}
          placeholder="value"
          className="flex-1 font-mono text-small"
          aria-label={`Add ${section} value`}
          onKeyDown={(e) => {
            if (e.key === "Enter") {
              add();
            }
          }}
        />
        <Button variant="outline" size="sm" type="button" onClick={add} aria-label={`Add ${section}`}>
          Add
        </Button>
      </div>
    </div>
  );
}

function EndpointCard({
  index,
  endpoint,
  entityTypes,
  definition,
  onChange,
  onRemove,
  onBodyValidityChange,
  errorFor,
}: {
  index: number;
  endpoint: EndpointDef;
  entityTypes: string[];
  definition: Definition;
  onChange: (patch: Partial<EndpointDef>) => void;
  onRemove: () => void;
  onBodyValidityChange: (valid: boolean) => void;
  errorFor: Record<string, string>;
}) {
  const binding = endpoint.entity;
  const pathParams = Array.from(endpoint.path.matchAll(/\{([A-Za-z0-9_]+)\}/g), (m) => m[1] ?? "");
  const res = endpoint.response;
  const bodyText = res.bodyJson === undefined ? "" : JSON.stringify(res.bodyJson, null, 2);
  const [bodyDraft, setBodyDraft] = React.useState(bodyText);
  const [bodyInvalid, setBodyInvalid] = React.useState(false);
  const validityCallback = React.useRef(onBodyValidityChange);

  // Keep the callback ref current without writing during render.
  React.useEffect(() => {
    validityCallback.current = onBodyValidityChange;
  }, [onBodyValidityChange]);

  // Report validity flips only.
  React.useEffect(() => {
    validityCallback.current(!bodyInvalid);
  }, [bodyInvalid]);

  function applyBody(text: string) {
    setBodyDraft(text);
    if (text.trim() === "") {
      setBodyInvalid(false);
      onChange({ response: { ...res, bodyJson: undefined } });
      return;
    }
    try {
      onChange({ response: { ...res, bodyJson: JSON.parse(text) } });
      setBodyInvalid(false);
    } catch {
      setBodyInvalid(true);
    }
  }

  /** Atomic insert/rename/remove so two updates never race on one snapshot. */
  function commitMatchEntry(section: MatchSection, from: string, to: string, value: string, remove: boolean) {
    const match = { ...(endpoint.match ?? {}) };
    const current = { ...(match[section] ?? {}) };
    if (from !== to) {
      delete current[from];
    }
    if (remove) {
      delete current[to];
    } else {
      current[to] = value;
    }
    if (Object.keys(current).length === 0) {
      delete match[section];
    } else {
      match[section] = current;
    }
    onChange({ match: Object.keys(match).length === 0 ? undefined : match });
  }

  function commitResponseHeader(from: string, to: string, value: string, remove: boolean) {
    const headers = { ...(res.headers ?? {}) };
    if (from !== to) {
      delete headers[from];
    }
    if (remove) {
      delete headers[to];
    } else {
      headers[to] = value;
    }
    onChange({ response: { ...res, headers: Object.keys(headers).length === 0 ? undefined : headers } });
  }

  function describedBy(...fields: string[]): string | undefined {
    const ids = fields
      .filter((f) => errorFor[f] != null)
      .map((f) => `ep-${index}-${f.replace(/[^a-zA-Z0-9-]/g, "-")}-error`);
    // Errors nested under bodyJson (e.g. response/bodyJson/amount) aggregate
    // onto the body textarea's own error element.
    if (ids.length === 0 && fields.includes("response/bodyJson")) {
      const nested = Object.keys(errorFor).filter((k) => k.startsWith("response/bodyJson/"));
      if (nested.length > 0) {
        return `ep-${index}-response-bodyJson-error`;
      }
    }
    return ids.length > 0 ? ids.join(" ") : undefined;
  }

  const matchCount = Object.values(endpoint.match ?? {}).reduce((n, v) => n + Object.keys(v ?? {}).length, 0);
  const headerCount = Object.keys(res.headers ?? {}).length;
  const faultCount = endpoint.faults?.steps.filter((st) => st.kind !== "none").length ?? 0;
  const problems = (prefix: string) => Object.keys(errorFor).filter((k) => k === prefix || k.startsWith(prefix + "/")).length;
  const tabs: Array<{ id: string; label: string; count?: string; problems: number; show: boolean }> = [
    { id: "response", label: "Response", problems: problems("response") - problems("response/headers"), show: true },
    { id: "match", label: "Match", count: matchCount > 0 ? String(matchCount) : undefined, problems: problems("match"), show: binding == null },
    { id: "state", label: "State", problems: problems("entity"), show: entityTypes.length > 0 || binding != null },
    { id: "faults", label: "Faults", count: faultCount > 0 ? `${faultCount} in revision` : undefined, problems: problems("faults"), show: true },
    { id: "idempotency", label: "Idempotency", problems: problems("entity/idempotencyKey"), show: binding?.action === "create" },
    { id: "headers", label: "Headers", count: headerCount > 0 ? String(headerCount) : undefined, problems: problems("response/headers"), show: true },
  ];
  const visible = tabs.filter((t) => t.show);
  const [tab, setTab] = React.useState("response");
  const activeTab = visible.some((t) => t.id === tab) ? tab : "response";
  const sentence = describeEndpoint(endpoint, definition);

  return (
    <section data-testid={`endpoint-card-${index}`} className="border border-line">
      <div className="flex items-center gap-2 px-3 pt-2.5">
        <h3 className="font-semibold">
          Endpoint {endpoint.id ? <span className="font-mono text-muted">{endpoint.id}</span> : `#${index + 1}`}
        </h3>
        <Button variant="ghost" size="sm" className="ml-auto" onClick={onRemove} aria-label={`Remove endpoint ${index + 1}`}>
          Remove
        </Button>
      </div>
      <div className="space-y-3 px-3 pb-3">
        <div className="flex gap-2">
          <div className="space-y-1">
            <Label htmlFor={`ep-${index}-method`}>Method</Label>
            <Select
              id={`ep-${index}-method`}
              label="Method"
              value={endpoint.method}
              onChange={(v) => onChange({ method: v as EndpointDef["method"] })}
              options={METHODS.map((m) => ({ value: m, label: m }))}
              className="w-28"
              disabled={binding != null}
              title={binding != null ? "Fixed by the state binding" : undefined}
              invalid={errorFor["method"] != null}
              describedBy={describedBy("method")}
            />
            <FieldError field="method" index={index} errorFor={errorFor} />
          </div>
          <div className="flex-1 space-y-1">
            <Label htmlFor={`ep-${index}-path`}>Path</Label>
            <Input
              id={`ep-${index}-path`}
              value={endpoint.path}
              onChange={(e) => onChange({ path: e.target.value })}
              placeholder="/transfers/{id}"
              className="font-mono"
              aria-invalid={errorFor["path"] != null}
              aria-describedby={describedBy("path", "_self")}
            />
            <FieldError field="path" index={index} errorFor={errorFor} />
            <FieldError field="_self" index={index} errorFor={errorFor} />
          </div>
        </div>


        <p className="text-muted" data-testid={`endpoint-sentence-${index}`}>
          {sentence.map((piece, k) =>
            piece.data ? (
              <span key={k} className="font-mono text-mono text-ink">
                {piece.text}
              </span>
            ) : (
              <React.Fragment key={k}>{piece.text}</React.Fragment>
            ),
          )}
        </p>
        <div role="tablist" aria-label="Endpoint sections" className="flex gap-[18px] border-b border-line">
          {visible.map((t) => (
            <button
              key={t.id}
              type="button"
              role="tab"
              id={`ep-${index}-tab-${t.id}`}
              aria-selected={activeTab === t.id}
              aria-controls={`ep-${index}-panel-${t.id}`}
              onClick={() => setTab(t.id)}
              className={"-mb-px border-b-2 pb-2 " + (activeTab === t.id ? "border-accent text-ink" : "border-transparent text-muted hover:text-ink")}
            >
              {t.label}
              {t.count && <small className="ml-1.5 text-small text-muted">{t.count}</small>}
              {t.problems > 0 && <small className="ml-1.5 text-small text-del">{t.problems} to fix</small>}
            </button>
          ))}
        </div>

        <div role="tabpanel" id={`ep-${index}-panel-response`} aria-labelledby={`ep-${index}-tab-response`} hidden={activeTab !== "response"} className="space-y-3">
        <div className="flex gap-2">
          <div className="space-y-1">
            <Label htmlFor={`ep-${index}-status`}>Response status</Label>
            <Input
              id={`ep-${index}-status`}
              inputMode="numeric"
              value={String(res.status)}
              onChange={(e) => onChange({ response: { ...res, status: Number(e.target.value.replace(/\D/g, "")) } })}
              className="w-24 font-mono"
              aria-invalid={errorFor["response/status"] != null}
              aria-describedby={describedBy("response/status")}
            />
            <FieldError field="response/status" index={index} errorFor={errorFor} />
          </div>
          <div className="space-y-1">
            <Label htmlFor={`ep-${index}-delay`}>Delay</Label>
            <DurationInput
              id={`ep-${index}-delay`}
              label="Delay"
              valueMs={res.delayMs ?? 0}
              max={60_000}
              onChange={(ms) => onChange({ response: { ...res, delayMs: ms === 0 ? undefined : ms } })}
              className="w-28"
              invalid={errorFor["response/delayMs"] != null}
              describedBy={describedBy("response/delayMs")}
            />
            <FieldError field="response/delayMs" index={index} errorFor={errorFor} />
          </div>
        </div>


        <div className="space-y-1">
          <Label htmlFor={`ep-${index}-body`}>Response body JSON</Label>
          <textarea
            id={`ep-${index}-body`}
            value={bodyDraft}
            onChange={(e) => applyBody(e.target.value)}
            rows={4}
            className="flex w-full rounded-base border bg-transparent p-3 font-mono text-small  outline-none focus-visible:border-ink focus-visible:/50 focus-visible:ring-[3px]"
            aria-invalid={
              bodyInvalid ||
              errorFor["response/bodyJson"] != null ||
              Object.keys(errorFor).some((k) => k.startsWith("response/bodyJson/"))
            }
            aria-describedby={describedBy("response/bodyJson", "response/body")}
            placeholder={'{"transferId":"{{randomValue type=\'UUID\'}}"}'}
          />
          {bodyInvalid && (
            <p className="text-small text-del" data-testid="body-json-invalid">
              Body is not valid JSON. Fix it before saving or publishing.
            </p>
          )}
          {binding != null && (
            <p className="text-small text-muted" data-testid={`endpoint-instance-hint-${index}`}>
              {"Available in the body: {{instance.key}}, {{instance.state}}, {{instance.createdAt}}, {{instance.updatedAt}}"}
            </p>
          )}
          <FieldError field="response/bodyJson" index={index} errorFor={errorFor} />
          {Object.keys(errorFor).some((k) => k.startsWith("response/bodyJson/")) && (
            <p id={`ep-${index}-response-bodyJson-error`} className="text-small text-del">
              {Object.entries(errorFor)
                .filter(([k]) => k.startsWith("response/bodyJson/"))
                .map(([, message]) => message)
                .join(" ")}
            </p>
          )}
          <FieldError field="response/body" index={index} errorFor={errorFor} />
        </div>

        </div>
        <div role="tabpanel" id={`ep-${index}-panel-match`} aria-labelledby={`ep-${index}-tab-match`} hidden={activeTab !== "match"} className="space-y-3">
          <p className="text-muted">A request must meet every rule to reach this endpoint. Others fall through to the next match or get 404.</p>
        {binding == null && (
          <div className="grid gap-3 sm:grid-cols-3">
            {MATCH_SECTIONS.map((s) => {
              const entries = Object.entries(endpoint.match?.[s.id] ?? {});
              return (
                <div key={s.id} className="space-y-1">
                  <Label>{s.label}</Label>
                  <KeyValueEditor
                    section={s.label}
                    entries={entries}
                    onCommit={(from, to, value, remove) => commitMatchEntry(s.id, from, to, value, remove)}
                    fieldBase={`match/${s.id}`}
                    index={index}
                    errorFor={errorFor}
                  />
                  <FieldError field={`match/${s.id}`} index={index} errorFor={errorFor} />
                </div>
              );
            })}
          </div>
        )}
        <FieldError field="match" index={index} errorFor={errorFor} />


        </div>
        <div role="tabpanel" id={`ep-${index}-panel-state`} aria-labelledby={`ep-${index}-tab-state`} hidden={activeTab !== "state"} className="space-y-3">
        {(entityTypes.length > 0 || binding != null) && (
          <div className="flex flex-wrap gap-2" data-testid={`endpoint-state-${index}`}>
            <div className="space-y-1">
              <Label htmlFor={`ep-${index}-entity-action`}>State binding</Label>
              <Select
                id={`ep-${index}-entity-action`}
                label="State binding"
                testId={`endpoint-entity-action-${index}`}
                value={binding?.action ?? "none"}
                options={[
                  { value: "none", label: "Nothing" },
                  { value: "create", label: "Creates an item" },
                  { value: "read", label: "Reads an item" },
                ]}
                onChange={(choice) => {
                  const type = binding?.type ?? entityTypes[0] ?? "";
                  if (choice === "create") {
                    onChange({ entity: { type, action: "create" }, method: "POST", match: undefined });
                  } else if (choice === "read") {
                    onChange({
                      entity: { type, action: "read", keyPathParam: pathParams[0] },
                      method: "GET",
                      match: undefined,
                    });
                  } else {
                    onChange({ entity: undefined });
                  }
                }}
                className="w-44"
              />
            </div>
            {binding != null && (
              <div className="space-y-1">
                <Label htmlFor={`ep-${index}-entity-type`}>Flow</Label>
                <Select
                  id={`ep-${index}-entity-type`}
                  label="Flow"
                  value={binding.type}
                  onChange={(v) => onChange({ entity: { ...binding, type: v } })}
                  options={[
                    ...(entityTypes.includes(binding.type) ? [] : [{ value: binding.type, label: binding.type || "(none)" }]),
                    ...entityTypes.map((t) => ({ value: t, label: t })),
                  ]}
                  className="w-40 font-mono"
                  invalid={errorFor["entity/type"] != null}
                  describedBy={describedBy("entity/type")}
                />
                <FieldError field="entity/type" index={index} errorFor={errorFor} />
              </div>
            )}
            {binding?.action === "read" && (
              <div className="space-y-1">
                <Label htmlFor={`ep-${index}-entity-key`}>Key path parameter</Label>
                <Select
                  id={`ep-${index}-entity-key`}
                  label="Key path parameter"
                  value={binding.keyPathParam ?? ""}
                  onChange={(v) => onChange({ entity: { ...binding, keyPathParam: v } })}
                  disabled={pathParams.length === 0}
                  options={[
                    ...(binding.keyPathParam != null && !pathParams.includes(binding.keyPathParam)
                      ? [{ value: binding.keyPathParam, label: binding.keyPathParam }]
                      : []),
                    ...(pathParams.length === 0 && binding.keyPathParam == null ? [{ value: "", label: "(none)" }] : []),
                    ...pathParams.map((p) => ({ value: p, label: p })),
                  ]}
                  className="w-40 font-mono"
                  invalid={errorFor["entity/keyPathParam"] != null}
                  describedBy={
                    [pathParams.length === 0 ? `ep-${index}-entity-key-hint` : undefined, describedBy("entity/keyPathParam")]
                      .filter(Boolean)
                      .join(" ") || undefined
                  }
                />
                {pathParams.length === 0 && (
                  <p id={`ep-${index}-entity-key-hint`} className="text-small text-muted">
                    {"Add a {param} segment to the path first"}
                  </p>
                )}
                <FieldError field="entity/keyPathParam" index={index} errorFor={errorFor} />
              </div>
            )}
            <FieldError field="entity" index={index} errorFor={errorFor} />
          </div>
        )}


        </div>
        <div role="tabpanel" id={`ep-${index}-panel-faults`} aria-labelledby={`ep-${index}-tab-faults`} hidden={activeTab !== "faults"} className="space-y-3">
        <FaultsEditor
          index={index}
          faults={endpoint.faults}
          isCreate={binding?.action === "create"}
          errorFor={errorFor}
          onChange={(faults) => onChange({ faults })}
        />


        </div>
        <div role="tabpanel" id={`ep-${index}-panel-idempotency`} aria-labelledby={`ep-${index}-tab-idempotency`} hidden={activeTab !== "idempotency"} className="space-y-3">
          {binding?.action === "create" && (
            <div className="flex flex-wrap gap-2">
            {binding?.action === "create" && (
              <div className="space-y-1">
                <Label htmlFor={`ep-${index}-entity-idempotency`}>Idempotency-Key</Label>
                <Select
                  id={`ep-${index}-entity-idempotency`}
                  label="Idempotency-Key"
                  value={binding.idempotencyKey ?? "optional"}
                  onChange={(v) => onChange({ entity: { ...binding, idempotencyKey: v as "optional" | "required" } })}
                  options={[
                    { value: "optional", label: "Optional", hint: "a repeated key replays the first answer" },
                    { value: "required", label: "Required", hint: "a call without a key gets 400" },
                  ]}
                  className="w-72"
                  invalid={errorFor["entity/idempotencyKey"] != null}
                  describedBy={describedBy("entity/idempotencyKey")}
                />
                <FieldError field="entity/idempotencyKey" index={index} errorFor={errorFor} />
              </div>
            )}

            </div>
          )}
        </div>
        <div role="tabpanel" id={`ep-${index}-panel-headers`} aria-labelledby={`ep-${index}-tab-headers`} hidden={activeTab !== "headers"} className="space-y-3">
        <div className="space-y-1">
          <Label htmlFor={`ep-${index}-res-headers-add-key`}>Response headers</Label>
          <KeyValueEditor
            section="Response header"
            entries={Object.entries(res.headers ?? {})}
            onCommit={(from, to, value, remove) => commitResponseHeader(from, to, value, remove)}
            fieldBase="response/headers"
            index={index}
            errorFor={errorFor}
          />
        </div>


        </div>
      </div>
    </section>
  );
}
