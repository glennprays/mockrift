import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AiDraftPanel } from "@/features/revision-editor/AiDraftPanel";
import type { Definition } from "@/lib/api";

vi.mock("@tanstack/react-router", () => ({
  Link: (props: Record<string, unknown>) => (
    <a href="/settings">{props.children as React.ReactNode}</a>
  ),
}));

function renderWith(ui: React.ReactElement) {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false, refetchInterval: false },
      mutations: { retry: false },
    },
  });
  return render(<QueryClientProvider client={queryClient}>{ui}</QueryClientProvider>);
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

const READY = {
  baseUrl: "https://provider.example/v1",
  model: "m1",
  apiKeySet: true,
  consentGiven: true,
  encryptionAvailable: true,
  ready: true,
};

const CURRENT: Definition = { schemaVersion: "0.3", name: "x", endpoints: [] };
const PROPOSED = {
  schemaVersion: "0.3",
  name: "x",
  endpoints: [{ method: "POST", path: "/transfers", response: { status: 202 } }],
};

function proposal(over: Record<string, unknown> = {}) {
  return {
    definition: PROPOSED,
    assumptions: ["webhook url guessed"],
    warnings: ["no auth modelled"],
    errors: [],
    valid: true,
    model: "m1",
    attempts: 1,
    ...over,
  };
}

function stub(settings: unknown, draft: () => Response) {
  const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) =>
    Promise.resolve(
      String(input).endsWith("/ai/drafts") && init?.method === "POST"
        ? draft()
        : jsonResponse(settings),
    ),
  );
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

afterEach(() => vi.unstubAllGlobals());

describe("AiDraftPanel", () => {
  it("points to Settings and offers no prompt box when the provider is not ready", async () => {
    stub({ ...READY, ready: false }, () => jsonResponse({}));
    renderWith(
      <AiDraftPanel current={CURRENT} disabled={false} onApply={vi.fn()} onClose={vi.fn()} />,
    );
    expect(await screen.findByText("Configure an AI provider first.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Open Settings" })).toBeInTheDocument();
    expect(screen.queryByLabelText("Describe the API to mock")).toBeNull();
  });

  it("generates, shows the review and applies the proposal definition", async () => {
    const fetchMock = stub(READY, () => jsonResponse(proposal()));
    const onApply = vi.fn();
    renderWith(
      <AiDraftPanel current={CURRENT} disabled={false} onApply={onApply} onClose={vi.fn()} />,
    );
    const box = await screen.findByLabelText("Describe the API to mock");
    expect(screen.getByText("Sent to provider.example using m1.")).toBeInTheDocument();
    fireEvent.change(box, { target: { value: "payments api" } });
    fireEvent.click(screen.getByRole("button", { name: "Generate" }));

    const review = await screen.findByTestId("ai-proposal");
    expect(review).toHaveTextContent("Added");
    expect(review).toHaveTextContent("POST /transfers");
    expect(review).toHaveTextContent("webhook url guessed");
    expect(review).toHaveTextContent("no auth modelled");
    const post = fetchMock.mock.calls.find(([, init]) => init?.method === "POST");
    expect(JSON.parse(String(post?.[1]?.body))).toEqual({ prompt: "payments api" });

    fireEvent.click(screen.getByRole("button", { name: "Apply to draft" }));
    expect(onApply).toHaveBeenCalledWith(PROPOSED);
  });

  it("lists validation errors and labels the apply button accordingly", async () => {
    stub(READY, () =>
      jsonResponse(
        proposal({
          valid: false,
          errors: [{ pointer: "/endpoints/0", code: "SCHEMA_VIOLATION", message: "bad" }],
        }),
      ),
    );
    renderWith(
      <AiDraftPanel current={CURRENT} disabled={false} onApply={vi.fn()} onClose={vi.fn()} />,
    );
    fireEvent.change(await screen.findByLabelText("Describe the API to mock"), {
      target: { value: "x" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Generate" }));
    const review = await screen.findByTestId("ai-proposal");
    expect(review).toHaveTextContent("/endpoints/0 SCHEMA_VIOLATION bad");
    expect(
      screen.getByRole("button", { name: "Apply anyway (1 validation errors)" }),
    ).toBeInTheDocument();
  });

  it("shows the provider failure and keeps the prompt for a retry", async () => {
    stub(READY, () =>
      jsonResponse(
        {
          error: {
            code: "AI_PROVIDER_TIMEOUT",
            message: "the provider did not answer in time",
            requestId: "r",
            details: [],
          },
        },
        502,
      ),
    );
    renderWith(
      <AiDraftPanel current={CURRENT} disabled={false} onApply={vi.fn()} onClose={vi.fn()} />,
    );
    const box = await screen.findByLabelText("Describe the API to mock");
    fireEvent.change(box, { target: { value: "keep me" } });
    fireEvent.click(screen.getByRole("button", { name: "Generate" }));
    await waitFor(() =>
      expect(screen.getByRole("alert")).toHaveTextContent(
        "AI_PROVIDER_TIMEOUT: the provider did not answer in time",
      ),
    );
    expect(box).toHaveValue("keep me");
  });

  it("enrich mode posts the whole draft with the guidance to /ai/enrichments", async () => {
    const withEndpoint: Definition = {
      ...CURRENT,
      endpoints: [{ method: "GET", path: "/a", response: { status: 200 } }],
    };
    const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) =>
      Promise.resolve(
        String(input).endsWith("/ai/enrichments") && init?.method === "POST"
          ? jsonResponse(proposal())
          : jsonResponse(READY),
      ),
    );
    vi.stubGlobal("fetch", fetchMock);
    const onApply = vi.fn();
    renderWith(
      <AiDraftPanel
        current={withEndpoint}
        initialMode="enrich"
        disabled={false}
        onApply={onApply}
        onClose={vi.fn()}
      />,
    );
    expect(
      await screen.findByText(/The whole draft definition is sent to provider\.example using m1\./),
    ).toBeInTheDocument();
    const enrich = screen.getByRole("button", { name: "Enrich" });
    expect(enrich).toBeEnabled();
    fireEvent.change(screen.getByLabelText("Optional guidance"), {
      target: { value: "make it stateful" },
    });
    fireEvent.click(enrich);
    await screen.findByTestId("ai-proposal");
    const post = fetchMock.mock.calls.find(([, init]) => init?.method === "POST");
    expect(JSON.parse(String(post?.[1]?.body))).toEqual({
      definition: withEndpoint,
      instructions: "make it stateful",
    });
  });

  it("enrich mode is disabled with an explanation when the draft has no endpoints", async () => {
    stub(READY, () => jsonResponse(proposal()));
    renderWith(
      <AiDraftPanel
        current={CURRENT}
        initialMode="enrich"
        disabled={false}
        onApply={vi.fn()}
        onClose={vi.fn()}
      />,
    );
    expect(await screen.findByText("The draft has no endpoints to enrich.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Enrich" })).toBeDisabled();
  });

  it("chat mode posts the question to /ai/chat and shows the answer without a proposal", async () => {
    const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) =>
      Promise.resolve(
        String(input).endsWith("/ai/chat") && init?.method === "POST"
          ? jsonResponse({ answer: "Hello from the model", model: "m1" })
          : jsonResponse(READY),
      ),
    );
    vi.stubGlobal("fetch", fetchMock);
    renderWith(
      <AiDraftPanel current={CURRENT} disabled={false} onApply={vi.fn()} onClose={vi.fn()} />,
    );
    fireEvent.click(await screen.findByLabelText("Ask a question"));
    fireEvent.change(screen.getByLabelText("Ask about this API or Mockrift"), {
      target: { value: "hi" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Ask" }));
    expect(await screen.findByTestId("ai-chat-answer")).toHaveTextContent("Hello from the model");
    expect(screen.queryByTestId("ai-proposal")).toBeNull();
    const post = fetchMock.mock.calls.find(([, init]) => init?.method === "POST");
    expect(String(post?.[0])).toMatch(/\/api\/v1\/ai\/chat$/);
    expect(JSON.parse(String(post?.[1]?.body))).toEqual({ prompt: "hi", definition: CURRENT });
  });
});
