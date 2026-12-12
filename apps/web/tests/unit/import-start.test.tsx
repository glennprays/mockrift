import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Home } from "@/features/workbench/Home";
import { AuthProvider } from "@/shell/auth";
import { WorkspaceProvider, useWorkspace } from "@/shell/workspace";
import { setCsrfToken } from "@/lib/session";

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

const MOCK = { id: "m1", slug: "payments", name: "Payments", currentRevision: 3, updatedAt: "2026-01-01T00:00:00Z", lastBy: "Team" };
const ROWS = [
  { key: "resource:pets", kind: "resource", label: "pets", detail: "resource, 1 example record", item: {}, exists: false },
  { key: "endpoint:GET /pets", kind: "endpoint", label: "GET /pets", detail: "1 response", item: {}, exists: false },
  { key: "endpoint:POST /pets", kind: "endpoint", label: "POST /pets", detail: "2 responses", item: {}, exists: false },
];
/** The server flags rows that already exist only when it is told which mock the import is for. */
function analyzed(body: string | undefined) {
  const forMock = body !== undefined && JSON.parse(body).mockId !== undefined;
  return {
    analysisId: "an1",
    suggestedName: "Pets API",
    analysis: {
      format: "OpenAPI 3", title: "Pets API", operations: 2,
      rows: ROWS.map((r) => ({ ...r, exists: forMock && r.key === "endpoint:GET /pets" })),
      unsupported: [{ what: "POST /upload", reason: "callbacks is not supported and was ignored" }],
    },
  };
}

function Tabs() {
  const w = useWorkspace();
  return <output data-testid="tabs">{w.tabs.map((t) => (t.kind === "endpoint" ? `endpoint:${t.draft.path}` : t.kind)).join("|")}</output>;
}

const SESSION = { authRequired: true, signedIn: true, displayName: "Team", csrfToken: "c", serverName: "Staging" };

function setup(handler: (url: string, init?: RequestInit) => Response | Promise<Response>) {
  const fetchMock = vi.fn(async (input: string, init?: RequestInit) => {
    const u = String(input);
    if (u.endsWith("/api/v1/session")) return json(SESSION);
    if (u.endsWith("/api/v1/server-info")) return json({ serverName: "Staging", listenerBaseUrl: "http://mock.test" });
    return handler(u, init);
  });
  vi.stubGlobal("fetch", fetchMock);
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, refetchInterval: false } } });
  render(
    <QueryClientProvider client={qc}>
      <AuthProvider>
        <WorkspaceProvider>
          <Home />
          <Tabs />
        </WorkspaceProvider>
      </AuthProvider>
    </QueryClientProvider>,
  );
  return fetchMock;
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  localStorage.clear();
  setCsrfToken(null);
});

const TEMPLATES = { items: [{ id: "payment-transfer", title: "Payment transfer", summary: "Create a transfer.", mockName: "Payments", items: 8 }] };

describe("first screen", () => {
  it("offers the four ways in", async () => {
    setup((u) => (u.includes("mock-templates") ? json(TEMPLATES) : json({})));
    expect(await screen.findByRole("button", { name: "New endpoint" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Import" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Describe it to the agent" })).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Start from Payment transfer" })).toBeInTheDocument();
  });

  it("creates the template's mock, shows its signing secret once and then opens its main endpoint", async () => {
    setup((u, init) => {
      if (u.includes("mock-templates")) return json(TEMPLATES);
      if (u.includes("from-template") && init?.method === "POST") return json({ mock: MOCK, signingSecret: "whsec_once", mainEndpointId: "e1" }, 201);
      if (u.includes("/api/v1/mocks/m1")) {
        return json({ mock: MOCK, currentRevision: 3, endpoints: [{ id: "e1", name: "Create transfer", method: "POST", path: "/transfers", responses: [{ id: "r1", name: "", status: 201, delayMs: 0, headers: {}, body: null, rule: null }], data: { action: "create" }, idempotency: {} }], resources: [], scenarios: [] });
      }
      return json({});
    });
    fireEvent.click(await screen.findByRole("button", { name: "Start from Payment transfer" }));
    expect(await screen.findByTestId("secret-once")).toHaveTextContent("whsec_once");
    expect(screen.getByTestId("tabs")).toHaveTextContent("");
    fireEvent.click(screen.getByRole("button", { name: "Done" }));
    await waitFor(() => expect(screen.getByTestId("tabs")).toHaveTextContent("endpoint:/transfers"));
  });
});

describe("Import tab", () => {
  async function open() {
    const fetchMock = setup((u, init) => {
      if (u.includes("mock-templates")) return json(TEMPLATES);
      if (u.endsWith("/api/v1/mocks")) return json({ items: [MOCK] });
      if (u.includes("/api/v1/mocks/m1")) return json({ mock: MOCK, currentRevision: 3, endpoints: [], resources: [], scenarios: [] });
      if (u.includes("import/analyze")) return json(analyzed(String(init?.body)));
      if (u.includes("import/apply") && init?.method === "POST") {
        return json({ mock: { ...MOCK, id: "m2", name: "Pets API" }, signingSecret: "whsec_new", created: 2, replaced: 0, revision: 2 });
      }
      return json({});
    });
    fireEvent.click(await screen.findByRole("button", { name: "Import" }));
    return fetchMock;
  }

  it("reads a document, shows what was detected, the rows and what is not imported", async () => {
    const fetchMock = await open();
    fireEvent.change(await screen.findByLabelText("Document contents"), { target: { value: '{"openapi":"3.0.3"}' } });
    fireEvent.click(screen.getByRole("button", { name: "Read document" }));
    expect(await screen.findByTestId("import-detected")).toHaveTextContent("OpenAPI 3, Pets API, 2 operations");
    const list = screen.getByRole("list", { name: "Items to import" });
    expect(within(list).getAllByRole("listitem")).toHaveLength(3);
    expect(screen.getByTestId("import-unsupported")).toHaveTextContent("callbacks is not supported");
    const sent = fetchMock.mock.calls.find(([u]) => String(u).includes("import/analyze"))!;
    expect(JSON.parse(String(sent[1]?.body))).toEqual({ text: '{"openapi":"3.0.3"}' });
  });

  it("imports only the rows left on, into a new mock named from the title, and shows the signing secret once", async () => {
    const fetchMock = await open();
    fireEvent.change(await screen.findByLabelText("Document contents"), { target: { value: "x" } });
    fireEvent.click(screen.getByRole("button", { name: "Read document" }));
    await screen.findByTestId("import-detected");
    expect(screen.getByLabelText("Name of the new mock")).toHaveValue("Pets API");
    fireEvent.click(screen.getByRole("switch", { name: "Import POST /pets" }));
    const button = screen.getByRole("button", { name: "Import 2 items" });
    fireEvent.click(button);
    expect(await screen.findByTestId("secret-once")).toHaveTextContent("whsec_new");
    const apply = fetchMock.mock.calls.find(([u]) => String(u).includes("import/apply"))!;
    expect(JSON.parse(String(apply[1]?.body))).toEqual({
      analysisId: "an1", newMockName: "Pets API", include: ["resource:pets", "endpoint:GET /pets"], replace: [],
    });
  });

  it("into an existing mock, flags what exists and replaces it only when Replace is on", async () => {
    const fetchMock = await open();
    fireEvent.change(await screen.findByLabelText("Document contents"), { target: { value: "x" } });
    fireEvent.click(screen.getByRole("button", { name: "Read document" }));
    await screen.findByTestId("import-detected");
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Where to import" }), { key: "ArrowDown" });
    fireEvent.click(screen.getByRole("option", { name: "Payments" }));
    await waitFor(() => expect(fetchMock.mock.calls.filter(([u]) => String(u).includes("import/analyze"))).toHaveLength(2));
    expect(JSON.parse(String(fetchMock.mock.calls.filter(([u]) => String(u).includes("import/analyze"))[1]![1]?.body)).mockId).toBe("m1");
    expect(await screen.findByText("Already exists")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Import 2 items" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("switch", { name: "Replace GET /pets" }));
    expect(screen.getByRole("button", { name: "Import 3 items" })).toBeInTheDocument();
  });

  it("shows the server's sentence when the document cannot be read", async () => {
    setup((u) => {
      if (u.includes("mock-templates")) return json(TEMPLATES);
      if (u.endsWith("/api/v1/mocks")) return json({ items: [] });
      if (u.includes("import/analyze")) return json({ error: { code: "IMPORT_UNSUPPORTED", message: "Swagger 2.0 is not supported. Convert it to OpenAPI 3 first.", details: [] } }, 422);
      return json({});
    });
    fireEvent.click(await screen.findByRole("button", { name: "Import" }));
    fireEvent.change(await screen.findByLabelText("Document contents"), { target: { value: "x" } });
    fireEvent.click(screen.getByRole("button", { name: "Read document" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Swagger 2.0 is not supported");
  });
});
