import { formatDuration } from "@/lib/duration";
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

const ORDINAL: Record<number, string> = { 1: "1st", 2: "2nd", 3: "3rd" };

/** One sentence for a scenario effect: "Adds 2 s", "Every 3rd call waits 30 s, then 504". */
export function effectSentence(effect: ScenarioItem["effects"][number], endpoints: EndpointItem[]): string {
  const p = effect.params;
  const ep = endpoints.find((e) => e.id === effect.target.endpointId);
  const response = ep?.responses.find((r) => r.id === p.responseId);
  const body =
    {
      use_response: `uses response ${response ? `${response.status}${response.name ? ` ${response.name}` : ""}` : "that is gone"}`,
      delay: `adds ${formatDuration(Number(p.delayMs ?? 0))}`,
      status: `answers ${p.status ?? 500}`,
      timeout: `waits ${formatDuration(Number(p.delayMs ?? 30_000))}, then 504`,
      reset_connection: "resets the connection",
      webhook_duplicate: "delivers each event twice with the same event id",
      webhook_early: "delivers the webhook before the response",
      webhook_drop: "never delivers the webhook",
      move_to_state: `moves a record to ${p.state ?? "a state"}`,
    }[effect.kind] ?? effect.kind;
  const n = effect.pattern.n ?? 1;
  const prefix =
    effect.pattern.type === "every_nth" ? `Every ${ORDINAL[n] ?? `${n}th`} call ` : effect.pattern.type === "percent" ? `On ${n}% of calls it ` : effect.pattern.type === "next_n" ? `On the next ${n} calls it ` : "";
  return prefix ? prefix + body : body.charAt(0).toUpperCase() + body.slice(1);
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

export type Activation = components["schemas"]["ScenarioActivation"];

export const fetchStatus = (signal?: AbortSignal) => getJson<{ scenarios: Activation[]; now: string }>(url("/api/v1/status"), signal);

export const turnOnScenario = (mockId: string, scenarioId: string, until: string | null) =>
  wrap(() => sendJson<Activation>("POST", url("/api/v1/mocks/{mockId}/scenarios/{scenarioId}/activation", { mockId, scenarioId }), { until }));

export const turnOffScenario = (mockId: string, scenarioId: string) =>
  wrap(() => sendJson<Record<string, never>>("DELETE", url("/api/v1/mocks/{mockId}/scenarios/{scenarioId}/activation", { mockId, scenarioId })));

export const EFFECT_KINDS: Array<{ value: string; label: string; target: "endpoint" | "resource" }> = [
  { value: "use_response", label: "Use a response", target: "endpoint" },
  { value: "delay", label: "Add delay", target: "endpoint" },
  { value: "status", label: "Fail with a status", target: "endpoint" },
  { value: "timeout", label: "Time out", target: "endpoint" },
  { value: "reset_connection", label: "Reset the connection", target: "endpoint" },
  { value: "webhook_duplicate", label: "Deliver a webhook twice", target: "resource" },
  { value: "webhook_early", label: "Deliver a webhook before the response", target: "resource" },
  { value: "webhook_drop", label: "Never deliver a webhook", target: "resource" },
  { value: "move_to_state", label: "Move a record to a state", target: "resource" },
];

export function blankScenario(): ScenarioItem {
  return { name: "", slug: "", effects: [] };
}

/** "42 min left", "1 h 5 min left", or "until turned off". */
export function timeLeft(until: string | null | undefined, now = Date.now()): string {
  if (!until) return "until turned off";
  const ms = new Date(until).getTime() - now;
  if (ms <= 0) return "ending";
  const mins = Math.ceil(ms / 60000);
  if (mins < 60) return `${mins} min left`;
  const h = Math.floor(mins / 60);
  return mins % 60 === 0 ? `${h} h left` : `${h} h ${mins % 60} min left`;
}

export type MockOverview = components["schemas"]["MockOverview"];
export type MockDelivery = components["schemas"]["MockDelivery"];

export const fetchOverview = (mockId: string, signal?: AbortSignal) => getJson<MockOverview>(url("/api/v1/mocks/{mockId}/overview", { mockId }), signal);

export const updateMockSettings = (mockId: string, baseRevision: number, item: { name?: string; slug?: string; receivers?: string[] }) =>
  wrap(() => sendJson<{ revision: number }>("PUT", url("/api/v1/mocks/{mockId}", { mockId }), { baseRevision, item }));

export const setAccessKey = (mockId: string, require: boolean, rotate = false) =>
  wrap(() => sendJson<{ requireAccessKey: boolean; accessKey?: string }>("PUT", url("/api/v1/mocks/{mockId}/access-key", { mockId }), { require, rotate }));

export const rotateSigningSecret = (mockId: string) =>
  wrap(() => sendJson<{ signingSecret: string }>("POST", url("/api/v1/mocks/{mockId}/signing-secret/rotate", { mockId })));

export const listDeliveries = (mockId: string, signal?: AbortSignal) =>
  getJson<{ items: MockDelivery[] }>(url("/api/v1/mocks/{mockId}/deliveries", { mockId }), signal);

export const getDelivery = (mockId: string, eventId: string, signal?: AbortSignal) =>
  getJson<{ eventId: string; payload: Json; attempts: Array<{ attemptId: string; startedAt: string; outcome: string; responseCode: number | null; durationMs: number | null; timestamp: string; signature: string | null }> }>(
    url("/api/v1/mocks/{mockId}/deliveries/{eventId}", { mockId, eventId }),
    signal,
  );

export const getRevision = (mockId: string, number: number, signal?: AbortSignal) =>
  getJson<{ mock: Record<string, Json>; endpoints: Array<Record<string, Json>>; resources: Array<Record<string, Json>>; scenarios: Array<Record<string, Json>> }>(
    url("/api/v1/mocks/{mockId}/revisions/{number}", { mockId, number }),
    signal,
  );

export const restoreRevision = (mockId: string, number: number, items: Array<{ kind: ItemKind; id: string }> | null, confirmReset = false) =>
  wrap(() =>
    sendJson<{ revision: number }>("POST", url("/api/v1/mocks/{mockId}/revisions/{number}/restore", { mockId, number }), {
      ...(items ? { items } : {}),
      confirmReset,
    }),
  );

// --- templates, import, traffic (slice 6) ---

export type MockTemplate = components["schemas"]["MockTemplate"];
export type ImportRow = components["schemas"]["ImportRow"];
export type ImportAnalyzed = components["schemas"]["ImportAnalyzed"];
export type ImportApplied = components["schemas"]["ImportApplied"];

export const listTemplates = (signal?: AbortSignal) => getJson<{ items: MockTemplate[] }>(url("/api/v1/mock-templates"), signal);

export const createFromTemplate = (templateId: string, name?: string) =>
  wrap(() => sendJson<components["schemas"]["MockFromTemplate"]>("POST", url("/api/v1/mocks/from-template"), { templateId, name }));

export const analyzeImport = (input: { text?: string; url?: string; mockId?: string }) =>
  wrap(() => sendJson<ImportAnalyzed>("POST", url("/api/v1/import/analyze"), input));

export const applyImport = (input: { analysisId: string; newMockName?: string; mockId?: string; include: string[]; replace: string[] }) =>
  wrap(() => sendJson<ImportApplied>("POST", url("/api/v1/import/apply"), input));

export type TrafficKind = "all" | "call" | "state" | "webhook";
export type TrafficRow = components["schemas"]["TrafficRow"];
export type TrafficPageData = components["schemas"]["TrafficPage"];

export function fetchTraffic(
  q: { mockId?: string; kind?: TrafficKind; session?: string; unmatched?: boolean; page?: number; size?: number },
  signal?: AbortSignal,
): Promise<TrafficPageData> {
  const params = new URLSearchParams();
  if (q.mockId) params.set("mockId", q.mockId);
  if (q.kind && q.kind !== "all") params.set("kind", q.kind);
  if (q.session && q.session !== "all") params.set("session", q.session);
  if (q.unmatched) params.set("unmatched", "true");
  params.set("page", String(q.page ?? 0));
  params.set("size", String(q.size ?? 50));
  return getJson<TrafficPageData>(`${url("/api/v1/traffic")}?${params}`, signal);
}

export const fetchCall = (callId: string, signal?: AbortSignal) => getJson<MockCall>(url("/api/v1/calls/{callId}", { callId }), signal);

export const endpointFromCall = (callId: string) => getJson<components["schemas"]["EndpointFromCall"]>(url("/api/v1/traffic/{callId}/as-endpoint", { callId }));
