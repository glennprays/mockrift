import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, describe, expect, it, vi } from "vitest";
import { TrafficPage } from "@/features/traffic/TrafficPage";
import { ServerSettings } from "@/features/settings/ServerSettings";
import { WorkspaceProvider, useWorkspace } from "@/shell/workspace";

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

const MOCK_ID = "11111111-1111-1111-1111-111111111111";
const base = { mockId: MOCK_ID, mockName: "Payments", mockSlug: "payments", at: "2026-01-01T00:00:10Z", session: "shared", preview: false, scenarios: [] as string[] };
const CALL = { ...base, kind: "call", key: "c1", label: "POST", detail: "/transfers", state: null, code: 202, ms: 12, matched: true, errorCode: null };
const MISS = { ...base, kind: "call", key: "c2", label: "GET", detail: "/transfers/tr_1/lines", state: null, code: 404, ms: 3, matched: false, errorCode: null };
const STATE = { ...base, kind: "state", key: "t1", label: "transfers tr_1", detail: "PROCESSING to SUCCESS", state: null, code: null, ms: null, matched: null, errorCode: null, scenarios: ["provider-timeout"] };
const HOOK = { ...base, kind: "webhook", key: "evt_1", label: "transfer.completed", detail: "http://localhost:9000/hook", state: "DEAD", code: 503, ms: 40, matched: null, errorCode: "HTTP_503" };

const callDetail = (over: Record<string, unknown> = {}) => ({
  id: "c2", mockId: MOCK_ID, session: "shared", at: "2026-01-01T00:00:10Z", method: "GET", path: "/transfers/tr_1/lines", status: 404, durationMs: 3,
  matched: false, preview: false, endpointId: null, responseId: null, revision: 4, scenarios: [],
  explanation: { summary: "no endpoint matched", closest: "GET /transfers/{id}", reason: "path has an extra segment" },
  request: { headers: { "content-type": "application/json" }, body: "", truncated: false },
  response: { headers: { "Content-Type": "application/json" }, body: "{\"error\":\"no_endpoint\"}", truncated: false },
  ...over,
});

function stub(items: unknown[], sessions: string[] = ["shared", "t1"]) {
  const fetchMock = vi.fn(async (input: string) => {
    if (input.includes("/api/v1/mocks?") || input.endsWith("/api/v1/mocks")) return json({ items: [{ id: MOCK_ID, name: "Payments", slug: "payments", currentRevision: 4 }] });
    if (input.includes("/as-endpoint")) {
      return json({ mockId: MOCK_ID, callId: "c2", source: "GET /transfers/tr_1/lines", endpoint: { name: "", method: "GET", path: "/transfers/{id}/lines", responses: [] } });
    }
    if (input.includes("/api/v1/traffic")) return json({ items, hasMore: false, retentionHours: 168, sessions });
    if (input.includes("/api/v1/calls/")) return json(callDetail());
    if (input.includes("/deliveries/evt_1")) {
      return json({
        eventId: "evt_1", payload: { type: "transfer.completed" },
        attempts: [{ attemptId: "att_1", startedAt: "2026-01-01T00:00:11Z", outcome: "RETRYABLE", responseCode: 503, durationMs: 40, timestamp: "1767225611", signature: "v1=abc" }],
      });
    }
    return json({});
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

function Probe() {
  const w = useWorkspace();
  return <output data-testid="tabs">{w.tabs.map((t) => (t.kind === "endpoint" ? `${t.draft.method} ${t.draft.path} ${t.note?.text ?? ""}` : t.kind)).join("|")}</output>;
}

function renderWith(ui: React.ReactElement) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, refetchInterval: false } } });
  return render(
    <QueryClientProvider client={qc}>
      <WorkspaceProvider>
        {ui}
        <Probe />
      </WorkspaceProvider>
    </QueryClientProvider>,
  );
}

afterEach(() => localStorage.clear());

describe("TrafficPage", () => {
  it("shows calls, state changes and webhooks with a text kind, the session and the scenario that caused a change", async () => {
    stub([HOOK, STATE, CALL]);
    renderWith(<TrafficPage />);
    expect(await screen.findByTestId("traffic-webhook:evt_1")).toHaveTextContent("Failed");
    expect(screen.getByTestId("traffic-state:t1")).toHaveTextContent("transfers tr_1 PROCESSING to SUCCESS");
    expect(screen.getByTestId("traffic-state:t1")).toHaveTextContent("provider-timeout");
    expect(screen.getByTestId("traffic-call:c1")).toHaveTextContent("202");
    expect(screen.getByTestId("traffic-call:c1")).toHaveTextContent("shared");
    expect(screen.getByText(/Kept for 7 days/)).toBeInTheDocument();
  });

  it("opens a call with its request and response and says why an unmatched call missed", async () => {
    stub([MISS]);
    renderWith(<TrafficPage />);
    fireEvent.click(await screen.findByTestId("traffic-call:c2"));
    const why = await screen.findByTestId("traffic-why");
    expect(within(why).getByText("GET /transfers/{id}")).toBeInTheDocument();
    expect(why).toHaveTextContent("path has an extra segment");
    expect(screen.getByText(/against revision 4/)).toBeInTheDocument();
    expect(screen.getByText(/no_endpoint/)).toBeInTheDocument();
  });

  it("opens a new endpoint tab filled from an unmatched call, with the source noted", async () => {
    stub([MISS]);
    renderWith(<TrafficPage />);
    fireEvent.click(await screen.findByTestId("traffic-call:c2"));
    fireEvent.click(await screen.findByRole("button", { name: "Create endpoint from this call" }));
    await waitFor(() => expect(screen.getByTestId("tabs")).toHaveTextContent("GET /transfers/{id}/lines Filled from an unmatched call: GET /transfers/tr_1/lines"));
  });

  it("lists every webhook attempt with the signature header the receiver saw", async () => {
    stub([HOOK]);
    renderWith(<TrafficPage />);
    fireEvent.click(await screen.findByTestId("traffic-webhook:evt_1"));
    const detail = await screen.findByTestId("traffic-detail");
    await waitFor(() => expect(within(detail).getByText("v1=abc")).toBeInTheDocument());
    expect(within(detail).getByText(/Attempt 1: retryable, receiver answered 503/)).toBeInTheDocument();
  });

  it("asks the server for one kind, one session and unmatched calls only", async () => {
    const fetchMock = stub([MISS]);
    renderWith(<TrafficPage />);
    await screen.findByTestId("traffic-call:c2");
    const asked = (needle: string) => fetchMock.mock.calls.some(([u]) => String(u).includes(needle));
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Kind" }), { key: "ArrowDown" });
    fireEvent.click(screen.getByRole("option", { name: "Webhooks" }));
    await waitFor(() => expect(asked("kind=webhook")).toBe(true));
    fireEvent.keyDown(await screen.findByRole("combobox", { name: "Session" }), { key: "ArrowDown" });
    fireEvent.click(screen.getByRole("option", { name: "t1" }));
    await waitFor(() => expect(asked("session=t1")).toBe(true));
    fireEvent.click(screen.getByRole("button", { name: "Unmatched only" }));
    await waitFor(() => expect(asked("unmatched=true")).toBe(true));
  });
});

const INFO = {
  serverName: "Staging", listenerBaseUrl: "http://mock.test", listenerUrls: ["http://mock.test"], callers: "Only this machine can call mocks.",
  webhookHosts: ["hooks.staging.test", "localhost"], blockedRanges: ["Link-local addresses", "Multicast addresses"], retentionHours: 168,
};

describe("ServerSettings", () => {
  it("shows the read-only facts and says who sets them", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json(INFO)));
    renderWith(<ServerSettings />);
    expect(await screen.findByTestId("server-url")).toHaveTextContent("http://mock.test/s/<mock>");
    expect(screen.getByTestId("server-callers")).toHaveTextContent("Only this machine can call mocks.");
    expect(screen.getByTestId("server-hosts")).toHaveTextContent("hooks.staging.test, localhost");
    expect(screen.getByTestId("server-blocked")).toHaveTextContent("Link-local addresses; Multicast addresses");
    expect(screen.getByTestId("server-retention")).toHaveTextContent("7 days");
    expect(screen.getByText(/Ask them to change one/)).toBeInTheDocument();
    expect(screen.queryByText(/MOCKRIFT_/)).toBeNull();
  });

  it("says no webhook can be delivered when no host is allowed", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json({ ...INFO, webhookHosts: [] })));
    renderWith(<ServerSettings />);
    expect(await screen.findByText(/no webhook can be delivered/)).toBeInTheDocument();
  });

  it("lists every mock URL when the server has several domains", async () => {
    const listenerUrls = ["https://mocks.example.com", "https://mocks.internal"];
    vi.stubGlobal("fetch", vi.fn(async () => json({ ...INFO, listenerBaseUrl: listenerUrls[0], listenerUrls })));
    renderWith(<ServerSettings />);
    const row = await screen.findByTestId("server-url");
    expect(row).toHaveTextContent("Mock URLs");
    expect(row).toHaveTextContent("https://mocks.example.com/s/<mock>");
    expect(row).toHaveTextContent("https://mocks.internal/s/<mock>");
  });
});
