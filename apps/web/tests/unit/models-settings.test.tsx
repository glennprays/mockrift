import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { ModelsSettings } from "@/features/settings/ModelsSettings";
import { SettingsPage } from "@/features/settings/SettingsPage";
import { errorBody, jsonResponse, renderWith, stubApi } from "./ai-test-utils";

vi.mock("@/shell/auth", () => ({ useAuth: () => ({ refresh: vi.fn(), session: { displayName: "Ada" } }) }));

const SECRET = "sk-super-secret-value-9999";
const P1 = "11111111-1111-4111-8111-111111111111";

const provider = (over: Record<string, unknown> = {}) => ({
  id: P1,
  type: "openai",
  name: "OpenAI",
  baseUrl: null,
  keyLast4: "1234",
  status: "connected",
  statusMessage: null,
  createdAt: "2026-01-01T00:00:00Z",
  ...over,
});
const config = (providers: unknown[], defaults: Record<string, unknown> = {}, encryptionAvailable = true) => ({
  providers,
  defaults,
  encryptionAvailable,
});
const MODELS = {
  items: [
    { providerId: P1, providerName: "OpenAI", id: "gpt-a", supportsEffort: true },
    { providerId: P1, providerName: "OpenAI", id: "gpt-b", supportsEffort: false },
  ],
};

describe("Models settings", () => {
  it("says so when no provider is connected and offers to add one", async () => {
    const api = stubApi({ "GET /ai/config": () => jsonResponse(config([])) });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<ModelsSettings />);
    expect(await screen.findByTestId("no-providers")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Add provider" })).toBeEnabled();
  });

  it("adds an openai-compatible provider with a base URL and never renders the key afterwards", async () => {
    let providers: unknown[] = [];
    const api = stubApi({
      "GET /ai/config": () => jsonResponse(config(providers)),
      "GET /ai/models": () => jsonResponse({ items: [] }),
      "POST /ai/providers": (c) => {
        providers = [provider({ type: "openai-compatible", name: "Lab", baseUrl: "https://models.example/v1", keyLast4: "9999" })];
        expect(c.body).toEqual({ type: "openai-compatible", name: "Lab", apiKey: SECRET, baseUrl: "https://models.example/v1" });
        return jsonResponse(providers[0], 201);
      },
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<ModelsSettings />);
    fireEvent.click(await screen.findByRole("button", { name: "Add provider" }));
    expect(screen.queryByLabelText("Base URL")).toBeNull();
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Provider" }), { key: "ArrowDown" });
    fireEvent.click(screen.getByRole("option", { name: /OpenAI-compatible/ }));
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Lab" } });
    fireEvent.change(screen.getByLabelText("Base URL"), { target: { value: "https://models.example/v1" } });
    fireEvent.change(screen.getByLabelText("API key"), { target: { value: SECRET } });
    fireEvent.click(screen.getByRole("button", { name: "Connect" }));

    const row = await screen.findByTestId(`provider-${P1}`);
    expect(row).toHaveTextContent("Lab");
    expect(row).toHaveTextContent("Key ending 9999");
    expect(row).toHaveTextContent("https://models.example/v1");
    expect(document.body.innerHTML).not.toContain(SECRET);
    expect(screen.queryByLabelText("API key")).toBeNull();
  });

  it("stores nothing and shows the server's sentence when validation fails", async () => {
    const api = stubApi({
      "GET /ai/config": () => jsonResponse(config([])),
      "POST /ai/providers": () => errorBody("AI_PROVIDER_AUTH", "The provider refused this key.", 502),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<ModelsSettings />);
    fireEvent.click(await screen.findByRole("button", { name: "Add provider" }));
    fireEvent.change(screen.getByLabelText("API key"), { target: { value: SECRET } });
    fireEvent.click(screen.getByRole("button", { name: "Connect" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("The provider refused this key.");
    expect(screen.queryByTestId("no-providers")).toBeInTheDocument();
    expect(document.body.innerHTML).not.toMatch(/AI_PROVIDER_AUTH|MOCKRIFT_/);
  });

  it("replaces a key by sending only the new key, then hides it again", async () => {
    let last4 = "1234";
    const api = stubApi({
      "GET /ai/config": () => jsonResponse(config([provider({ keyLast4: last4 })], { providerId: P1, model: "gpt-b" })),
      "GET /ai/models": () => jsonResponse(MODELS),
      [`PUT /ai/providers/${P1}`]: (c) => {
        last4 = "9999";
        expect(c.body).toEqual({ apiKey: SECRET });
        return jsonResponse(provider({ keyLast4: "9999" }));
      },
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<ModelsSettings />);
    const row = await screen.findByTestId(`provider-${P1}`);
    expect(row).toHaveTextContent("Key ending 1234");
    fireEvent.click(within(row).getByRole("button", { name: "Replace key for OpenAI" }));
    expect(screen.getByLabelText("New API key")).toHaveValue("");
    fireEvent.change(screen.getByLabelText("New API key"), { target: { value: SECRET } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(screen.getByTestId(`provider-${P1}`)).toHaveTextContent("Key ending 9999"));
    expect(screen.queryByLabelText("New API key")).toBeNull();
    expect(document.body.innerHTML).not.toContain(SECRET);
  });

  it("removes a provider only after the confirmation", async () => {
    let providers = [provider()];
    const api = stubApi({
      "GET /ai/config": () => jsonResponse(config(providers)),
      "GET /ai/models": () => jsonResponse(MODELS),
      [`DELETE /ai/providers/${P1}`]: () => {
        providers = [];
        return new Response(null, { status: 204 });
      },
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<ModelsSettings />);
    fireEvent.click(await screen.findByRole("button", { name: "Remove OpenAI" }));
    expect(api.calls.some((c) => c.method === "DELETE")).toBe(false);
    fireEvent.click(screen.getByRole("button", { name: "Remove it" }));
    expect(await screen.findByTestId("no-providers")).toBeInTheDocument();
    expect(api.calls.filter((c) => c.method === "DELETE")).toHaveLength(1);
  });

  it("sets defaults from /ai/models and offers effort only for models that take it", async () => {
    let defaults: Record<string, unknown> = { providerId: P1, model: "gpt-b", effort: null };
    const api = stubApi({
      "GET /ai/config": () => jsonResponse(config([provider()], defaults)),
      "GET /ai/models": () => jsonResponse(MODELS),
      "PUT /ai/defaults": (c) => {
        defaults = c.body as Record<string, unknown>;
        return jsonResponse(defaults);
      },
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<ModelsSettings />);
    await screen.findByRole("combobox", { name: "Default model" });
    expect(screen.queryByRole("combobox", { name: "Default effort" })).toBeNull();

    const model = screen.getByRole("combobox", { name: "Default model" });
    await waitFor(() => expect(model).toBeEnabled());
    fireEvent.keyDown(model, { key: "ArrowDown" });
    fireEvent.click(screen.getByRole("option", { name: "gpt-a" }));
    await waitFor(() => expect(defaults).toEqual({ providerId: P1, model: "gpt-a", effort: null }));

    const effort = await screen.findByRole("combobox", { name: "Default effort" });
    fireEvent.keyDown(effort, { key: "ArrowDown" });
    fireEvent.click(screen.getByRole("option", { name: "High" }));
    await waitFor(() => expect(defaults).toEqual({ providerId: P1, model: "gpt-a", effort: "high" }));
  });

  it("explains missing server key storage without naming an environment variable", async () => {
    const api = stubApi({ "GET /ai/config": () => jsonResponse(config([], {}, false)) });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<ModelsSettings />);
    const notice = await screen.findByTestId("encryption-unavailable");
    expect(notice).toHaveTextContent("Ask whoever runs the server");
    expect(document.body.textContent).not.toMatch(/MOCKRIFT_|[A-Z]{3,}_[A-Z_]{3,}/);
    expect(screen.getByRole("button", { name: "Add provider" })).toBeDisabled();
  });
});

describe("Settings page", () => {
  it("keeps the fixed data notice, with no consent checkbox", async () => {
    const api = stubApi({
      "GET /ai/config": () => jsonResponse(config([])),
      "GET /ai/tool-settings": () => jsonResponse({ items: [] }),
      "GET /session/tokens": () => jsonResponse({ items: [] }),
    });
    vi.stubGlobal("fetch", vi.fn((u: RequestInfo | URL, i?: RequestInit) => api.impl(u, i)));
    renderWith(<SettingsPage />);
    expect(await screen.findByTestId("data-notice")).toHaveTextContent("Nothing from other mocks");
    expect(screen.getByRole("heading", { name: "What the agent may do" })).toBeInTheDocument();
    expect(screen.queryByRole("checkbox")).toBeNull();
  });
});
