import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { describe, expect, it, vi } from "vitest";
import { RequestLog } from "@/features/request-log/RequestLog";
import { Playground } from "@/features/playground/Playground";

function renderWith(ui: React.ReactElement) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchInterval: false }, mutations: { retry: false } },
  });
  return render(<QueryClientProvider client={queryClient}>{ui}</QueryClientProvider>);
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

describe("RequestLog", () => {
  it("renders matched and unmatched badges with details", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        jsonResponse({
          items: [
            {
              id: 1, matched: true, endpointRef: "ep-1", method: "POST", url: "/s/x/echo",
              status: 201, latencyMs: 4, occurredAt: "",
              request: { headers: { "X-Keep": "v" }, bodySnippet: "{\"a\":1}", truncated: false },
              response: { headers: {}, bodySnippet: "{}", truncated: false },
            },
            {
              id: 2, matched: false, endpointRef: null, method: "GET", url: "/s/x/ghost",
              status: 404, latencyMs: 1, occurredAt: "",
              request: { headers: {}, bodySnippet: "", truncated: false },
              response: { headers: {}, bodySnippet: "", truncated: false },
            },
          ],
          total: 2,
        }),
      ),
    );
    renderWith(<RequestLog sandboxId="sb-1" />);
    await waitFor(() => expect(screen.getByText("MATCHED")).toBeInTheDocument());
    expect(screen.getByText("NO_MATCH")).toBeInTheDocument();
    expect(screen.getByText("ep-1")).toBeInTheDocument();
    expect(screen.getByText("/s/x/ghost")).toBeInTheDocument();

    within(screen.getByTestId("request-row-1")).getByRole("button", { name: "Details" }).click();
    await waitFor(() => expect(screen.getAllByText("Request").length).toBeGreaterThan(0));
    expect(screen.getByText(/"X-Keep": "v"/)).toBeInTheDocument();
  });

  it("renders the empty state", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(jsonResponse({ items: [], total: 0 })),
    );
    renderWith(<RequestLog sandboxId="sb-1" />);
    await waitFor(() => expect(screen.getByTestId("request-log-empty")).toBeInTheDocument());
  });

  it("has a Details header matching the seventh column", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        jsonResponse({
          items: [
            {
              id: 1, matched: true, endpointRef: "ep-1", method: "POST", url: "/s/x/echo",
              status: 201, latencyMs: 4, occurredAt: "",
              request: { headers: {}, bodySnippet: "", truncated: false },
              response: { headers: {}, bodySnippet: "", truncated: false },
            },
          ],
          total: 1,
        }),
      ),
    );
    renderWith(<RequestLog sandboxId="sb-1" />);
    await waitFor(() => expect(screen.getByTestId("request-row-1")).toBeInTheDocument());
    const headers = screen.getAllByRole("columnheader").map((h) => h.textContent);
    expect(headers).toEqual(["Match", "Method", "URL", "Status", "Latency", "Endpoint", "Details"]);
  });

  it("pages through request log entries", async () => {
    const calls: string[] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        calls.push(input);
        return Promise.resolve(jsonResponse({ items: [], total: 60 }));
      }),
    );
    renderWith(<RequestLog sandboxId="sb-1" />);
    await waitFor(() => expect(screen.getByTestId("request-log-pagination")).toBeInTheDocument());
    expect(calls[0]).toBe("/api/v1/sandboxes/sb-1/requests?page=0&size=20");
    expect(screen.getByRole("button", { name: "Next page" })).toBeEnabled();
    fireEvent.click(screen.getByRole("button", { name: "Next page" }));
    await waitFor(() => expect(calls.some((c) => c.includes("page=1"))).toBe(true));
    await waitFor(() => expect(screen.getByRole("button", { name: "Previous page" })).toBeEnabled());
  });
});

describe("Playground", () => {
  it("renders status, latency and body after a send", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        jsonResponse({ status: 202, headers: { "x-mock": "1" }, bodySnippet: '{"got":"hi"}', latencyMs: 12 }),
      ),
    );
    renderWith(<Playground sandboxId="sb-1" />);
    screen.getByRole("button", { name: "Send" }).click();
    await waitFor(() => expect(screen.getByTestId("playground-response")).toBeInTheDocument());
    expect(screen.getByText("HTTP 202")).toBeInTheDocument();
    expect(screen.getByTestId("playground-body")).toHaveTextContent('{"got":"hi"}');
    expect(screen.getByText("12 ms")).toBeInTheDocument();
  });

  it("renders listener errors in the response panel", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        jsonResponse({ error: { code: "LISTENER_UNREACHABLE", message: "mock listener did not answer", requestId: "r", details: [] } }, 502),
      ),
    );
    renderWith(<Playground sandboxId="sb-1" />);
    screen.getByRole("button", { name: "Send" }).click();
    await waitFor(() => expect(screen.getByTestId("playground-error")).toBeInTheDocument());
    expect(screen.getByTestId("playground-error")).toHaveTextContent("mock listener did not answer");
  });
});
