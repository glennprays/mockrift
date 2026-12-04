import type { components, paths } from "./api-schema";

type Schemas = components["schemas"];

/** Expands a contract path template; a path missing from the contract is a compile error. */
function url<P extends keyof paths>(
  template: P,
  params: Record<string, string | number> = {},
): string {
  return template.replace(/\{(\w+)\}/g, (_, key: string) =>
    encodeURIComponent(String(params[key])),
  );
}

export type Health = Schemas["Health"];

export async function fetchHealth(signal?: AbortSignal): Promise<Health> {
  const res = await fetch(url("/api/v1/health"), { signal });
  if (!res.ok) {
    throw new Error(`health endpoint returned ${res.status}`);
  }
  return (await res.json()) as Health;
}

// --- management API types (generated from contracts/management-openapi.yaml) ---

export type Sandbox = Schemas["Sandbox"];

export type SandboxList = Schemas["SandboxList"];

export type Revision = Schemas["Revision"];

export type RevisionList = Schemas["RevisionList"];

export type RevisionResponse = Revision & { _etag?: string };

export type ValidationError = Schemas["ValidationError"];

export type ValidateResponse = Schemas["ValidateResponse"];

export type ApiErrorBody = Schemas["ApiErrorBody"];

export type RequestLogItem = Schemas["RequestLogItem"];

export type RequestLogList = Schemas["RequestLogList"];

export type PlaygroundResult = Schemas["PlaygroundResult"];

export type Instance = Schemas["Instance"];

export type InstanceList = Schemas["InstanceList"];

export type Delivery = Schemas["Delivery"];

export type DeliveryList = Schemas["DeliveryList"];

export type ActiveRun = Schemas["ActiveRun"];

export type ImportResponse = Schemas["ImportResponse"];

export type AiSettings = Schemas["AiSettings"];

export type AiProposal = Schemas["AiProposal"];

export type AiChatReply = Schemas["ChatReply"];

// --- scenario definition types (contracts/scenario-schema.json) ---

export type MatchRules = {
  query?: Record<string, string>;
  headers?: Record<string, string>;
  bodyJsonPath?: Record<string, string>;
};

export type TransitionEmits = { webhook: string; eventType: string };

export type EntityTransition = {
  from: string;
  to: string;
  afterMs: number;
  emits?: TransitionEmits;
};

export type WebhookDef = {
  name: string;
  url: string;
  duplicates?: number;
  retry?: {
    maxAttempts?: number;
    initialDelayMs?: number;
    maxDelayMs?: number;
    timeoutMs?: number;
  };
};

export const FAULT_KINDS = [
  "none",
  "status",
  "delay",
  "timeout",
  "connection_reset",
  "empty_response",
  "malformed_response",
] as const;
export type FaultKind = (typeof FAULT_KINDS)[number];

export type FaultStep = {
  kind: FaultKind;
  status?: number;
  retryAfterSeconds?: number;
  delayMs?: number;
  commit?: boolean;
  weight?: number;
};

export type FaultProfile = {
  mode: "sequence" | "probability";
  repeat?: boolean;
  steps: FaultStep[];
};

export type EntityDef = {
  type: string;
  states: string[];
  initialState: string;
  transitions?: EntityTransition[];
};

export type EndpointEntity = {
  type: string;
  action: "create" | "read";
  keyPathParam?: string;
  idempotencyKey?: "optional" | "required";
};

export type EndpointDef = {
  id?: string;
  method: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  path: string;
  entity?: EndpointEntity;
  faults?: FaultProfile;
  match?: MatchRules;
  response: {
    status: number;
    headers?: Record<string, string>;
    bodyJson?: unknown;
    body?: string;
    delayMs?: number;
  };
};

export type Definition = {
  schemaVersion: "0.2" | "0.3";
  name: string;
  entities?: EntityDef[];
  webhooks?: WebhookDef[];
  endpoints: EndpointDef[];
  scenarios?: unknown[];
  assumptions?: string[];
  warnings?: string[];
  /** Fields the editor does not edit are kept and saved unchanged. */
  [key: string]: unknown;
};

const ADMIN_TOKEN_KEY = "mockrift.adminToken";

export function getAdminToken(): string {
  return localStorage.getItem(ADMIN_TOKEN_KEY) ?? "";
}

export function setAdminToken(token: string): void {
  const trimmed = token.trim();
  if (trimmed === "") {
    localStorage.removeItem(ADMIN_TOKEN_KEY);
  } else {
    localStorage.setItem(ADMIN_TOKEN_KEY, trimmed);
  }
}

/** Bearer header for management requests; empty when no token is stored. */
function authHeaders(): Record<string, string> {
  const token = getAdminToken();
  return token === "" ? {} : { Authorization: `Bearer ${token}` };
}

/** Parses the canonical {"error":{...}} body; returns a friendly message. */
export async function apiError(res: Response): Promise<ApiErrorBody["error"]> {
  let body: ApiErrorBody | null = null;
  try {
    body = (await res.json()) as ApiErrorBody;
  } catch {
    /* non-JSON body */
  }
  if (body?.error) {
    return body.error;
  }
  return {
    code: "HTTP_" + res.status,
    message: `request failed with ${res.status}`,
    requestId: "",
    details: [],
  };
}

async function getJson<T>(path: string, signal?: AbortSignal): Promise<T> {
  const res = await fetch(path, { signal, headers: authHeaders() });
  if (!res.ok) throw await apiError(res);
  return (await res.json()) as T;
}

async function sendJson<T>(
  method: string,
  path: string,
  body?: unknown,
  headers?: Record<string, string>,
): Promise<T & { _etag?: string }> {
  const res = await fetch(path, {
    method,
    headers: { "Content-Type": "application/json", ...headers, ...authHeaders() },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!res.ok) throw await apiError(res);
  const etag = res.headers.get("ETag") ?? undefined;
  const json = (await res.json()) as T;
  return { ...json, _etag: etag };
}

// --- sandboxes ---

export function createSandbox(name: string, slug: string) {
  return sendJson<Sandbox>("POST", url("/api/v1/sandboxes"), { name, slug });
}

export function fetchSandboxes(
  status?: string,
  page = 0,
  size = 20,
  signal?: AbortSignal,
): Promise<SandboxList> {
  const params = new URLSearchParams();
  if (status) {
    params.set("status", status);
  }
  params.set("page", String(page));
  params.set("size", String(size));
  return getJson<SandboxList>(`${url("/api/v1/sandboxes")}?${params}`, signal);
}

export function fetchSandbox(id: string, signal?: AbortSignal): Promise<Sandbox> {
  return getJson<Sandbox>(url("/api/v1/sandboxes/{id}", { id }), signal);
}

export function archiveSandbox(id: string) {
  return sendJson<Sandbox>("POST", url("/api/v1/sandboxes/{id}/archive", { id }));
}

// --- revisions / drafts ---

export function createDraft(id: string, fromRevision?: number) {
  return sendJson<Revision>(
    "POST",
    url("/api/v1/sandboxes/{id}/drafts", { id }),
    fromRevision ? { fromRevision } : {},
  );
}

export async function fetchRevision(
  id: string,
  revision: number,
  signal?: AbortSignal,
): Promise<RevisionResponse> {
  const res = await fetch(url("/api/v1/sandboxes/{id}/revisions/{revision}", { id, revision }), {
    signal,
    headers: authHeaders(),
  });
  if (!res.ok) throw await apiError(res);
  const etag = res.headers.get("ETag") ?? undefined;
  const value = (await res.json()) as Revision;
  return { ...value, _etag: etag };
}

export function fetchRevisions(id: string, signal?: AbortSignal): Promise<RevisionList> {
  return getJson<RevisionList>(url("/api/v1/sandboxes/{id}/revisions", { id }), signal);
}

export function updateDraft(id: string, revision: number, ifMatch: string, definition: Definition) {
  return sendJson<Revision>(
    "PUT",
    url("/api/v1/sandboxes/{id}/drafts/{revision}", { id, revision }),
    definition,
    {
      "If-Match": ifMatch,
    },
  );
}

export function validateDraft(id: string, revision: number): Promise<ValidateResponse> {
  return sendJson<ValidateResponse>(
    "POST",
    url("/api/v1/sandboxes/{id}/drafts/{revision}/validate", { id, revision }),
  );
}

export function publishDraft(id: string, revision: number) {
  return sendJson<Revision>(
    "POST",
    url("/api/v1/sandboxes/{id}/drafts/{revision}/publish", { id, revision }),
  );
}

export async function importIntoDraft(
  id: string,
  revision: number,
  ifMatch: string,
  content: string,
  format: "auto" | "mockrift" | "openapi",
) {
  return sendJson<ImportResponse>(
    "POST",
    url("/api/v1/sandboxes/{id}/drafts/{revision}/import", { id, revision }),
    { content, format },
    { "If-Match": ifMatch },
  );
}

/** Fetches a revision's exported definition with the admin token; callers turn the Blob into a download. */
export async function downloadRevision(
  id: string,
  revision: number,
  format: "json" | "yaml",
): Promise<Blob> {
  const res = await fetch(
    `${url("/api/v1/sandboxes/{id}/revisions/{revision}/export", { id, revision })}?format=${format}`,
    {
      headers: authHeaders(),
    },
  );
  if (!res.ok) throw await apiError(res);
  return await res.blob();
}

// --- runs ---

export function fetchActiveRun(id: string, signal?: AbortSignal): Promise<ActiveRun> {
  return getJson<ActiveRun>(url("/api/v1/sandboxes/{id}/runs/active", { id }), signal);
}

export function resetRun(id: string, seed?: number) {
  return sendJson<ActiveRun>(
    "POST",
    url("/api/v1/sandboxes/{id}/runs/reset", { id }),
    seed === undefined ? {} : { seed },
  );
}

// --- request log ---

export function fetchRequests(
  id: string,
  matched?: boolean,
  page = 0,
  size = 20,
  signal?: AbortSignal,
): Promise<RequestLogList> {
  const params = new URLSearchParams();
  if (matched !== undefined) {
    params.set("matched", String(matched));
  }
  params.set("page", String(page));
  params.set("size", String(size));
  return getJson<RequestLogList>(
    `${url("/api/v1/sandboxes/{id}/requests", { id })}?${params}`,
    signal,
  );
}

// --- simulation instances ---

export function fetchInstances(
  id: string,
  page = 0,
  size = 20,
  signal?: AbortSignal,
): Promise<InstanceList> {
  const params = new URLSearchParams({ page: String(page), size: String(size) });
  return getJson<InstanceList>(
    `${url("/api/v1/sandboxes/{id}/instances", { id })}?${params}`,
    signal,
  );
}

// --- callback deliveries ---

export function fetchDeliveries(
  id: string,
  page = 0,
  size = 20,
  signal?: AbortSignal,
): Promise<DeliveryList> {
  const params = new URLSearchParams({ page: String(page), size: String(size) });
  return getJson<DeliveryList>(
    `${url("/api/v1/sandboxes/{id}/deliveries", { id })}?${params}`,
    signal,
  );
}

/** Sets or rotates the write-only signing secret; the server answers 204 and never returns it. */
export async function setCallbackSigningSecret(id: string, secret: string): Promise<void> {
  const res = await fetch(url("/api/v1/sandboxes/{id}/callback-signing-secret", { id }), {
    method: "PUT",
    headers: { "Content-Type": "application/json", ...authHeaders() },
    body: JSON.stringify({ secret }),
  });
  if (!res.ok) throw await apiError(res);
}

// --- AI provider settings and draft proposals (ADR-0010) ---

export function fetchAiSettings(signal?: AbortSignal): Promise<AiSettings> {
  return getJson<AiSettings>(url("/api/v1/ai/settings"), signal);
}

export function saveAiSettings(body: Schemas["AiSettingsRequest"]): Promise<AiSettings> {
  return sendJson<AiSettings>("PUT", url("/api/v1/ai/settings"), body);
}

export async function clearAiSettings(): Promise<void> {
  const res = await fetch(url("/api/v1/ai/settings"), { method: "DELETE", headers: authHeaders() });
  if (!res.ok) throw await apiError(res);
}

export function fetchAiModels(signal?: AbortSignal): Promise<Schemas["AiModelList"]> {
  return getJson<Schemas["AiModelList"]>(url("/api/v1/ai/models"), signal);
}

export function generateAiDraft(prompt: string): Promise<AiProposal> {
  return sendJson<AiProposal>("POST", url("/api/v1/ai/drafts"), { prompt });
}

export function askAi(prompt: string, definition?: Definition): Promise<AiChatReply> {
  return sendJson<AiChatReply>("POST", url("/api/v1/ai/chat"), { prompt, definition });
}

export function enrichAiDraft(definition: Definition, instructions: string): Promise<AiProposal> {
  return sendJson<AiProposal>("POST", url("/api/v1/ai/enrichments"), { definition, instructions });
}

// --- playground ---

export function runPlayground(
  id: string,
  method: string,
  path: string,
  headers: Record<string, string>,
  body?: string,
) {
  return sendJson<PlaygroundResult>("POST", url("/api/v1/sandboxes/{id}/playground", { id }), {
    method,
    path,
    headers,
    body: body || undefined,
  });
}
