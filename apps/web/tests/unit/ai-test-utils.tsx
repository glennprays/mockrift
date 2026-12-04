import { render } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";

export function renderWith(ui: React.ReactElement) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchInterval: false }, mutations: { retry: false } },
  });
  const result = render(<QueryClientProvider client={queryClient}>{ui}</QueryClientProvider>);
  return { ...result, queryClient };
}

export function jsonResponse(body: unknown, status = 200) {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

export function errorBody(code: string, message: string, status: number) {
  return jsonResponse({ error: { code, message, requestId: "r", details: [] } }, status);
}

export type Call = { method: string; path: string; body: unknown };

/** Routes stubbed fetch by "METHOD /path-suffix"; records every call so tests assert what was sent. */
export function stubApi(routes: Record<string, (call: Call) => Response>) {
  const calls: Call[] = [];
  const impl = (input: RequestInfo | URL, init?: RequestInit) => {
    const method = (init?.method ?? "GET").toUpperCase();
    const path = String(input).replace(/^https?:\/\/[^/]+/, "");
    const call: Call = { method, path, body: init?.body ? JSON.parse(String(init.body)) : undefined };
    calls.push(call);
    const key = Object.keys(routes).find((k) => {
      const [m, p] = k.split(" ");
      return m === method && (path === p || path.endsWith(p!));
    });
    return Promise.resolve(key ? routes[key]!(call) : jsonResponse({ error: { code: "NOT_STUBBED", message: path, requestId: "r", details: [] } }, 500));
  };
  return { calls, impl };
}
