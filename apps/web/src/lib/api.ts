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

export type ApiErrorBody = Schemas["ApiErrorBody"];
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
export type AgentProposal = Schemas["AgentProposal"];
export type AgentEffort = NonNullable<AiDefaults["effort"]>;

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

/** A conversation belongs to one mock; with no mock it can only draft new items. */
export function createAgentConversation(
  mockId: string | null,
  body: { providerId?: string | null; model?: string | null; effort?: AgentEffort | null } = {},
): Promise<AgentConversation> {
  return mockId === null
    ? sendJson<AgentConversation>("POST", url("/api/v1/agent/conversations"), body)
    : sendJson<AgentConversation>("POST", url("/api/v1/mocks/{mockId}/agent/conversations", { mockId }), body);
}

export function fetchAgentConversation(
  mockId: string | null,
  conversationId: string,
  signal?: AbortSignal,
): Promise<AgentConversationDetail> {
  return mockId === null
    ? getJson<AgentConversationDetail>(url("/api/v1/agent/conversations/{conversationId}", { conversationId }), signal)
    : getJson<AgentConversationDetail>(url("/api/v1/mocks/{mockId}/agent/conversations/{conversationId}", { mockId, conversationId }), signal);
}

export function sendAgentMessage(mockId: string | null, conversationId: string, text: string): Promise<AgentTurn> {
  return mockId === null
    ? sendJson<AgentTurn>("POST", url("/api/v1/agent/conversations/{conversationId}/messages", { conversationId }), { text })
    : sendJson<AgentTurn>("POST", url("/api/v1/mocks/{mockId}/agent/conversations/{conversationId}/messages", { mockId, conversationId }), { text });
}

export function decideAgentAction(actionId: string, allow: boolean): Promise<AgentTurn> {
  return sendJson<AgentTurn>("POST", url("/api/v1/agent/actions/{actionId}/decision", { actionId }), { allow });
}

// --- session, access, activity, server facts (ADR-0011) ---

export type Session = Schemas["Session"];
export type ApiToken = Schemas["ApiToken"];
export type ActivityEntry = Schemas["ActivityEntry"];
export type ServerInfo = {
  serverName: string;
  listenerBaseUrl: string;
  listenerUrls: string[];
  callers: string;
  webhookHosts: string[];
  blockedRanges: string[];
  retentionHours: number;
};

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
