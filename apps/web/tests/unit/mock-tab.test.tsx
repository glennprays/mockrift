import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AuthProvider } from "@/shell/auth";
import { WorkspaceProvider } from "@/shell/workspace";
import { Home } from "@/features/workbench/Home";
import { diffLines } from "@/features/workbench/diff";
import { setCsrfToken } from "@/lib/session";

type Call = { method: string; url: string; body?: unknown };
let calls: Call[] = [];
let handlers: Array<(c: Call) => Response | null> = [];
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const err = (status: number, code: string, message: string, details: unknown[] = []) => json({ error: { code, message, requestId: "r", details } }, status);

const OVERVIEW = { id: "m1", slug: "pay", name: "Payments", revision: 12, savedBy: "Team", savedAt: new Date().toISOString(), requireAccessKey: false, receivers: [{ url: "http://ok.test/hook", host: "ok.test", allowed: true, problem: null }, { url: "http://bad.test/hook", host: "bad.test", allowed: false, problem: "bad.test is outside the hosts this server allows." }] };
const EP = { id: "e1", name: "", method: "POST", path: "/transfers", data: { action: "none", resourceId: null, mapping: {}, callbackFrom: "none" }, responses: [{ id: "r1", name: "", status: 201, delayMs: 0, headers: {}, body: null, rule: null }], idempotency: { mode: "off", header: "Idempotency-Key", ttlSeconds: 86400, conflictStatus: 409 } };
const VIEW = { mock: { id: "m1", slug: "pay", name: "Payments", receivers: ["http://ok.test/hook", "http://bad.test/hook"] }, currentRevision: 12, endpoints: [EP], resources: [], scenarios: [] };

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
      if (u.endsWith("/api/v1/session")) return json({ authRequired: true, signedIn: true, displayName: "Team", csrfToken: "c", serverName: "S" });
      if (u.endsWith("/api/v1/server-info")) return json({ serverName: "S", listenerBaseUrl: "http://m.test" });
      if (u.endsWith("/overview")) return json(OVERVIEW);
      if (/\/api\/v1\/mocks\/m1$/.test(u)) return json(VIEW);
      if (u.endsWith("/deliveries")) return json({ items: [{ eventId: "evt_1", eventType: "transfer.completed", session: "shared", recordId: "rec_1", url: "http://bad.test/hook", host: "bad.test", status: "DEAD", attempts: 1, maxAttempts: 6, lastError: "BLOCKED", lastCode: null, occurredAt: new Date().toISOString(), hostAllowed: false }] });
      if (u.endsWith("/deliveries/evt_1")) return json({ eventId: "evt_1", payload: { type: "transfer.completed" }, attempts: [{ attemptId: "att_1", startedAt: new Date().toISOString(), outcome: "BLOCKED", responseCode: null, durationMs: 2, timestamp: "1700000000", signature: null }] });
      if (u.endsWith("/sessions")) return json({ items: [{ key: "shared", records: 18, pending: 2, lastUsedAt: null }, { key: "run-1", records: 3, pending: 0, lastUsedAt: new Date().toISOString() }] });
      if (u.includes("/revisions/") && !u.includes("/restore")) return json({ mock: {}, endpoints: [], resources: [], scenarios: [] });
      if (u.includes("/revisions")) return json({ items: [{ number: 12, kind: "save", by: "Team", at: new Date().toISOString(), itemsChanged: [{ kind: "endpoint", id: "e1", label: "POST /transfers", change: "updated" }] }, { number: 11, kind: "save", by: "Dimas", at: new Date().toISOString(), itemsChanged: [] }] });
      return err(404, "NOT_FOUND", "no handler for " + u);
    }),
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  setCsrfToken(null);
});

function open(section?: string) {
  localStorage.setItem("mockrift.workbench.v2", JSON.stringify({ active: "t1", tabs: [{ id: "t1", kind: "mock", mockId: "m1", itemId: null, section }] }));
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

describe("mock overview", () => {
  it("shows the live line, the URL, the headers and a cURL example", async () => {
    open();
    const pane = await screen.findByTestId("overview-pane");
    expect(await within(pane).findByText("http://m.test/s/pay")).toBeInTheDocument();
    expect(within(pane).getByTestId("live-line")).toHaveTextContent("Live, revision 12, saved by Team");
    expect(within(pane).getByText("Mockrift-Session")).toBeInTheDocument();
    expect(pane).toHaveTextContent("curl -X POST http://m.test/s/pay/transfers");
    expect(document.body.textContent).not.toMatch(/MOCKRIFT_|\$\.|schema/);
  });

  it("offers the Postman and OpenAPI exports of this mock by its address", async () => {
    open();
    const pane = await screen.findByTestId("overview-pane");
    expect(within(pane).getByTestId("export-postman")).toHaveAttribute("href", expect.stringMatching(/\/api\/v1\/mocks\/by-slug\/pay\/export\?format=postman$/));
    expect(within(pane).getByTestId("export-openapi")).toHaveAttribute("href", expect.stringMatching(/\/api\/v1\/mocks\/by-slug\/pay\/export\?format=openapi$/));
  });

  it("issues an access key once and does not keep it after Done", async () => {
    handlers.push((c) => (c.method === "PUT" && c.url.endsWith("/access-key") ? json({ requireAccessKey: true, accessKey: "mrkey_abc123" }) : null));
    open();
    fireEvent.click(await screen.findByRole("switch", { name: "Require access key" }));
    expect(await screen.findByTestId("secret-once")).toHaveTextContent("mrkey_abc123");
    fireEvent.click(screen.getByRole("button", { name: "Done" }));
    expect(screen.queryByText("mrkey_abc123")).toBeNull();
    expect(calls.find((c) => c.method === "PUT")!.body).toMatchObject({ require: true });
  });

  it("renames the mock as one saved revision against the current revision", async () => {
    handlers.push((c) => (c.method === "PUT" && /m1$/.test(c.url) ? json({ revision: 13, created: false }) : null));
    open();
    const input = await screen.findByLabelText("Mock name");
    fireEvent.change(input, { target: { value: "Payments v2" } });
    fireEvent.click(screen.getByRole("button", { name: "Rename" }));
    await waitFor(() => expect(calls.some((c) => c.method === "PUT")).toBe(true));
    expect(calls.find((c) => c.method === "PUT")!.body).toMatchObject({ baseRevision: 12, item: { name: "Payments v2" } });
  });
});

describe("webhooks", () => {
  it("marks each receiver host as allowed or not and explains blocked deliveries on the row", async () => {
    open("webhooks");
    const pane = await screen.findByTestId("webhooks-pane");
    expect(await within(pane).findByText("Host allowed")).toBeInTheDocument();
    expect(within(pane).getAllByText(/bad\.test is outside the hosts this server allows/).length).toBeGreaterThan(0);
    const row = await within(pane).findByText(/Not delivered: bad\.test is outside the hosts this server allows\./);
    fireEvent.click(row);
    expect(await within(pane).findByText(/Mockrift-Attempt-Id: att_1/)).toBeInTheDocument();
  });

  it("adds a receiver, showing the server's field error in words", async () => {
    handlers.push((c) =>
      c.method === "PUT" && /m1$/.test(c.url)
        ? err(422, "VALIDATION", "x", [{ field: "receivers[2]", message: "evil.example is outside the hosts this server allows." }])
        : null,
    );
    open("webhooks");
    fireEvent.change(await screen.findByLabelText("Receiver URL"), { target: { value: "http://evil.example/x" } });
    fireEvent.click(screen.getByRole("button", { name: "Add receiver" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("evil.example is outside the hosts this server allows.");
    expect((calls.find((c) => c.method === "PUT")!.body as { item: { receivers: string[] } }).item.receivers).toEqual(["http://ok.test/hook", "http://bad.test/hook", "http://evil.example/x"]);
  });

  it("shows a rotated signing secret once", async () => {
    handlers.push((c) => (c.method === "POST" && c.url.endsWith("/signing-secret/rotate") ? json({ signingSecret: "whsec_new" }) : null));
    open("webhooks");
    fireEvent.click(await screen.findByRole("button", { name: "Rotate secret" }));
    expect(await screen.findByTestId("secret-once")).toHaveTextContent("whsec_new");
    fireEvent.click(screen.getByRole("button", { name: "Done" }));
    expect(screen.queryByText("whsec_new")).toBeNull();
  });
});

describe("sessions and history", () => {
  it("asks before resetting shared data and says how many records go", async () => {
    handlers.push((c) =>
      c.method === "POST" && c.url.includes("/sessions/shared/reset")
        ? (c.body as { confirm?: boolean }).confirm
          ? json({ records: 18 })
          : err(409, "CONFIRM_REQUIRED", "x", [{ session: "shared", records: 18 }])
        : null,
    );
    open("sessions");
    const pane = await screen.findByTestId("sessions-pane");
    const shared = await within(pane).findByText("shared data");
    fireEvent.click(within(shared.closest("[role=row]") as HTMLElement).getByRole("button", { name: "Reset" }));
    const dialog = await screen.findByTestId("reset-shared");
    expect(dialog).toHaveTextContent("18 records and pending state changes are removed. Sessions are not affected.");
    fireEvent.click(within(dialog).getByRole("button", { name: "Reset" }));
    await waitFor(() => expect(screen.queryByTestId("reset-shared")).toBeNull());
    expect(calls.filter((c) => c.method === "POST" && c.url.includes("/reset")).at(-1)!.body).toMatchObject({ confirm: true });
  });

  it("resets a session without asking", async () => {
    handlers.push((c) => (c.method === "POST" && c.url.includes("/sessions/run-1/reset") ? json({ records: 3 }) : null));
    open("sessions");
    const run = await screen.findByText("run-1");
    fireEvent.click(within(run.closest("[role=row]") as HTMLElement).getByRole("button", { name: "Reset" }));
    await waitFor(() => expect(calls.some((c) => c.url.includes("/sessions/run-1/reset"))).toBe(true));
    expect(screen.queryByTestId("reset-shared")).toBeNull();
  });

  it("lists revisions, restores a whole mock and asks before a restore that clears data", async () => {
    handlers.push((c) => {
      if (c.method === "POST" && c.url.includes("/revisions/11/restore")) {
        return (c.body as { confirmReset?: boolean }).confirmReset ? json({ revision: 13 }) : err(409, "RESET_REQUIRED", "x", [{ resourceName: "transfers", sessions: [{ session: "shared", records: 5, pending: 0 }] }]);
      }
      return null;
    });
    open("history");
    const pane = await screen.findByTestId("history-pane");
    expect(await within(pane).findByText("rev 12")).toBeInTheDocument();
    expect(pane).toHaveTextContent("Restoring creates a new revision.");
    const row = within(pane).getByText("rev 11").closest("[role=row]") as HTMLElement;
    fireEvent.click(within(row).getByRole("button", { name: "Restore mock" }));
    const dialog = await screen.findByTestId("reset-required");
    expect(dialog).toHaveTextContent("shared: 5 records");
    fireEvent.click(within(dialog).getByRole("button", { name: "Save and reset" }));
    await waitFor(() => expect(calls.filter((c) => c.url.includes("/revisions/11/restore")).length).toBe(2));
    expect(calls.filter((c) => c.url.includes("/revisions/11/restore")).at(-1)!.body).toMatchObject({ confirmReset: true });
  });
});

describe("diffLines", () => {
  it("marks added, removed and kept lines", () => {
    expect(diffLines('{\n  "a": 1,\n  "b": 2\n}', '{\n  "a": 1,\n  "b": 3\n}').map((l) => `${l.kind}:${l.text.trim()}`)).toEqual(["same:{", 'same:"a": 1,', 'del:"b": 2', 'add:"b": 3', "same:}"]);
    expect(diffLines("null", '{\n  "x": 1\n}').every((l) => l.kind === "add")).toBe(true);
  });
});
