import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AuthProvider } from "@/shell/auth";
import { WorkspaceProvider } from "@/shell/workspace";
import { Home } from "@/features/workbench/Home";
import { setCsrfToken } from "@/lib/session";

type Call = { method: string; url: string; body?: unknown };
let calls: Call[] = [];
let handlers: Array<(c: Call) => Response | null> = [];

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const err = (status: number, code: string, message: string, details: unknown[] = []) => json({ error: { code, message, requestId: "r", details } }, status);

const SESSION = { authRequired: true, signedIn: true, displayName: "Team", csrfToken: "c", serverName: "Staging" };
const RESOURCE = { id: "r1", name: "transfers", states: ["PROCESSING", "SUCCESS"], initialState: "PROCESSING", stateChanges: [{ id: "c1", from: "PROCESSING", to: "SUCCESS", trigger: { type: "after", afterMs: 10000 }, emits: "transfer.completed" }], initialRecords: [{ id: "t1", amount: 10 }] };
const EP = { id: "e1", name: "Create", method: "POST", path: "/transfers", data: { action: "create", resourceId: "r1", mapping: {}, callbackFrom: "header" }, responses: [{ id: "x", name: "", status: 202, delayMs: 0, headers: {}, body: null, rule: null }], idempotency: { mode: "off", header: "Idempotency-Key", ttlSeconds: 86400, conflictStatus: 409 } };
const VIEW = { mock: { id: "m1", slug: "pay", name: "Payments", receivers: [] }, currentRevision: 5, endpoints: [EP], resources: [RESOURCE], scenarios: [] };

function seed(tab: object) {
  localStorage.setItem("mockrift.workbench.v2", JSON.stringify({ active: "t1", tabs: [tab] }));
}
const resourceTab = (over: object = {}) => ({ id: "t1", kind: "resource", mockId: "m1", itemId: "r1", base: 5, saved: RESOURCE, draft: RESOURCE, ...over });

beforeEach(() => {
  localStorage.clear();
  calls = [];
  handlers = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (u: string, init?: RequestInit) => {
      const c: Call = { method: init?.method ?? "GET", url: u, body: init?.body ? JSON.parse(String(init.body)) : undefined };
      calls.push(c);
      for (const h of handlers) {
        const r = h(c);
        if (r) return r;
      }
      if (u.endsWith("/api/v1/session")) return json(SESSION);
      if (u.endsWith("/api/v1/server-info")) return json({ serverName: "Staging", listenerBaseUrl: "http://mock.test" });
      if (u.endsWith("/api/v1/mocks")) return json({ items: [{ id: "m1", slug: "pay", name: "Payments", currentRevision: 5, updatedAt: "2026-01-01T00:00:00Z", requireAccessKey: false }] });
      if (/\/api\/v1\/mocks\/m1$/.test(u)) return json(VIEW);
      if (u.includes("/sessions") && u.includes("/records")) return json({ items: [{ id: "rec_1", state: "SUCCESS", amount: 7 }] });
      if (u.endsWith("/sessions")) return json({ items: [{ key: "shared", records: 1, pending: 0 }, { key: "run-1", records: 2, pending: 1 }] });
      if (u.includes("/crud-endpoints")) return json({ items: [{ key: "list", exists: false, item: { ...EP, method: "GET", name: "List transfers", path: "/transfers" } }, { key: "create", exists: true, item: EP }] });
      if (u.includes("/calls")) return json({ items: [] });
      return err(404, "NOT_FOUND", "no handler for " + u);
    }),
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  setCsrfToken(null);
});

function mount() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={qc}>
      <AuthProvider>
        <WorkspaceProvider>
          <Home />
        </WorkspaceProvider>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

describe("resource tab", () => {
  it("edits initial data like a spreadsheet and marks the tab unsaved", async () => {
    seed(resourceTab());
    mount();
    const cell = await screen.findByLabelText("amount of record 1");
    expect(cell).toHaveValue("10");
    fireEvent.change(cell, { target: { value: "25" } });
    fireEvent.click(screen.getByRole("button", { name: "+ Add record" }));
    expect(screen.getByLabelText("id of record 2")).toHaveAttribute("placeholder", "generated");
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(calls.some((c) => c.method === "PUT")).toBe(true));
    const put = calls.find((c) => c.method === "PUT")!.body as { item: { initialRecords: Array<Record<string, unknown>> }; baseRevision: number };
    expect(put.baseRevision).toBe(5);
    expect(put.item.initialRecords[0]).toMatchObject({ id: "t1", amount: 25 });
  });

  it("switches the Records view to a live session and shows its records", async () => {
    seed(resourceTab());
    mount();
    await waitFor(() => expect(calls.some((c) => c.url.endsWith("/sessions"))).toBe(true));
    await new Promise((r) => setTimeout(r, 50));
    fireEvent.click(await screen.findByRole("combobox", { name: "Records view" }));
    fireEvent.click(await screen.findByRole("option", { name: /Live: run-1/ }));
    await waitFor(() => expect(screen.getByRole("table", { name: "Live records" })).toBeInTheDocument());
    expect(within(screen.getByRole("table", { name: "Live records" })).getByText("SUCCESS")).toBeInTheDocument();
    expect(calls.some((c) => c.url.includes("/sessions/run-1/records?resourceId=r1"))).toBe(true);
  });

  it("asks before a state change that resets data, listing sessions and counts", async () => {
    handlers.push((c) =>
      c.method === "PUT" && !(c.body as { confirmReset?: boolean }).confirmReset
        ? err(409, "RESET_REQUIRED", "x", [{ resourceName: "transfers", sessions: [{ session: "shared", records: 18, pending: 3 }] }])
        : c.method === "PUT"
          ? json({ item: { ...RESOURCE, states: ["PROCESSING", "SUCCESS", "FAILED"] }, revision: 6, created: false })
          : null,
    );
    seed(resourceTab());
    mount();
    fireEvent.click(await screen.findByRole("tab", { name: "States" }));
    fireEvent.change(screen.getByLabelText("New state"), { target: { value: "failed" } });
    fireEvent.click(screen.getByRole("button", { name: "Add state" }));
    expect(screen.getByText("FAILED")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    const dialog = await screen.findByTestId("reset-required");
    expect(dialog).toHaveTextContent("shared: 18 records and 3 pending state changes");
    fireEvent.click(within(dialog).getByRole("button", { name: "Save and reset" }));
    await waitFor(() => expect(screen.queryByTestId("reset-required")).toBeNull());
    expect(calls.filter((c) => c.method === "PUT").at(-1)!.body).toMatchObject({ confirmReset: true });
  });

  it("describes state changes with typed durations and offers the missing CRUD endpoints", async () => {
    seed(resourceTab());
    mount();
    fireEvent.click(await screen.findByRole("tab", { name: "States" }));
    const row = screen.getByRole("group", { name: "State change 1" });
    expect(within(row).getByLabelText("After")).toHaveValue("10 s");
    expect(within(row).getByLabelText("Event sent")).toHaveValue("transfer.completed");
    fireEvent.click(screen.getByRole("tab", { name: "Endpoints" }));
    expect(await screen.findByText("Add the missing CRUD endpoints")).toBeInTheDocument();
    expect(screen.getByText("List transfers")).toBeInTheDocument();
    handlers.push((c) => (c.method === "POST" && c.url.endsWith("/api/v1/mocks/m1/items") ? json({ revision: 6 }, 201) : null));
    fireEvent.click(screen.getByRole("button", { name: "Add endpoints" }));
    await waitFor(() => expect(calls.some((c) => c.method === "POST" && c.url.endsWith("/items"))).toBe(true));
    const body = calls.find((c) => c.method === "POST" && c.url.endsWith("/items"))!.body as { items: Array<{ kind: string }> };
    expect(body.items).toHaveLength(1);
    expect(body.items[0]!.kind).toBe("endpoint");
  });
});

describe("endpoint Data and Idempotency", () => {
  const epTab = (over: object = {}) => ({ id: "t1", kind: "endpoint", mockId: "m1", itemId: "e1", base: 5, saved: EP, draft: EP, ...over });

  it("shows what the call does to data and links to the resource", async () => {
    seed(epTab());
    mount();
    fireEvent.click(await screen.findByRole("tab", { name: "Data" }));
    expect(await screen.findByTestId("data-editor")).toHaveTextContent("What this call does to stored data.");
    expect(screen.getByRole("button", { name: "Create" })).toHaveAttribute("aria-pressed", "true");
    await waitFor(() => expect(screen.getByTestId("data-editor")).toHaveTextContent("PROCESSING"));
    expect(screen.getByRole("button", { name: "resource" })).toBeInTheDocument();
  });

  it("edits idempotency mode, header and conflict status, and saves them", async () => {
    handlers.push((c) => (c.method === "PUT" ? json({ item: (c.body as { item: object }).item, revision: 6, created: false }) : null));
    seed(epTab());
    mount();
    fireEvent.click(await screen.findByRole("tab", { name: "Idempotency" }));
    fireEvent.click(screen.getByRole("button", { name: "Required" }));
    fireEvent.change(screen.getByLabelText("Header"), { target: { value: "X-Idem" } });
    fireEvent.change(screen.getByLabelText("Same key, another body"), { target: { value: "422" } });
    expect(screen.getByLabelText("Kept for")).toHaveValue("1440 min");
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(calls.some((c) => c.method === "PUT")).toBe(true));
    expect((calls.find((c) => c.method === "PUT")!.body as { item: { idempotency: unknown } }).item.idempotency).toMatchObject({ mode: "required", header: "X-Idem", conflictStatus: 422 });
  });
});
