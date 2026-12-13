import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AgentPanel } from "@/features/agent/AgentPanel";
import { WorkspaceProvider, useWorkspace } from "@/shell/workspace";
import { errorBody, jsonResponse, stubApi, type Call } from "./ai-test-utils";

vi.mock("@tanstack/react-router", () => ({
  Link: (props: Record<string, unknown>) => <a href="/settings">{props.children as React.ReactNode}</a>,
}));

const MOCK = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const PID = "11111111-1111-4111-8111-111111111111";
const CID = "cccccccc-cccc-4ccc-8ccc-cccccccccccc";
const A1 = "a0000000-0000-4000-8000-000000000001";
const A2 = "a0000000-0000-4000-8000-000000000002";

const CONFIG = {
  providers: [
    { id: PID, type: "anthropic", name: "Anthropic", baseUrl: null, keyLast4: "abcd", status: "connected", statusMessage: null, createdAt: "2026-01-01T00:00:00Z" },
  ],
  defaults: { providerId: PID, model: "claude-x", effort: null },
  encryptionAvailable: true,
};
const MODELS = {
  items: [
    { providerId: PID, providerName: "Anthropic", id: "claude-x", supportsEffort: true },
    { providerId: PID, providerName: "Anthropic", id: "claude-y", supportsEffort: false },
  ],
};
const conversation = { id: CID, mockId: MOCK, providerId: PID, model: "claude-x", effort: null, createdAt: "2026-01-01T00:00:00Z" };
const action = (id: string, over: Record<string, unknown> = {}) => ({
  id, tool: "set_scenario_for_everyone", summary: "Turn the scenario Provider timeout on for everyone for 15 minutes", arguments: {},
  status: "pending", result: null, expiresAt: "2026-01-01T00:10:00Z", ...over,
});
const turn = (pending: unknown[], stopped: string, extra: Record<string, unknown> = {}) => ({
  conversation,
  messages: [
    { seq: 1, role: "user", text: "Make transfers time out", at: "2026-01-01T00:00:00Z" },
    { seq: 2, role: "assistant", text: "I can do that.", at: "2026-01-01T00:00:01Z" },
  ],
  pending,
  proposals: [],
  stopped,
  ...extra,
});
const PROPOSAL = {
  id: "b0000000-0000-4000-8000-000000000001",
  baseRevision: 4,
  items: [
    { kind: "endpoint", id: null, item: { name: "Ping", method: "GET", path: "/ping", data: { action: "none", resourceId: null, mapping: {}, callbackFrom: "none" },
      responses: [{ name: "", status: 200, delayMs: 0, headers: {}, body: { ok: true }, rule: null }], idempotency: { mode: "off", header: "Idempotency-Key", ttlSeconds: 86400, conflictStatus: 409 } }, problems: [] },
    { kind: "scenario", id: null, item: { name: "Slow", slug: "slow", effects: [] }, problems: [{ field: "effects", message: "Add at least one effect." }] },
  ],
};

function base(extra: Record<string, (c: Call) => Response> = {}) {
  return stubApi({
    "GET /api/v1/mocks": () => jsonResponse({ items: [{ id: MOCK, name: "Payments", slug: "payments", currentRevision: 4 }] }),
    "GET /ai/config": () => jsonResponse(CONFIG),
    "GET /ai/models": () => jsonResponse(MODELS),
    [`POST /mocks/${MOCK}/agent/conversations`]: () => jsonResponse(conversation, 201),
    ...extra,
  });
}

function Tabs() {
  const w = useWorkspace();
  return <output data-testid="tabs">{w.tabs.map((t) => `${t.kind}${"note" in t && t.note ? "*" : ""}${"draft" in t && t.itemId === null ? "(new)" : ""}`).join("|")}</output>;
}

function renderWith(ui: React.ReactElement) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false, refetchInterval: false }, mutations: { retry: false } } });
  const result = render(
    <QueryClientProvider client={queryClient}>
      <WorkspaceProvider>
        {ui}
        <Tabs />
      </WorkspaceProvider>
    </QueryClientProvider>,
  );
  return { ...result, queryClient };
}

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

async function ask(text = "Make transfers time out") {
  fireEvent.change(await screen.findByLabelText("Message to the agent"), { target: { value: text } });
  fireEvent.click(screen.getByRole("button", { name: "Send" }));
}

describe("Agent panel", () => {
  it("states its scope first and, with no provider, links to Settings in one line", async () => {
    const api = base({ "GET /ai/config": () => jsonResponse({ providers: [], defaults: {}, encryptionAvailable: true }) });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await waitFor(() => expect(screen.getByTestId("agent-scope")).toHaveTextContent("Scope: Payments."));
    expect(screen.getByTestId("agent-scope")).toHaveTextContent("open as unsaved tabs");
    const none = await screen.findByTestId("agent-no-model");
    expect(within(none).getByRole("link", { name: "Settings" })).toBeInTheDocument();
    expect(screen.queryByLabelText("Message to the agent")).toBeNull();
  });

  it("picks model and effort in the composer and starts the conversation with them", async () => {
    const api = base({ [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([], "done")) });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    const effort = await screen.findByRole("combobox", { name: "Effort" });
    fireEvent.keyDown(effort, { key: "ArrowDown" });
    fireEvent.click(screen.getByRole("option", { name: "High" }));
    await ask();
    expect(await screen.findByText("I can do that.")).toBeInTheDocument();
    const create = api.calls.find((c) => c.method === "POST" && c.path.endsWith("/agent/conversations"));
    expect(create?.body).toEqual({ providerId: PID, model: "claude-x", effort: "high" });
    expect(api.calls.find((c) => c.path.endsWith("/messages"))?.body).toEqual({ text: "Make transfers time out" });
  });

  it("shows pending actions in plain words and runs nothing before a decision", async () => {
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([action(A1)], "approval_required")),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    const card = await screen.findByTestId("approval-card");
    expect(card).toHaveTextContent("Turn the scenario Provider timeout on for everyone for 15 minutes");
    expect(screen.getByRole("button", { name: "Allow" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Deny" })).toBeEnabled();
    expect(screen.queryByTestId("action-status-done")).toBeNull();
    expect(api.calls.some((c) => c.path.includes("/decision"))).toBe(false);
    // The composer is blocked until the request is decided.
    expect(screen.getByLabelText("Message to the agent")).toBeDisabled();
  });

  it("Allow sends allow:true, shows done only from the server reply, and refreshes the affected data", async () => {
    let release: (r: Response) => void = () => undefined;
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([action(A1)], "approval_required")),
      [`POST /agent/actions/${A1}/decision`]: () => new Response(null),
    });
    const impl = api.impl;
    vi.stubGlobal("fetch", vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
      if (String(input).endsWith(`/agent/actions/${A1}/decision`)) {
        api.calls.push({ method: "POST", path: String(input), body: JSON.parse(String(init?.body)) });
        return new Promise<Response>((resolve) => (release = resolve));
      }
      return impl(input, init);
    }));
    const { queryClient } = renderWith(<AgentPanel mockId={MOCK} />);
    const invalidate = vi.spyOn(queryClient, "invalidateQueries");
    await ask();
    fireEvent.click(await screen.findByRole("button", { name: "Allow" }));
    await waitFor(() => expect(api.calls.find((c) => c.path.endsWith(`/agent/actions/${A1}/decision`))?.body).toEqual({ allow: true }));
    // Request in flight: nothing is shown as done.
    expect(screen.queryByTestId("action-status-done")).toBeNull();
    expect(screen.getByRole("button", { name: "Allow" })).toBeDisabled();

    release(jsonResponse({
      ...turn([action(A1, { status: "done", result: "Fault is on" })], "done"),
      messages: [{ seq: 3, role: "action", text: "Switched the timeout fault on", at: "2026-01-01T00:00:02Z" }],
    }));
    expect(await screen.findByTestId("action-status-done")).toHaveTextContent("Fault is on");
    const keys = invalidate.mock.calls.map((c) => JSON.stringify((c[0] as { queryKey: unknown }).queryKey));
    expect(keys).toContain(JSON.stringify(["v2"]));
  });

  it("Deny sends allow:false and does not refresh anything as if it had run", async () => {
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([action(A1)], "approval_required")),
      [`POST /agent/actions/${A1}/decision`]: () =>
        jsonResponse({ ...turn([action(A1, { status: "denied" })], "done"), messages: [{ seq: 3, role: "assistant", text: "Understood.", at: "2026-01-01T00:00:02Z" }] }),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    const { queryClient } = renderWith(<AgentPanel mockId={MOCK} />);
    const invalidate = vi.spyOn(queryClient, "invalidateQueries");
    await ask();
    invalidate.mockClear();
    fireEvent.click(await screen.findByRole("button", { name: "Deny" }));
    expect(await screen.findByTestId("action-status-denied")).toHaveTextContent("Nothing was run");
    expect(api.calls.find((c) => c.path.includes("/decision"))?.body).toEqual({ allow: false });
    expect(invalidate).not.toHaveBeenCalled();
  });

  it("One by one decides each action separately", async () => {
    const first = action(A1, { summary: "Reset the data of the session t1" , tool: "reset_session" });
    const second = action(A2, { summary: "Send GET /items to this mock in the session preview-agent", tool: "send_test_call" });
    let step = 0;
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([first, second], "approval_required")),
      [`POST /agent/actions/${A1}/decision`]: () => {
        step = 1;
        return jsonResponse(turn([{ ...first, status: "done" }, second], "approval_required"));
      },
      [`POST /agent/actions/${A2}/decision`]: () => jsonResponse(turn([{ ...first, status: "done" }, { ...second, status: "denied" }], "done")),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    await screen.findByTestId("approval-card");
    fireEvent.click(screen.getByRole("button", { name: "One by one" }));
    expect(api.calls.some((c) => c.path.includes("/decision"))).toBe(false);
    fireEvent.click(screen.getByRole("button", { name: /^Allow: Reset the data/ }));
    await waitFor(() => expect(step).toBe(1));
    fireEvent.click(await screen.findByRole("button", { name: /^Deny: Send GET \/items/ }));
    await waitFor(() => expect(screen.getByTestId(`action-${A2}`)).toHaveTextContent("Denied"));
    const decisions = api.calls.filter((c) => c.path.includes("/decision"));
    expect(decisions.map((c) => [c.path.split("/").at(-2), c.body])).toEqual([[A1, { allow: true }], [A2, { allow: false }]]);
  });

  it("opens a proposal as unsaved tabs marked as the agent's, shows its problems, and saves nothing", async () => {
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([], "done", { proposals: [PROPOSAL] })),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask("add a ping endpoint");
    const card = await screen.findByTestId("proposal-card");
    expect(card).toHaveTextContent("The agent proposed 2 items. Nothing is saved.");
    expect(card).toHaveTextContent("GET /ping");
    expect(card).toHaveTextContent("Add at least one effect.");
    await waitFor(() => expect(screen.getByTestId("tabs")).toHaveTextContent("endpoint*(new)|scenario*(new)"));
    expect(api.calls.some((c) => c.method === "POST" && c.path.includes("/items/"))).toBe(false);
    expect(api.calls.some((c) => c.method === "PUT")).toBe(false);
  });

  it("opens the same proposal only once but offers Open as tabs again", async () => {
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([], "done", { proposals: [PROPOSAL] })),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    await waitFor(() => expect(screen.getByTestId("tabs")).toHaveTextContent("endpoint*(new)|scenario*(new)"));
    fireEvent.click(screen.getByRole("button", { name: "Open as tabs" }));
    await waitFor(() => expect(screen.getByTestId("tabs").textContent!.split("|")).toHaveLength(4));
  });

  it("with no mock open, starts an unscoped conversation and can only open endpoint tabs", async () => {
    const unscoped = { ...conversation, mockId: null };
    const api = base({
      "POST /agent/conversations": () => jsonResponse(unscoped, 201),
      [`POST /agent/conversations/${CID}/messages`]: () =>
        jsonResponse(turn([], "done", { conversation: unscoped, proposals: [{ ...PROPOSAL, baseRevision: 0, items: [PROPOSAL.items[0]] }] })),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel />);
    await waitFor(() => expect(screen.getByTestId("agent-scope")).toHaveTextContent("No mock open."));
    expect(screen.getByTestId("agent-scope")).toHaveTextContent("drafts a mock as unsaved tabs");
    await ask("a ping endpoint");
    await waitFor(() => expect(screen.getByTestId("tabs")).toHaveTextContent("endpoint*(new)"));
    expect(api.calls.find((c) => c.method === "POST" && c.path.endsWith("/agent/conversations"))).toBeDefined();
    expect(api.calls.some((c) => c.path.includes("/mocks/") && c.path.includes("/agent/"))).toBe(false);
  });

  it("says an expired action expired and never offers to run it", async () => {
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([action(A1)], "approval_required")),
      [`POST /agent/actions/${A1}/decision`]: () => errorBody("APPROVAL_EXPIRED", "This request expired after 10 minutes. Ask the agent again.", 409),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    fireEvent.click(await screen.findByRole("button", { name: "Allow" }));
    expect(await screen.findByTestId("action-status-expired")).toHaveTextContent("Expired after 10 minutes");
    expect(screen.getByRole("alert")).toHaveTextContent("expired after 10 minutes");
    expect(screen.queryByRole("button", { name: "Allow" })).toBeNull();
    expect(screen.getByLabelText("Message to the agent")).toBeEnabled();
  });

  it("shows a limit notice plainly", async () => {
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () =>
        jsonResponse(turn([], "limit", { notice: "I stopped because this turn used all its steps." })),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    expect(await screen.findByTestId("agent-notice")).toHaveTextContent("I stopped because this turn used all its steps.");
  });

  it("shows a provider error as a sentence", async () => {
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => errorBody("PROVIDER_UNAVAILABLE", "The model provider could not be reached.", 502),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    expect(await screen.findByRole("alert")).toHaveTextContent("The model provider could not be reached.");
  });

  it("after a first-call 502 keeps the message in the composer and the retry sends it once", async () => {
    let attempt = 0;
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () =>
        ++attempt === 1
          ? errorBody("AI_PROVIDER_RATE_LIMITED", "The provider is limiting requests. Wait a moment and try again.", 502)
          : jsonResponse(turn([], "done")),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    expect(await screen.findByRole("alert")).toHaveTextContent("Wait a moment and try again.");
    const box = screen.getByLabelText("Message to the agent");
    expect(box).toHaveValue("Make transfers time out");
    expect(box).toBeEnabled();
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    expect(await screen.findByText("I can do that.")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).toBeNull();
    expect(box).toHaveValue("");
    const sends = api.calls.filter((c) => c.path.endsWith("/messages"));
    expect(sends.map((c) => c.body)).toEqual([{ text: "Make transfers time out" }, { text: "Make transfers time out" }]);
    expect(api.calls.filter((c) => c.method === "POST" && c.path.endsWith("/agent/conversations"))).toHaveLength(1);
  });

  it("after an approved action, shows it as done from the reply and the provider_error notice, and lets the user continue", async () => {
    const notice = "The model stopped after work was recorded. Send a message to continue.";
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([action(A1)], "approval_required")),
      [`POST /agent/actions/${A1}/decision`]: () =>
        jsonResponse(turn([action(A1, { status: "done", result: "The scenario Provider timeout is on for everyone." })], "provider_error", { notice })),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    const { queryClient } = renderWith(<AgentPanel mockId={MOCK} />);
    const invalidate = vi.spyOn(queryClient, "invalidateQueries");
    await ask();
    fireEvent.click(await screen.findByRole("button", { name: "Allow" }));
    expect(await screen.findByTestId("action-status-done")).toHaveTextContent("The scenario Provider timeout is on for everyone.");
    const shown = screen.getByTestId("agent-notice");
    expect(shown).toHaveTextContent(notice);
    expect(shown).toHaveAttribute("data-stopped", "provider_error");
    expect(screen.queryByRole("alert")).toBeNull();
    expect(screen.queryByRole("button", { name: "Allow" })).toBeNull();
    expect(screen.getByLabelText("Message to the agent")).toBeEnabled();
    expect(invalidate.mock.calls.map((c) => JSON.stringify((c[0] as { queryKey: unknown }).queryKey))).toContain(JSON.stringify(["v2"]));
  });

  it("a busy conversation says so and reloads what the server has", async () => {
    let reads = 0;
    const api = base({
      [`POST /mocks/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([action(A1)], "approval_required")),
      [`POST /agent/actions/${A1}/decision`]: () =>
        errorBody("CONVERSATION_BUSY", "The agent is still working on this conversation. Wait for it to finish, then try again.", 409),
      [`GET /mocks/${MOCK}/agent/conversations/${CID}`]: () => {
        reads++;
        return jsonResponse({ ...turn([action(A1, { status: "done", result: "Ran elsewhere" })], "done"), stopped: undefined });
      },
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    fireEvent.click(await screen.findByRole("button", { name: "Allow" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("still working on this conversation");
    await waitFor(() => expect(reads).toBeGreaterThan(0));
    expect(await screen.findByTestId("action-status-done")).toHaveTextContent("Ran elsewhere");
  });
});
