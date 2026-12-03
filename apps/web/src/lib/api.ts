export type Health = {
  status: string;
};

export async function fetchHealth(signal?: AbortSignal): Promise<Health> {
  const res = await fetch("/api/v1/health", { signal });
  if (!res.ok) {
    throw new Error(`health endpoint returned ${res.status}`);
  }
  return (await res.json()) as Health;
}

// --- management API types ---

export type Sandbox = {
  id: string;
  slug: string;
  name: string;
  status: "ACTIVE" | "ARCHIVED";
  createdAt: string;
  updatedAt: string;
};

export type SandboxList = { items: Sandbox[]; total: number };

export type Revision = {
  sandboxId: string;
  revision: number;
  status: "DRAFT" | "PUBLISHED";
  schemaVersion: string;
  checksum: string;
  definition: unknown;
  publishedAt: string | null;
  updatedAt: string;
};

export type RevisionResponse = Revision & { _etag?: string };

export type ValidationError = {
  pointer?: string;
  code: string;
  message: string;
};

export type ValidateResponse = {
  valid: boolean;
  errors: ValidationError[];
  warnings: string[];
};

export type ApiErrorBody = {
  error: {
    code: string;
    message: string;
    requestId: string;
    details: Array<{ pointer?: string; code: string; message: string }>;
  };
};

export type RequestLogItem = {
  id: number;
  matched: boolean;
  endpointRef: string | null;
  method: string;
  url: string;
  status: number;
  latencyMs: number;
  occurredAt: string;
  request: { headers: Record<string, string>; bodySnippet: string; truncated: boolean };
  response: { headers: Record<string, string>; bodySnippet: string; truncated: boolean };
};

export type RequestLogList = { items: RequestLogItem[]; total: number };

export type PlaygroundResult = {
  status: number;
  headers: Record<string, string>;
  bodySnippet: string;
  latencyMs: number;
};

export type MatchRules = {
  query?: Record<string, string>;
  headers?: Record<string, string>;
  bodyJsonPath?: Record<string, string>;
};

export type EndpointDef = {
  id?: string;
  method: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  path: string;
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
  schemaVersion: "0.2";
  name: string;
  endpoints: EndpointDef[];
  scenarios?: unknown[];
  assumptions?: string[];
  warnings?: string[];
};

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
  return { code: "HTTP_" + res.status, message: `request failed with ${res.status}`, requestId: "", details: [] };
}

async function getJson<T>(path: string, signal?: AbortSignal): Promise<T> {
  const res = await fetch(path, { signal });
  if (!res.ok) throw await apiError(res);
  return (await res.json()) as T;
}

async function sendJson<T>(method: string, path: string, body?: unknown, headers?: Record<string, string>): Promise<T & { _etag?: string }> {
  const res = await fetch(path, {
    method,
    headers: { "Content-Type": "application/json", ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!res.ok) throw await apiError(res);
  const etag = res.headers.get("ETag") ?? undefined;
  const json = (await res.json()) as T;
  return { ...json, _etag: etag };
}

// --- sandboxes ---

export function createSandbox(name: string, slug: string) {
  return sendJson<Sandbox>("POST", "/api/v1/sandboxes", { name, slug });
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
  return getJson<SandboxList>(`/api/v1/sandboxes?${params}`, signal);
}

export function fetchSandbox(id: string, signal?: AbortSignal): Promise<Sandbox> {
  return getJson<Sandbox>(`/api/v1/sandboxes/${id}`, signal);
}

export function archiveSandbox(id: string) {
  return sendJson<Sandbox>("POST", `/api/v1/sandboxes/${id}/archive`);
}

// --- revisions / drafts ---

export function createDraft(id: string, fromRevision?: number) {
  return sendJson<Revision>("POST", `/api/v1/sandboxes/${id}/drafts`, fromRevision ? { fromRevision } : {});
}

export async function fetchRevision(id: string, revision: number, signal?: AbortSignal): Promise<RevisionResponse> {
  const res = await fetch(`/api/v1/sandboxes/${id}/revisions/${revision}`, { signal });
  if (!res.ok) throw await apiError(res);
  const etag = res.headers.get("ETag") ?? undefined;
  const value = (await res.json()) as Revision;
  return { ...value, _etag: etag };
}

export function fetchRevisions(id: string, signal?: AbortSignal): Promise<{ items: Revision[]; total: number }> {
  return getJson<{ items: Revision[]; total: number }>(`/api/v1/sandboxes/${id}/revisions`, signal);
}

export function updateDraft(id: string, revision: number, ifMatch: string, definition: Definition) {
  return sendJson<Revision>("PUT", `/api/v1/sandboxes/${id}/drafts/${revision}`, definition, { "If-Match": ifMatch });
}

export function validateDraft(id: string, revision: number): Promise<ValidateResponse> {
  return sendJson<ValidateResponse>("POST", `/api/v1/sandboxes/${id}/drafts/${revision}/validate`);
}

export function publishDraft(id: string, revision: number) {
  return sendJson<Revision>("POST", `/api/v1/sandboxes/${id}/drafts/${revision}/publish`);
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
  return getJson<RequestLogList>(`/api/v1/sandboxes/${id}/requests?${params}`, signal);
}

// --- playground ---

export function runPlayground(id: string, method: string, path: string, headers: Record<string, string>, body?: string) {
  return sendJson<PlaygroundResult>("POST", `/api/v1/sandboxes/${id}/playground`, {
    method,
    path,
    headers,
    body: body || undefined,
  });
}
