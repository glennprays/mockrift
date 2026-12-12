import { DurationInput } from "@/components/ui/duration-input";
import { Input } from "@/components/ui/input";
import { IntegerInput } from "@/components/ui/integer-input";
import { Select } from "@/components/ui/combo";
import type { DataAction, EndpointItem, Json, ResourceItem } from "@/lib/v2";
import { bodyToText, textToBody } from "./body";
import { CodeArea, ErrorLine, KeyValueEditor, Segmented, useFieldError } from "./fields";

const ACTIONS: Array<{ value: DataAction; label: string }> = [
  { value: "none", label: "None" },
  { value: "create", label: "Create" },
  { value: "read", label: "Read" },
  { value: "update", label: "Update" },
  { value: "delete", label: "Delete" },
];

/** What the call does to stored data. State changes and events for the resource are set on the resource. */
export function DataEditor({ endpoint, resources, onChange, onOpenResource, tabKey }: {
  endpoint: EndpointItem;
  resources: ResourceItem[];
  onChange: (next: EndpointItem) => void;
  onOpenResource: (id: string) => void;
  tabKey: string;
}) {
  const data = endpoint.data;
  const resource = resources.find((r) => r.id === data.resourceId);
  const error = useFieldError("data.resourceId");
  const mappingError = useFieldError("data.mapping");
  const set = (patch: Partial<EndpointItem["data"]>) => onChange({ ...endpoint, data: { ...data, ...patch } });
  return (
    <div className="grid max-w-[820px] gap-3 px-4 py-3" data-testid="data-editor">
      <p>What this call does to stored data.</p>
      <Segmented label="Data action" value={data.action} options={ACTIONS} onChange={(action) => set({ action, resourceId: action === "none" ? null : data.resourceId })} />
      {data.action !== "none" && (
        <div className="grid grid-cols-[130px_minmax(0,1fr)] rounded-base border border-line">
          <span className="border-r border-b border-line px-2.5 py-[7px] text-muted">Resource</span>
          <div className="border-b border-line px-1.5 py-1">
            {resources.length === 0 ? (
              <span className="px-1 text-muted">No resource yet. Create one from the tree.</span>
            ) : (
              <Select
                label="Resource"
                value={data.resourceId ?? ""}
                options={[{ value: "", label: "Pick a resource" }, ...resources.map((r) => ({ value: r.id!, label: r.name }))]}
                onChange={(v) => set({ resourceId: v === "" ? null : v })}
                invalid={!!error}
              />
            )}
            <ErrorLine id="resource-err" message={error} />
          </div>
          {(data.action === "create" || data.action === "update") && (
            <>
              <span className="border-r border-b border-line px-2.5 py-[7px] text-muted">{data.action === "create" ? "New record" : "Changes"}</span>
              <div className="border-b border-line">
                <KeyValueEditor label="Field mapping" value={data.mapping as Record<string, string>} resetKey={tabKey} onChange={(mapping) => set({ mapping })} addLabel="+ Add field" keyPlaceholder="amount" valuePlaceholder="{{request.body.amount}}" />
                <p className="px-2.5 py-1.5 text-small text-muted">With no fields listed, the fields of the request body are stored. Mapped values are template values.</p>
                <ErrorLine id="mapping-err" message={mappingError} />
              </div>
            </>
          )}
          {data.action === "create" && (
            <>
              <span className="border-r border-b border-line px-2.5 py-[7px] text-muted">Starts in</span>
              <span className="border-b border-line px-2.5 py-[7px] font-mono text-mono">{resource?.initialState ?? "no states"}</span>
              <span className="border-r border-line px-2.5 py-[7px] text-muted">Callback URL</span>
              <span className="px-2.5 py-[7px]">
                <Segmented
                  label="Callback source"
                  value={data.callbackFrom}
                  options={[{ value: "header", label: "From Mockrift-Callback-Url" }, { value: "none", label: "Mock receivers" }]}
                  onChange={(callbackFrom) => set({ callbackFrom })}
                />
              </span>
            </>
          )}
        </div>
      )}
      {resource && (
        <p className="text-muted">
          State changes and webhooks for {resource.name} are set on the{" "}
          <button type="button" onClick={() => onOpenResource(resource.id!)} className="text-ink underline underline-offset-2">
            resource
          </button>
          .
        </p>
      )}
    </div>
  );
}

const MODES = [
  { value: "off", label: "Off" },
  { value: "optional", label: "Optional" },
  { value: "required", label: "Required" },
] as const;

export function IdempotencyEditor({ endpoint, onChange, tabKey }: { endpoint: EndpointItem; onChange: (next: EndpointItem) => void; tabKey: string }) {
  const idem = endpoint.idempotency;
  const set = (patch: Partial<EndpointItem["idempotency"]>) => onChange({ ...endpoint, idempotency: { ...idem, ...patch } });
  const headerError = useFieldError("idempotency.header");
  const ttlError = useFieldError("idempotency.ttlSeconds");
  const statusError = useFieldError("idempotency.conflictStatus");
  const custom = idem.conflictBody !== undefined && idem.conflictBody !== null;
  return (
    <div className="grid max-w-[820px] gap-3 px-4 py-3" data-testid="idempotency-editor">
      <p>A client repeating a call with the same key gets the first answer back instead of creating another record.</p>
      <Segmented label="Idempotency" value={idem.mode} options={[...MODES]} onChange={(mode) => set({ mode })} />
      {idem.mode !== "off" && (
        <div className="grid grid-cols-[170px_minmax(0,1fr)] rounded-base border border-line">
          <label htmlFor={`${tabKey}-ih`} className="border-r border-b border-line px-2.5 py-[7px] text-muted">Header</label>
          <div className="border-b border-line px-1.5 py-1">
            <Input id={`${tabKey}-ih`} value={idem.header} aria-invalid={headerError ? true : undefined} onChange={(e) => set({ header: e.target.value })} className="border-0 bg-transparent font-mono text-mono" />
            <ErrorLine id="ih-err" message={headerError} />
          </div>
          <span className="border-r border-b border-line px-2.5 py-[7px] text-muted">A replay returns</span>
          <span className="border-b border-line px-2.5 py-[7px]">The first response, with <code className="font-mono text-mono">Idempotent-Replayed: true</code></span>
          <label htmlFor={`${tabKey}-ics`} className="border-r border-b border-line px-2.5 py-[7px] text-muted">Same key, another body</label>
          <div className="border-b border-line px-1.5 py-1">
            <IntegerInput id={`${tabKey}-ics`} value={idem.conflictStatus} aria-invalid={statusError ? true : undefined} onChange={(v) => set({ conflictStatus: v ?? 0 })} className="w-24 border-0 bg-transparent" />
            <ErrorLine id="ics-err" message={statusError} />
            <label className="ml-2 inline-flex items-center gap-2 text-muted">
              <button type="button" role="switch" aria-checked={custom} aria-label="Custom conflict body" className="mr-switch" onClick={() => set({ conflictBody: custom ? null : { error: "idempotency_key_reused" } })} />
              Custom body
            </label>
          </div>
          {custom && (
            <>
              <span className="border-r border-b border-line px-2.5 py-[7px] text-muted">Conflict body</span>
              <div className="border-b border-line p-1.5">
                <CodeArea label="Conflict body" minRows={3} value={bodyToText(idem.conflictBody as Json)} onChange={(t) => set({ conflictBody: textToBody(t) })} />
              </div>
            </>
          )}
          <label htmlFor={`${tabKey}-itl`} className="border-r border-line px-2.5 py-[7px] text-muted">Kept for</label>
          <div className="px-1.5 py-1">
            <DurationInput id={`${tabKey}-itl`} label="Keep keys for" valueMs={idem.ttlSeconds * 1000} max={7 * 86_400_000} onChange={(ms) => set({ ttlSeconds: Math.max(60, Math.round(ms / 1000)) })} invalid={!!ttlError} className="w-28 border-0 bg-transparent" />
            <ErrorLine id="itl-err" message={ttlError} />
          </div>
        </div>
      )}
    </div>
  );
}
