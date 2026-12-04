import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { describe, expect, it, vi } from "vitest";
import { TrafficPage } from "@/features/traffic/TrafficPage";
import { ReceiverSettings } from "@/features/settings/ReceiverSettings";

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

const MOCK_ID = "11111111-1111-1111-1111-111111111111";
const base = { mockId: MOCK_ID, mockName: "Payments", mockSlug: "payments", at: "2026-01-01T00:00:10Z" };
const CALL = { ...base, kind: "call", key: "7", label: "POST", detail: "/s/payments/transfers", state: null, code: 202, ms: 12, matched: true, errorCode: null };
const MISS = { ...base, kind: "call", key: "8", label: "GET", detail: "/s/payments/transfers", state: null, code: 404, ms: 3, matched: false, errorCode: null };
const STATE = { ...base, kind: "state", key: "t1", label: "transfer", detail: "k-1", state: "PROCESSING to SUCCESS", code: null, ms: null, matched: null, errorCode: null };
const HOOK = { ...base, kind: "webhook", key: "evt_1", label: "transfer.completed", detail: "http://localhost:9000/hook", state: "DEAD", code: 503, ms: 40, matched: null, errorCode: "HTTP_503" };

function stub(items: unknown[]) {
  const fetchMock = vi.fn(async (input: string) => {
    if (input.includes("/api/v1/sandboxes?")) return json({ items: [{ id: MOCK_ID, name: "Payments", slug: "payments", status: "ACTIVE" }], total: 1 });
    if (input.includes("/api/v1/traffic")) return json({ items, hasMore: false, retentionHours: 168 });
    if (input.includes("/explanation")) return json({ matched: false, closestEndpoint: "POST /transfers", reasons: ["The path matches, but this endpoint answers POST and the call was GET."] });
    if (input.includes("/attempts")) {
      return json({
        eventId: "evt_1", payload: "{}",
        items: [{ attemptId: "att_1", startedAt: "2026-01-01T00:00:11Z", outcome: "RETRYABLE", responseCode: 503, durationMs: 40, headers: { "Mockrift-Signature": "v1=abc", "Mockrift-Event-Id": "evt_1" } }],
      });
    }
    return json({});
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

function renderWith(ui: React.ReactElement) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, refetchInterval: false } } });
  return render(<QueryClientProvider client={qc}>{ui}</QueryClientProvider>);
}

describe("TrafficPage", () => {
  it("shows calls, state changes and webhooks with a text kind and result", async () => {
    stub([HOOK, STATE, CALL]);
    renderWith(<TrafficPage />);
    expect(await screen.findByTestId("traffic-webhook:evt_1")).toHaveTextContent("Failed");
    expect(screen.getByTestId("traffic-state:t1")).toHaveTextContent("PROCESSING to SUCCESS");
    expect(screen.getByTestId("traffic-call:7")).toHaveTextContent("202");
    expect(screen.getByText(/Kept for 7 days/)).toBeInTheDocument();
  });

  it("explains an unmatched call from the server when its row is opened", async () => {
    stub([MISS]);
    renderWith(<TrafficPage />);
    fireEvent.click(await screen.findByTestId("traffic-call:8"));
    expect(await screen.findByText("POST /transfers")).toBeInTheDocument();
    expect(screen.getByText(/answers POST and the call was GET/)).toBeInTheDocument();
  });

  it("lists every webhook attempt with the signature header the receiver saw", async () => {
    stub([HOOK]);
    renderWith(<TrafficPage />);
    fireEvent.click(await screen.findByTestId("traffic-webhook:evt_1"));
    const detail = await screen.findByTestId("traffic-detail");
    await waitFor(() => expect(within(detail).getByText("v1=abc")).toBeInTheDocument());
    expect(within(detail).getByText(/Attempt 1: retryable, receiver answered 503/)).toBeInTheDocument();
  });

  it("asks the server for unmatched calls only and for one kind", async () => {
    const fetchMock = stub([MISS]);
    renderWith(<TrafficPage />);
    await screen.findByTestId("traffic-call:8");
    fireEvent.change(screen.getByLabelText("Kind"), { target: { value: "webhook" } });
    await waitFor(() => expect(fetchMock.mock.calls.some(([u]) => String(u).includes("kind=webhook"))).toBe(true));
    fireEvent.click(screen.getByRole("button", { name: "Unmatched only" }));
    await waitFor(() => expect(fetchMock.mock.calls.some(([u]) => String(u).includes("unmatched=true"))).toBe(true));
  });
});

describe("ReceiverSettings", () => {
  it("lists the allowed hosts and says who sets them", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json({ allowedHosts: ["hooks.staging.test", "localhost"] })));
    renderWith(<ReceiverSettings />);
    const list = await screen.findByRole("list", { name: "Allowed receiver hosts" });
    expect(within(list).getByText("hooks.staging.test")).toBeInTheDocument();
    expect(screen.getByText(/ask them to add one/)).toBeInTheDocument();
  });

  it("says no webhook can be delivered when the list is empty", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json({ allowedHosts: [] })));
    renderWith(<ReceiverSettings />);
    expect(await screen.findByText(/no webhook can be delivered/)).toBeInTheDocument();
  });
});
