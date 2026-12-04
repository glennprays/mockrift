import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { AgentPanel } from "@/features/agent/AgentPanel";
import { errorBody, jsonResponse, renderWith, stubApi, type Call } from "./ai-test-utils";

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
  id, tool: "set_fault", summary: "Switch the timeout fault on", arguments: {}, before: null, after: null,
  status: "pending", result: null, expiresAt: "2026-01-01T00:10:00Z", ...over,
});
const turn = (pending: unknown[], stopped: string, extra: Record<string, unknown> = {}) => ({
  conversation,
  messages: [
    { seq: 1, role: "user", text: "Make transfers time out", at: "2026-01-01T00:00:00Z" },
    { seq: 2, role: "assistant", text: "I can do that.", at: "2026-01-01T00:00:01Z" },
  ],
  pending,
  stopped,
  ...extra,
});

function base(extra: Record<string, (c: Call) => Response> = {}) {
  return stubApi({
    [`GET /sandboxes/${MOCK}`]: () => jsonResponse({ id: MOCK, name: "Payments", slug: "payments", status: "ACTIVE", liveRevision: 1, draftRevision: null }),
    "GET /ai/config": () => jsonResponse(CONFIG),
    "GET /ai/models": () => jsonResponse(MODELS),
    [`POST /sandboxes/${MOCK}/agent/conversations`]: () => jsonResponse(conversation, 201),
    ...extra,
  });
}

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
    expect(screen.getByTestId("agent-scope")).toHaveTextContent("Asks before it edits the draft");
    const none = await screen.findByTestId("agent-no-model");
    expect(within(none).getByRole("link", { name: "Settings" })).toBeInTheDocument();
    expect(screen.queryByLabelText("Message to the agent")).toBeNull();
  });

  it("picks model and effort in the composer and starts the conversation with them", async () => {
    const api = base({ [`POST /sandboxes/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([], "done")) });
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
      [`POST /sandboxes/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([action(A1)], "approval_required")),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    const card = await screen.findByTestId("approval-card");
    expect(card).toHaveTextContent("Switch the timeout fault on");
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
      [`POST /sandboxes/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([action(A1)], "approval_required")),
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
    for (const k of [["revisions", MOCK], ["sandbox", MOCK], ["sandboxes"], ["faults"], ["active-run", MOCK], ["traffic"]]) {
      expect(keys).toContain(JSON.stringify(k));
    }
  });

  it("Deny sends allow:false and does not refresh anything as if it had run", async () => {
    const api = base({
      [`POST /sandboxes/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([action(A1)], "approval_required")),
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

  it("One by one decides each action separately and shows the before/after of a draft edit", async () => {
    const edit = action(A1, {
      tool: "edit_draft",
      summary: "Change the status of POST /transfers from 202 to 500",
      before: { "POST /transfers": { status: 202 } },
      after: { "POST /transfers": { status: 500 } },
    });
    const second = action(A2, { summary: "Publish the draft" , tool: "publish_draft" });
    let step = 0;
    const api = base({
      [`POST /sandboxes/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([edit, second], "approval_required")),
      [`POST /agent/actions/${A1}/decision`]: () => {
        step = 1;
        return jsonResponse(turn([action(A1, { ...edit, status: "done" }), second], "approval_required"));
      },
      [`POST /agent/actions/${A2}/decision`]: () => jsonResponse(turn([action(A1, { ...edit, status: "done" }), action(A2, { status: "denied" })], "done")),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    const diff = await screen.findByTestId("before-after");
    expect(within(diff).getByLabelText("Before: POST /transfers")).toHaveTextContent('"status": 202');
    expect(within(diff).getByLabelText("After: POST /transfers")).toHaveTextContent('"status": 500');

    fireEvent.click(screen.getByRole("button", { name: "One by one" }));
    expect(api.calls.some((c) => c.path.includes("/decision"))).toBe(false);
    fireEvent.click(screen.getByRole("button", { name: /^Allow: Change the status/ }));
    await waitFor(() => expect(step).toBe(1));
    const rest = await screen.findByRole("button", { name: /^Deny: Publish the draft/ });
    fireEvent.click(rest);
    await waitFor(() => expect(screen.getByTestId(`action-${A2}`)).toHaveTextContent("Denied"));
    const decisions = api.calls.filter((c) => c.path.includes("/decision"));
    expect(decisions.map((c) => [c.path.split("/").at(-2), c.body])).toEqual([[A1, { allow: true }], [A2, { allow: false }]]);
  });

  it("says an expired action expired and never offers to run it", async () => {
    const api = base({
      [`POST /sandboxes/${MOCK}/agent/conversations/${CID}/messages`]: () => jsonResponse(turn([action(A1)], "approval_required")),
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
      [`POST /sandboxes/${MOCK}/agent/conversations/${CID}/messages`]: () =>
        jsonResponse(turn([], "limit", { notice: "I stopped because this turn used all its steps." })),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    expect(await screen.findByTestId("agent-notice")).toHaveTextContent("I stopped because this turn used all its steps.");
  });

  it("shows a provider error as a sentence", async () => {
    const api = base({
      [`POST /sandboxes/${MOCK}/agent/conversations/${CID}/messages`]: () => errorBody("PROVIDER_UNAVAILABLE", "The model provider could not be reached.", 502),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPanel mockId={MOCK} />);
    await ask();
    expect(await screen.findByRole("alert")).toHaveTextContent("The model provider could not be reached.");
  });
});
