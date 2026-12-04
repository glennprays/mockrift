import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { describe, expect, it, vi } from "vitest";
import { FaultsPage } from "@/features/faults/FaultsPage";

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

const MOCK = { id: "m-1", name: "Payments", slug: "payments", status: "ACTIVE", liveRevision: 1, draftRevision: null };
const FAULT = {
  id: "f-1", mockId: "m-1", mockName: "Payments", mockSlug: "payments", endpointRef: null, kind: "status", rule: "every_nth",
  n: 2, statusCode: 503, delayMs: null, preset: null, on: false, switchedBy: null, switchedAt: null, autoOffAt: null,
  description: "Error 503 on every 2nd call", served: 10, fired: 5,
};

function stub(onPut?: (init: RequestInit) => Response) {
  const fetchMock = vi.fn(async (input: string, init?: RequestInit) => {
    if (input.includes("/api/v1/sandboxes?")) return json({ items: [MOCK], total: 1 });
    if (input.includes("/revisions/1")) return json({ sandboxId: "m-1", revision: 1, status: "PUBLISHED", definition: { endpoints: [] } });
    if (input.endsWith("/api/v1/faults")) return json({ items: [FAULT] });
    if (input.endsWith("/api/v1/fault-presets")) {
      return json({ presets: { full_outage: [{ label: "Every call returns 503", kind: "status", rule: "every_nth", n: 1 }] } });
    }
    if (input.includes("/api/v1/faults/") && init?.method === "PUT") return onPut ? onPut(init) : json({ ...FAULT, on: true });
    return json({});
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

function renderPage() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, refetchInterval: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={qc}>
      <FaultsPage />
    </QueryClientProvider>,
  );
}

describe("FaultsPage", () => {
  it("shows hits per switch and switches a fault on without publishing", async () => {
    const fetchMock = stub();
    renderPage();
    const row = await screen.findByTestId("fault-f-1");
    expect(within(row).getByText("5/10")).toBeInTheDocument();
    fireEvent.click(within(row).getByRole("switch", { name: /Error 503 on every 2nd call/ }));
    await waitFor(() => {
      const put = fetchMock.mock.calls.find(([u, i]) => String(u).endsWith("/api/v1/faults/f-1") && i?.method === "PUT");
      expect(JSON.parse(String(put?.[1]?.body))).toMatchObject({ on: true });
    });
    expect(fetchMock.mock.calls.some(([u]) => String(u).includes("/publish"))).toBe(false);
  });

  it("shows the server's reason when a switch is refused", async () => {
    stub(() => json({ error: { code: "FAULT_NOT_APPLICABLE", message: "needs an immediate webhook", requestId: "r", details: [] } }, 409));
    renderPage();
    const row = await screen.findByTestId("fault-f-1");
    fireEvent.click(within(row).getByRole("switch"));
    expect(await screen.findByRole("alert")).toHaveTextContent("needs an immediate webhook");
  });

  it("lists the exact rules of a preset before applying it", async () => {
    const fetchMock = stub();
    renderPage();
    await screen.findByTestId("fault-f-1");
    fireEvent.click(await screen.findByRole("button", { name: "Full outage" }));
    expect(await screen.findByText("Every call returns 503")).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([u, i]) => String(u).includes("/fault-presets/") && i?.method === "POST")).toBe(false);
  });
});
