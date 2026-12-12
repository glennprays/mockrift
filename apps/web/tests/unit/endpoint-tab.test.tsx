import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AuthProvider } from "@/shell/auth";
import { WorkspaceProvider, useWorkspace, isDirtyTab } from "@/shell/workspace";
import { Home } from "@/features/workbench/Home";
import { parseCurl } from "@/lib/curl";
import { setCsrfToken } from "@/lib/session";

type Call = { method: string; url: string; body?: unknown };
let calls: Call[] = [];
let handlers: Array<(c: Call) => Response | null> = [];

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}
function err(status: number, code: string, message: string, details: unknown[] = []) {
  return json({ error: { code, message, requestId: "r", details } }, status);
}

const SESSION = { authRequired: true, signedIn: true, displayName: "Team", csrfToken: "c", serverName: "Staging" };
const ORDERS = { id: "m1", slug: "orders", name: "Orders", currentRevision: 3, updatedAt: "2026-01-01T00:00:00Z", requireAccessKey: false };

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
      if (u.endsWith("/api/v1/mocks")) return json({ items: [ORDERS] });
      if (/\/api\/v1\/mocks\/m1$/.test(u)) return json({ mock: { id: "m1", slug: "orders", name: "Orders", receivers: [] }, currentRevision: 3, endpoints: [], resources: [], scenarios: [] });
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

function Opener() {
  const ws = useWorkspace();
  return (
    <>
      <button onClick={() => ws.newEndpoint()}>open-new</button>
      <span data-testid="dirty">{ws.tabs.map((t) => (isDirtyTab(t) ? "dirty" : "clean")).join(",")}</span>
    </>
  );
}

function mount() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={qc}>
      <AuthProvider>
        <WorkspaceProvider>
          <Opener />
          <Home />
        </WorkspaceProvider>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

async function openNew() {
  fireEvent.click(screen.getByText("open-new"));
  return screen.findByLabelText("Path");
}

describe("endpoint tab", () => {
  it("starts blank with a 200 response and says it is not saved to a mock yet", async () => {
    mount();
    expect(screen.getByTestId("no-tabs")).toHaveTextContent("No tabs open");
    const path = await openNew();
    expect(path).toHaveAttribute("placeholder", "/path, or paste a cURL command");
    expect(screen.getByTestId("crumb")).toHaveTextContent("Not saved to a mock yet");
    expect(screen.getByTestId("responses-editor")).toHaveTextContent("200 OK");
    expect(screen.getByTestId("dirty")).toHaveTextContent("clean");
  });

  it("Send runs the unsaved tab as it is and shows the result without saving anything", async () => {
    handlers.push((c) => (c.url.endsWith("/api/v1/preview") ? json({ status: 201, headers: {}, body: '{"ok":true}', timeMs: 4, matched: true, sessionKey: "preview-ab", revision: 0 }) : null));
    mount();
    const path = await openNew();
    fireEvent.change(path, { target: { value: "/orders" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    await waitFor(() => expect(screen.getByTestId("result-status")).toHaveTextContent("201"));
    expect(screen.getByTestId("result-body")).toHaveTextContent('"ok": true');
    const preview = calls.find((c) => c.url.endsWith("/api/v1/preview"))!;
    expect((preview.body as { mockId: unknown }).mockId).toBeNull();
    expect((preview.body as { endpoint: { path: string } }).endpoint.path).toBe("/orders");
    expect(calls.some((c) => c.method === "POST" && c.url.includes("/items/"))).toBe(false);
  });

  it("the first Save asks where, creates a new mock by name with a derived URL, then saves into it", async () => {
    handlers.push((c) => {
      if (c.method === "POST" && c.url.endsWith("/api/v1/mocks")) return json({ mock: ORDERS, signingSecret: "whsec_x" }, 201);
      if (c.method === "POST" && c.url.endsWith("/api/v1/mocks/m1/items/endpoint")) {
        const item = { ...(c.body as { item: object }).item, id: "e1" };
        return json({ item, revision: 4, created: true }, 201);
      }
      return null;
    });
    mount();
    fireEvent.change(await openNew(), { target: { value: "/orders" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    const dialog = await screen.findByTestId("save-to");
    expect(within(dialog).getByText("Or a new mock")).toBeInTheDocument();
    fireEvent.change(within(dialog).getByPlaceholderText("Name, for example Orders"), { target: { value: "Orders" } });
    expect(within(dialog).getByLabelText("Address")).toHaveValue("orders");
    fireEvent.click(within(dialog).getByRole("button", { name: "Create and save" }));
    await waitFor(() => expect(screen.queryByTestId("save-to")).toBeNull());
    expect(calls.find((c) => c.method === "POST" && c.url.endsWith("/api/v1/mocks"))!.body).toMatchObject({ name: "Orders", slug: "orders" });
    await waitFor(() => expect(screen.getByTestId("crumb")).toHaveTextContent("Orders"));
    expect(screen.getByTestId("dirty")).toHaveTextContent("clean");
  });

  it("shows a validation error in words on the field that has it", async () => {
    handlers.push((c) =>
      c.method === "POST" && c.url.includes("/items/endpoint")
        ? err(422, "VALIDATION", "Status must be a number from 100 to 599.", [{ field: "responses[0].status", message: "Status must be a number from 100 to 599." }])
        : null,
    );
    localStorage.setItem(
      "mockrift.workbench.v2",
      JSON.stringify({
        active: "t1",
        tabs: [{ id: "t1", kind: "endpoint", mockId: "m1", itemId: null, base: 3, saved: null, draft: { name: "", method: "GET", path: "/a", data: { action: "none", resourceId: null, mapping: {}, callbackFrom: "none" }, responses: [{ name: "", status: 700, delayMs: 0, headers: {}, body: null, rule: null }], idempotency: { mode: "off", header: "Idempotency-Key", ttlSeconds: 86400, conflictStatus: 409 } } }],
      }),
    );
    mount();
    fireEvent.click(await screen.findByRole("button", { name: "Save" }));
    const alert = await screen.findByText("Status must be a number from 100 to 599.");
    expect(alert).toHaveAttribute("role", "alert");
    expect(screen.getByLabelText("Status")).toHaveAttribute("aria-invalid", "true");
    expect(document.body.textContent).not.toMatch(/\$\.|schema/);
  });

  it("holds a conflicting save and lets the person keep theirs, which is resent as forced", async () => {
    let attempts = 0;
    handlers.push((c) => {
      if (c.method === "PUT" && c.url.includes("/items/endpoint/e1")) {
        attempts += 1;
        if ((c.body as { force?: boolean }).force) return json({ item: { ...(c.body as { item: object }).item, id: "e1" }, revision: 6, created: false });
        return err(409, "SAVE_CONFLICT", "Dimas saved this 2 min ago.", [{ item: { id: "e1", name: "theirs", method: "GET", path: "/a", responses: [] }, revision: 5, by: "Dimas", at: new Date().toISOString() }]);
      }
      return null;
    });
    const draft = { name: "mine", method: "GET", path: "/a", data: { action: "none", resourceId: null, mapping: {}, callbackFrom: "none" }, responses: [{ id: "r1", name: "", status: 200, delayMs: 0, headers: {}, body: null, rule: null }], idempotency: { mode: "off", header: "Idempotency-Key", ttlSeconds: 86400, conflictStatus: 409 } };
    localStorage.setItem("mockrift.workbench.v2", JSON.stringify({ active: "t1", tabs: [{ id: "t1", kind: "endpoint", mockId: "m1", itemId: "e1", base: 3, saved: { ...draft, name: "old" }, draft }] }));
    mount();
    fireEvent.click(await screen.findByRole("button", { name: "Save" }));
    const dialog = await screen.findByTestId("conflict");
    expect(within(dialog).getByRole("heading")).toHaveTextContent("Dimas saved this");
    expect(within(dialog).getByRole("button", { name: "View changes" })).toBeInTheDocument();
    fireEvent.click(within(dialog).getByRole("button", { name: "Keep mine" }));
    await waitFor(() => expect(screen.queryByTestId("conflict")).toBeNull());
    expect(attempts).toBe(2);
    expect(calls.filter((c) => c.method === "PUT").at(-1)!.body).toMatchObject({ force: true, baseRevision: 3 });
  });

  it("View changes shows the difference and closing it returns to the three choices", async () => {
    handlers.push((c) => {
      if (c.method === "PUT" && c.url.includes("/items/endpoint/e1")) {
        return err(409, "SAVE_CONFLICT", "Dimas saved this 2 min ago.", [{ item: { id: "e1", name: "theirs", method: "GET", path: "/a", responses: [] }, revision: 5, by: "Dimas", at: new Date().toISOString() }]);
      }
      return null;
    });
    const draft = { name: "mine", method: "GET", path: "/a", data: { action: "none", resourceId: null, mapping: {}, callbackFrom: "none" }, responses: [{ id: "r1", name: "", status: 200, delayMs: 0, headers: {}, body: null, rule: null, exampleRequest: { headers: {}, body: null } }], idempotency: { mode: "off", header: "Idempotency-Key", ttlSeconds: 86400, conflictStatus: 409 } };
    localStorage.setItem("mockrift.workbench.v2", JSON.stringify({ active: "t1", tabs: [{ id: "t1", kind: "endpoint", mockId: "m1", itemId: "e1", base: 3, saved: { ...draft, name: "old" }, draft }] }));
    mount();
    fireEvent.click(await screen.findByRole("button", { name: "Save" }));
    fireEvent.click(within(await screen.findByTestId("conflict")).getByRole("button", { name: "View changes" }));
    const changes = within(await screen.findByTestId("changes")).getByLabelText("Changes");
    expect(changes).toHaveTextContent('- "name": "theirs"');
    expect(changes).toHaveTextContent('+ "name": "mine"');
    fireEvent.click(within(screen.getByTestId("changes")).getByRole("button", { name: "Close" }));
    const back = await screen.findByTestId("conflict");
    expect(back).toHaveTextContent("Dimas saved this");
    expect(within(back).getByRole("button", { name: "Keep mine" })).toBeInTheDocument();
  });

  it("asks before resetting data and resends with confirmReset", async () => {
    handlers.push((c) => {
      if (c.method === "PUT" && c.url.includes("/items/endpoint/e1")) {
        if ((c.body as { confirmReset?: boolean }).confirmReset) return json({ item: { ...(c.body as { item: object }).item, id: "e1" }, revision: 6, created: false });
        return err(409, "RESET_REQUIRED", "This changes data that will start again.", [{ resourceName: "transfers", sessions: [{ session: "shared", records: 18, pending: 2 }] }]);
      }
      return null;
    });
    const draft = { name: "x", method: "GET", path: "/a", data: { action: "none", resourceId: null, mapping: {}, callbackFrom: "none" }, responses: [{ id: "r1", name: "", status: 200, delayMs: 0, headers: {}, body: null, rule: null }], idempotency: { mode: "off", header: "Idempotency-Key", ttlSeconds: 86400, conflictStatus: 409 } };
    localStorage.setItem("mockrift.workbench.v2", JSON.stringify({ active: "t1", tabs: [{ id: "t1", kind: "endpoint", mockId: "m1", itemId: "e1", base: 3, saved: { ...draft, name: "old" }, draft }] }));
    mount();
    fireEvent.click(await screen.findByRole("button", { name: "Save" }));
    const dialog = await screen.findByTestId("reset-required");
    expect(within(dialog).getByRole("heading")).toHaveTextContent("Save and reset data?");
    expect(dialog).toHaveTextContent("18 records and 2 pending state changes");
    fireEvent.click(within(dialog).getByRole("button", { name: "Save and reset" }));
    await waitFor(() => expect(screen.queryByTestId("reset-required")).toBeNull());
    expect(calls.filter((c) => c.method === "PUT").at(-1)!.body).toMatchObject({ confirmReset: true });
  });

  it("keeps unsaved tabs across a reload and never stores credentials", async () => {
    mount();
    fireEvent.change(await openNew(), { target: { value: "/keep-me" } });
    cleanup();
    const stored = localStorage.getItem("mockrift.workbench.v2")!;
    expect(stored).toContain("/keep-me");
    expect(stored).not.toMatch(/csrf|cookie|session|authorization/i);
    mount();
    expect(await screen.findByLabelText("Path")).toHaveValue("/keep-me");
    expect(screen.getByTestId("dirty")).toHaveTextContent("dirty");
  });

  it("pasting a cURL command fills method and path, and the body becomes the example request", async () => {
    mount();
    const path = await openNew();
    fireEvent.change(path, {
      target: { value: `curl -X POST https://mock.test/orders -H 'Content-Type: application/json' -H 'Authorization: Bearer secret' -d '{"item":"book"}'` },
    });
    expect(screen.getByLabelText("Path")).toHaveValue("/orders");
    expect(screen.getByRole("combobox", { name: "Method" })).toHaveTextContent("POST");
    const stored = localStorage.getItem("mockrift.workbench.v2")!;
    expect(stored).toContain('"item":"book"');
    expect(stored).not.toContain("secret");
  });
});

describe("parseCurl", () => {
  it("makes the path relative to the mock host, drops credentials, and defaults to POST with data", () => {
    const p = parseCurl(`curl 'https://h.test/s/orders/orders?x=1' -u user:pw -H 'Cookie: a=b' -H 'X-Tier: gold' --data-raw '{"a":1}'`, "https://h.test/s/orders")!;
    expect(p.path).toBe("/orders?x=1");
    expect(p.method).toBe("POST");
    expect(p.headers).toEqual({ "X-Tier": "gold" });
    expect(p.body).toEqual({ a: 1 });
    expect(parseCurl("echo hi")).toBeNull();
  });
});
