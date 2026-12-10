import type { components } from "./api-schema";
import { apiError, getJson, sendJson, url } from "./api";

/** Typed client for the v2 mock model (docs/product/workbench-v2-items.md). Bodies are plain JSON values. */

export type MockSummary = components["schemas"]["MockSummary"];
export type MockCall = components["schemas"]["MockCall"];
export type PreviewResult = components["schemas"]["PreviewResult"];
export type MockRevisionInfo = components["schemas"]["MockRevisionInfo"];

export type Json = null | boolean | number | string | Json[] | { [key: string]: Json };

export type Rule = { source: "header" | "query" | "path" | "body"; name: string; op: "equals" | "not_equals" | "contains" | "exists"; value: string };

export type ResponseDef = {
  id?: string;
  name: string;
  status: number;
  delayMs: number;
  headers: Record<string, string>;
  body: Json;
  rule: Rule | null;
  /** What Send posts when this response is the one being tried. Credentials are never kept. */
  exampleRequest?: { headers: Record<string, string>; body: Json };
};

export type DataAction = "none" | "create" | "read" | "update" | "delete";

export type EndpointItem = {
  id?: string;
  name: string;
  method: string;
  path: string;
  data: { action: DataAction; resourceId: string | null; mapping: Record<string, string>; callbackFrom: "header" | "none" };
  responses: ResponseDef[];
  idempotency: { mode: "off" | "optional" | "required"; header: string; ttlSeconds: number; conflictStatus: number; conflictBody?: Json };
  touchedRevision?: number;
  updatedBy?: string;
  updatedAt?: string;
};

export type ResourceItem = {
  id?: string;
  name: string;
  states: string[];
  initialState: string | null;
  stateChanges: Array<{
    id?: string;
    from: string;
    to: string;
    trigger: { type: "after"; afterMs: number } | { type: "call"; endpointId: string } | { type: "scenario" };
    emits: string | null;
  }>;
  initialRecords: Array<Record<string, Json>>;
  touchedRevision?: number;
};

export type ScenarioItem = {
  id?: string;
  name: string;
  slug: string;
  effects: Array<{
    id?: string;
    kind: string;
    target: { endpointId?: string; resourceId?: string };
    params: Record<string, Json>;
    pattern: { type: "always" | "every_nth" | "percent" | "next_n"; n?: number };
  }>;
  touchedRevision?: number;
};

export type MockView = {
  mock: { id: string; slug: string; name: string; receivers: string[] };
  currentRevision: number;
  endpoints: EndpointItem[];
  resources: ResourceItem[];
  scenarios: ScenarioItem[];
};

export type ItemKind = "endpoint" | "resource" | "scenario";

export type FieldError = { field: string; message: string };

/** Everything a failed save can say, in the shapes the editor reacts to. */
export class SaveError extends Error {
  constructor(
    public code: string,
    message: string,
    public details: Array<Record<string, unknown>>,
  ) {
    super(message);
  }
  get fields(): FieldError[] {
    return this.code === "VALIDATION" ? (this.details as unknown as FieldError[]) : [];
  }
}

async function wrap<T>(run: () => Promise<T>): Promise<T> {
  try {
    return await run();
  } catch (e) {
    const err = e as { code?: string; message?: string; details?: unknown[] };
    if (err && typeof err.code === "string") {
      throw new SaveError(err.code, err.message ?? "", (err.details ?? []) as Array<Record<string, unknown>>);
    }
    throw e;
  }
}

export const listMocks = (signal?: AbortSignal) => getJson<{ items: MockSummary[] }>(url("/api/v1/mocks"), signal);

export const fetchMock = (mockId: string, signal?: AbortSignal) =>
  getJson<MockView>(url("/api/v1/mocks/{mockId}", { mockId }), signal);

export const createMock = (name: string, slug?: string) =>
  wrap(() => sendJson<{ mock: MockSummary; signingSecret: string }>("POST", url("/api/v1/mocks"), { name, slug }));

export type SaveFlags = { force?: boolean; confirmReset?: boolean };

export const createItem = (mockId: string, kind: ItemKind, item: unknown, flags: SaveFlags = {}) =>
  wrap(() =>
    sendJson<{ item: Record<string, Json>; revision: number; created: boolean }>(
      "POST",
      url("/api/v1/mocks/{mockId}/items/{kind}", { mockId, kind }),
      { item, ...flags },
    ),
  );

export const saveItem = (mockId: string, kind: ItemKind, id: string, baseRevision: number, item: unknown, flags: SaveFlags = {}) =>
  wrap(() =>
    sendJson<{ item: Record<string, Json>; revision: number; created: boolean }>(
      "PUT",
      url("/api/v1/mocks/{mockId}/items/{kind}/{id}", { mockId, kind, id }),
      { baseRevision, item, ...flags },
    ),
  );

export const deleteItem = (mockId: string, kind: ItemKind, id: string, confirmReset = false) =>
  wrap(() =>
    sendJson<{ revision: number }>(
      "DELETE",
      url("/api/v1/mocks/{mockId}/items/{kind}/{id}", { mockId, kind, id }) + (confirmReset ? "?confirmReset=true" : ""),
    ),
  );

export type PreviewInput = {
  mockId: string | null;
  endpointId: string | null;
  endpoint: unknown;
  request: { method: string; path: string; headers?: Record<string, string>; query?: Record<string, string>; body?: unknown };
};

export const sendPreview = (input: PreviewInput) => wrap(() => sendJson<PreviewResult>("POST", url("/api/v1/preview"), input));

export const listCalls = (mockId: string, opts: { endpointId?: string; unmatched?: boolean; limit?: number } = {}, signal?: AbortSignal) => {
  const q = new URLSearchParams();
  if (opts.endpointId) q.set("endpointId", opts.endpointId);
  if (opts.unmatched) q.set("unmatched", "true");
  if (opts.limit) q.set("limit", String(opts.limit));
  const qs = q.toString();
  return getJson<{ items: MockCall[] }>(url("/api/v1/mocks/{mockId}/calls", { mockId }) + (qs ? `?${qs}` : ""), signal);
};

export const listRevisions = (mockId: string, signal?: AbortSignal) =>
  getJson<{ items: MockRevisionInfo[] }>(url("/api/v1/mocks/{mockId}/revisions", { mockId }), signal);

export { apiError };

/** A blank endpoint the way a new tab starts: one 200 OK with an empty body. */
export function blankEndpoint(): EndpointItem {
  return {
    name: "",
    method: "GET",
    path: "",
    data: { action: "none", resourceId: null, mapping: {}, callbackFrom: "none" },
    responses: [{ name: "", status: 200, delayMs: 0, headers: {}, body: null, rule: null, exampleRequest: { headers: {}, body: null } }],
    idempotency: { mode: "off", header: "Idempotency-Key", ttlSeconds: 86400, conflictStatus: 409 },
  };
}

/** One sentence about what the endpoint does, generated from the definition. */
export function sentence(ep: EndpointItem, resources: ResourceItem[]): string {
  const res = ep.data.resourceId ? resources.find((r) => r.id === ep.data.resourceId) : undefined;
  const def = ep.responses.find((r) => r.rule == null) ?? ep.responses[0];
  const base = def ? `Answers ${def.status}` : "Has no response yet";
  const rules = ep.responses.filter((r) => r.rule != null).length;
  const parts = [base + (rules > 0 ? `, or another response when ${rules === 1 ? "its rule matches" : `one of ${rules} rules matches`}` : "")];
  if (res) {
    const verb = { create: "creates a record in", read: "reads a record from", update: "updates a record in", delete: "deletes a record from", none: "" }[ep.data.action];
    if (verb) parts.push(`${verb} ${res.name}`);
    if (ep.data.action === "create" && res.initialState) parts.push(`starting in ${res.initialState}`);
    const emits = res.stateChanges.filter((c) => c.emits).map((c) => c.emits as string);
    if (ep.data.action === "create" && emits.length > 0) parts.push(`and sends ${emits[0]} to the receivers`);
  }
  if (ep.idempotency.mode !== "off") parts.push(`${ep.idempotency.mode === "required" ? "needs" : "accepts"} an ${ep.idempotency.header}`);
  return parts.join(", ").replace(/, and /, ", and ") + ".";
}

export type SessionInfo = components["schemas"]["MockSession"];
export type CrudProposal = { key: "create" | "list" | "read" | "update" | "delete"; exists: boolean; item: EndpointItem };

export const listSessions = (mockId: string, signal?: AbortSignal) =>
  getJson<{ items: SessionInfo[] }>(url("/api/v1/mocks/{mockId}/sessions", { mockId }), signal);

export const listRecords = (mockId: string, session: string, resourceId: string, signal?: AbortSignal) =>
  getJson<{ items: Array<Record<string, Json>> }>(
    url("/api/v1/mocks/{mockId}/sessions/{key}/records", { mockId, key: session }) + `?resourceId=${encodeURIComponent(resourceId)}`,
    signal,
  );

export const resetSession = (mockId: string, session: string, confirm = false) =>
  wrap(() => sendJson<Record<string, Json>>("POST", url("/api/v1/mocks/{mockId}/sessions/{key}/reset", { mockId, key: session }), { confirm }));

export const listCrudEndpoints = (mockId: string, resourceId: string, signal?: AbortSignal) =>
  getJson<{ items: CrudProposal[] }>(url("/api/v1/mocks/{mockId}/resources/{resourceId}/crud-endpoints", { mockId, resourceId }), signal);

export const createItems = (mockId: string, items: Array<{ kind: ItemKind; item: unknown }>, confirmReset = false) =>
  wrap(() => sendJson<{ revision: number }>("POST", url("/api/v1/mocks/{mockId}/items", { mockId }), { items, confirmReset }));

export function blankResource(): ResourceItem {
  return { name: "", states: [], initialState: null, stateChanges: [], initialRecords: [] };
}
