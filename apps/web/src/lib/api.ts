import type { components, paths } from "./api-schema";
import { getCsrfToken, notifySessionExpired, setCsrfToken } from "./session";

type Schemas = components["schemas"];

/** Expands a contract path template; a path missing from the contract is a compile error. */
export function url<P extends keyof paths>(
  template: P,
  params: Record<string, string | number> = {},
): string {
  return template.replace(/\{(\w+)\}/g, (_, key: string) =>
    encodeURIComponent(String(params[key])),
  );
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


export type AiProposal = Schemas["AiProposal"];

export type AiProvider = Schemas["AiProvider"];
export type AiProviderRequest = Schemas["AiProviderRequest"];
export type AiProviderUpdate = Schemas["AiProviderUpdate"];
export type AiProviderType = AiProvider["type"];
export type AiDefaults = Schemas["AiDefaults"];
export type AiConfig = Schemas["AiConfig"];
export type AiModel = Schemas["AiModel"];
export type AgentToolSetting = Schemas["AgentToolSetting"];
export type AgentConversation = Schemas["AgentConversation"];
export type AgentConversationDetail = Schemas["AgentConversationDetail"];
export type AgentMessage = Schemas["AgentMessage"];
export type PendingAction = Schemas["PendingAction"];
export type AgentTurn = Schemas["AgentTurn"];
export type AgentEffort = NonNullable<AiDefaults["effort"]>;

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

/**
 * Every management call goes through here: same-origin cookie, CSRF token on writes, and a single place that
 * learns the session ended. A 401 on a call made while signed in means the session expired.
 */
export async function apiFetch(path: string, init: RequestInit = {}): Promise<Response> {
  const method = (init.method ?? "GET").toUpperCase();
  const headers = new Headers(init.headers);
  const csrf = getCsrfToken();
  if (method !== "GET" && method !== "HEAD" && csrf) {
    headers.set("X-CSRF-Token", csrf);
  }
  const res = await fetch(path, { ...init, headers, credentials: "same-origin" });
  if (res.status === 401 && csrf !== null) {
    notifySessionExpired();
  }
  return res;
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

export async function getJson<T>(path: string, signal?: AbortSignal): Promise<T> {
  const res = await apiFetch(path, { signal });
  if (!res.ok) throw await apiError(res);
  return (await res.json()) as T;
}

export async function sendJson<T>(
  method: string,
  path: string,
  body?: unknown,
  headers?: Record<string, string>,
): Promise<T & { _etag?: string }> {
  const res = await apiFetch(path, {
    method,
    headers: { "Content-Type": "application/json", ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!res.ok) throw await apiError(res);
  const etag = res.headers.get("ETag") ?? undefined;
  if (res.status === 204) return { _etag: etag } as T & { _etag?: string };
  const json = (await res.json()) as T;
  return { ...json, _etag: etag };
}

// --- sandboxes ---

export function createSandbox(name: string, slug: string) {
  return sendJson<CreatedSandbox>("POST", url("/api/v1/sandboxes"), { name, slug });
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
  const res = await apiFetch(url("/api/v1/sandboxes/{id}/revisions/{revision}", { id, revision }), { signal });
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

export type PublishPreview = Schemas["PublishPreview"];

export function previewPublish(id: string, revision: number, signal?: AbortSignal): Promise<PublishPreview> {
  return getJson<PublishPreview>(
    url("/api/v1/sandboxes/{id}/drafts/{revision}/publish-preview", { id, revision }),
    signal,
  );
}

/** A state change that clears items needs the checksum from previewPublish as confirmation. */
export function publishDraft(id: string, revision: number, confirmChecksum?: string) {
  return sendJson<Revision>(
    "POST",
    url("/api/v1/sandboxes/{id}/drafts/{revision}/publish", { id, revision }),
    confirmChecksum ? { confirmChecksum } : undefined,
  );
}

// --- runtime fault switches ---

export type Fault = Schemas["Fault"];
export type FaultSpec = Schemas["FaultSpec"];
export type FaultPresets = Schemas["FaultPresets"];
export type FaultPresetName = "flaky_provider" | "full_outage" | "slow_day" | "all_off";

export function fetchFaults(signal?: AbortSignal): Promise<{ items: Fault[] }> {
  return getJson(url("/api/v1/faults"), signal);
}

export function fetchFaultPresets(signal?: AbortSignal): Promise<FaultPresets> {
  return getJson(url("/api/v1/fault-presets"), signal);
}

export function createFault(sandboxId: string, spec: FaultSpec) {
  return sendJson<Fault>("POST", url("/api/v1/sandboxes/{id}/faults", { id: sandboxId }), spec);
}

export function setFault(faultId: string, on: boolean, autoOffMinutes?: number) {
  return sendJson<Fault>("PUT", url("/api/v1/faults/{faultId}", { faultId }), { on, autoOffMinutes });
}

export function deleteFault(faultId: string) {
  return sendJson<void>("DELETE", url("/api/v1/faults/{faultId}", { faultId }));
}

export function applyFaultPreset(sandboxId: string, preset: FaultPresetName) {
  return sendJson<{ items: Fault[] }>(
    "POST",
    url("/api/v1/sandboxes/{id}/fault-presets/{preset}", { id: sandboxId, preset }),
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

/** Fetches a revision's exported definition; callers turn the Blob into a download. */
export async function downloadRevision(
  id: string,
  revision: number,
  format: "json" | "yaml",
): Promise<Blob> {
  const res = await apiFetch(
    `${url("/api/v1/sandboxes/{id}/revisions/{revision}/export", { id, revision })}?format=${format}`,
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
  const res = await apiFetch(url("/api/v1/sandboxes/{id}/callback-signing-secret", { id }), {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ secret }),
  });
  if (!res.ok) throw await apiError(res);
}

// --- model providers, agent policy and conversations ---

export function fetchAiConfig(signal?: AbortSignal): Promise<AiConfig> {
  return getJson<AiConfig>(url("/api/v1/ai/config"), signal);
}

export function createAiProvider(body: AiProviderRequest): Promise<AiProvider> {
  return sendJson<AiProvider>("POST", url("/api/v1/ai/providers"), body);
}

export function updateAiProvider(providerId: string, body: AiProviderUpdate): Promise<AiProvider> {
  return sendJson<AiProvider>("PUT", url("/api/v1/ai/providers/{providerId}", { providerId }), body);
}

export async function deleteAiProvider(providerId: string): Promise<void> {
  const res = await apiFetch(url("/api/v1/ai/providers/{providerId}", { providerId }), { method: "DELETE" });
  if (!res.ok) throw await apiError(res);
}

export function fetchAiModels(signal?: AbortSignal): Promise<{ items: AiModel[] }> {
  return getJson<{ items: AiModel[] }>(url("/api/v1/ai/models"), signal);
}

export function setAiDefaults(body: AiDefaults): Promise<AiDefaults> {
  return sendJson<AiDefaults>("PUT", url("/api/v1/ai/defaults"), body);
}

export function fetchAgentToolSettings(signal?: AbortSignal): Promise<{ items: AgentToolSetting[] }> {
  return getJson<{ items: AgentToolSetting[] }>(url("/api/v1/ai/tool-settings"), signal);
}

export function setAgentToolSetting(tool: string, mode: "ask" | "allow"): Promise<AgentToolSetting> {
  return sendJson<AgentToolSetting>("PUT", url("/api/v1/ai/tool-settings/{tool}", { tool }), { mode });
}

export function createAgentConversation(
  mockId: string,
  body: { providerId?: string | null; model?: string | null; effort?: AgentEffort | null } = {},
): Promise<AgentConversation> {
  return sendJson<AgentConversation>("POST", url("/api/v1/sandboxes/{id}/agent/conversations", { id: mockId }), body);
}

export function fetchAgentConversation(
  mockId: string,
  conversationId: string,
  signal?: AbortSignal,
): Promise<AgentConversationDetail> {
  return getJson<AgentConversationDetail>(
    url("/api/v1/sandboxes/{id}/agent/conversations/{conversationId}", { id: mockId, conversationId }),
    signal,
  );
}

export function sendAgentMessage(mockId: string, conversationId: string, text: string): Promise<AgentTurn> {
  return sendJson<AgentTurn>(
    "POST",
    url("/api/v1/sandboxes/{id}/agent/conversations/{conversationId}/messages", { id: mockId, conversationId }),
    { text },
  );
}

export function decideAgentAction(actionId: string, allow: boolean): Promise<AgentTurn> {
  return sendJson<AgentTurn>("POST", url("/api/v1/agent/actions/{actionId}/decision", { actionId }), { allow });
}

// --- draft proposals (use the stored default provider and model) ---

export function generateAiDraft(prompt: string): Promise<AiProposal> {
  return sendJson<AiProposal>("POST", url("/api/v1/ai/drafts"), { prompt });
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

// --- session, access, activity, server facts (ADR-0011) ---

export type Session = Schemas["Session"];
export type ApiToken = Schemas["ApiToken"];
export type ActivityEntry = Schemas["ActivityEntry"];
export type CreatedSandbox = Schemas["CreatedSandbox"];
export type ServerInfo = { serverName: string; listenerBaseUrl: string };

/** Restores the session after a reload; also refreshes the in-memory CSRF token. */
export async function fetchSession(signal?: AbortSignal): Promise<Session> {
  const res = await fetch(url("/api/v1/session"), { signal, credentials: "same-origin" });
  if (!res.ok) throw await apiError(res);
  const session = (await res.json()) as Session;
  setCsrfToken(session.signedIn ? (session.csrfToken ?? null) : null);
  return session;
}

export async function signIn(password: string): Promise<Session> {
  const res = await fetch(url("/api/v1/session"), {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    credentials: "same-origin",
    body: JSON.stringify({ password }),
  });
  if (!res.ok) throw await apiError(res);
  const session = (await res.json()) as Session;
  setCsrfToken(session.csrfToken ?? null);
  return session;
}

export async function signOut(): Promise<void> {
  const res = await apiFetch(url("/api/v1/session"), { method: "DELETE" });
  setCsrfToken(null);
  if (!res.ok && res.status !== 401) throw await apiError(res);
}

export function fetchServerInfo(signal?: AbortSignal): Promise<ServerInfo> {
  return getJson<ServerInfo>(url("/api/v1/server-info"), signal);
}

export function fetchActivity(mock?: string, before?: number, limit = 50, signal?: AbortSignal) {
  const q = new URLSearchParams({ limit: String(limit) });
  if (mock) q.set("mock", mock);
  if (before !== undefined) q.set("before", String(before));
  return getJson<{ items: ActivityEntry[]; next: number }>(`${url("/api/v1/activity")}?${q}`, signal);
}

export function fetchApiTokens(signal?: AbortSignal) {
  return getJson<{ items: ApiToken[] }>(url("/api/v1/access/tokens"), signal);
}

export function createApiToken(name: string) {
  return sendJson<{ token: ApiToken; secret: string }>("POST", url("/api/v1/access/tokens"), { name });
}

export async function revokeApiToken(id: string): Promise<void> {
  await sendJson<unknown>("DELETE", url("/api/v1/access/tokens/{tokenId}", { tokenId: id }));
}

export async function changeTeamPassword(currentPassword: string, newPassword: string): Promise<void> {
  await sendJson<unknown>("PUT", url("/api/v1/access/password"), { currentPassword, newPassword });
}

export function signOutEveryone() {
  return sendJson<{ signedOut: number }>("POST", url("/api/v1/access/sign-out-everyone"));
}

export function rotateSigningSecret(id: string) {
  return sendJson<{ signingSecret: string }>("POST", url("/api/v1/sandboxes/{id}/signing-secret/rotate", { id }));
}

// --- starting a mock: templates, import, address preview (stage 3) ---

export type Template = Schemas["Template"];
export type StartedMock = Schemas["StartedMock"];

export function fetchTemplates(signal?: AbortSignal) {
  return getJson<{ items: Template[] }>(url("/api/v1/templates"), signal);
}

export function checkSlug(name: string, signal?: AbortSignal) {
  return getJson<{ slug: string; available: boolean; suggestion: string }>(
    `${url("/api/v1/sandboxes/slug-check")}?name=${encodeURIComponent(name)}`,
    signal,
  );
}

export function createMockFromTemplate(templateId: string, name: string, receiverUrl?: string) {
  return sendJson<StartedMock>("POST", url("/api/v1/sandboxes/from-template"), {
    templateId,
    name,
    receiverUrl: receiverUrl || undefined,
  });
}

export function createMockFromImport(name: string, content: string) {
  return sendJson<StartedMock>("POST", url("/api/v1/sandboxes/from-import"), { name, content, format: "auto" });
}

// --- traffic read model ---

export type TrafficRow = Schemas["TrafficRow"];
export type TrafficPage = Schemas["TrafficPage"];
export type TrafficKind = "all" | "call" | "state" | "webhook";

export function fetchTraffic(
  q: { mockId?: string; kind?: TrafficKind; unmatched?: boolean; page?: number; size?: number },
  signal?: AbortSignal,
): Promise<TrafficPage> {
  const params = new URLSearchParams();
  if (q.mockId) params.set("mockId", q.mockId);
  if (q.kind && q.kind !== "all") params.set("kind", q.kind);
  if (q.unmatched) params.set("unmatched", "true");
  params.set("page", String(q.page ?? 0));
  params.set("size", String(q.size ?? 50));
  return getJson<TrafficPage>(`${url("/api/v1/traffic")}?${params}`, signal);
}

export type RequestExplanation = {
  matched: boolean;
  closestEndpoint?: string | null;
  reasons: string[];
};

export function explainRequest(id: string, requestId: string, signal?: AbortSignal): Promise<RequestExplanation> {
  return getJson<RequestExplanation>(
    url("/api/v1/sandboxes/{id}/requests/{requestId}/explanation", { id, requestId }),
    signal,
  );
}

export type DeliveryAttempts = {
  eventId: string;
  payload: string;
  items: Array<{
    attemptId: string;
    startedAt: string;
    outcome: string;
    responseCode?: number | null;
    durationMs?: number | null;
    headers: Record<string, string>;
  }>;
};

export function fetchDeliveryAttempts(id: string, eventId: string, signal?: AbortSignal): Promise<DeliveryAttempts> {
  return getJson<DeliveryAttempts>(
    url("/api/v1/sandboxes/{id}/deliveries/{eventId}/attempts", { id, eventId }),
    signal,
  );
}

export function fetchReceivers(signal?: AbortSignal): Promise<{ allowedHosts: string[] }> {
  return getJson(url("/api/v1/receivers"), signal);
}
