import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AiSettings } from "@/features/settings/AiSettings";

function renderWith(ui: React.ReactElement) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchInterval: false }, mutations: { retry: false } },
  });
  return render(<QueryClientProvider client={queryClient}>{ui}</QueryClientProvider>);
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

const VIEW = {
  baseUrl: "https://provider.example/v1",
  model: null,
  apiKeySet: true,
  consentGiven: false,
  encryptionAvailable: true,
  ready: false,
};

afterEach(() => vi.unstubAllGlobals());

describe("AiSettings", () => {
  it("is disabled with an explanation when no master key is configured", async () => {
    vi.stubGlobal("fetch", vi.fn(() => Promise.resolve(jsonResponse({ ...VIEW, encryptionAvailable: false }))));
    renderWith(<AiSettings />);
    expect(await screen.findByRole("alert")).toHaveTextContent("MOCKRIFT_SECRET_KEY");
    expect(screen.getByLabelText("Base URL")).toBeDisabled();
    expect(screen.getByLabelText("API key")).toBeDisabled();
  });

  it("sends the API key only when typed and clears the field afterwards", async () => {
    const bodies: Array<Record<string, unknown>> = [];
    const fetchMock = vi.fn((_input: RequestInfo | URL, init?: RequestInit) => {
      if (init?.method === "PUT") {
        bodies.push(JSON.parse(String(init.body)));
        return Promise.resolve(jsonResponse(VIEW));
      }
      return Promise.resolve(jsonResponse(VIEW));
    });
    vi.stubGlobal("fetch", fetchMock);
    renderWith(<AiSettings />);
    await waitFor(() => expect(screen.getByLabelText("Base URL")).toHaveValue("https://provider.example/v1"));
    expect(screen.getByLabelText("API key")).toHaveValue("");
    expect(screen.getByLabelText("API key")).toHaveAttribute("placeholder", "Saved — leave blank to keep");

    fireEvent.change(screen.getByLabelText("Model"), { target: { value: "m1" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(bodies).toHaveLength(1));
    expect(bodies[0]).toEqual({ baseUrl: "https://provider.example/v1", model: "m1", consent: false });

    fireEvent.change(screen.getByLabelText("API key"), { target: { value: "secret-value" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(bodies).toHaveLength(2));
    expect(bodies[1]).toMatchObject({ apiKey: "secret-value" });
    await waitFor(() => expect(screen.getByLabelText("API key")).toHaveValue(""));
  });

  it("loads models into the datalist and reports the count", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL) =>
        Promise.resolve(String(input).endsWith("/models") ? jsonResponse({ models: ["a", "b"] }) : jsonResponse(VIEW)),
      ),
    );
    renderWith(<AiSettings />);
    await waitFor(() => expect(screen.getByLabelText("Base URL")).toHaveValue("https://provider.example/v1"));
    fireEvent.click(screen.getByRole("button", { name: "Load models" }));
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("Connected: 2 models"));
    expect(screen.getByTestId("ai-models").querySelectorAll("option")).toHaveLength(2);
  });

  it("shows the server error code and message", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((_input: RequestInfo | URL, init?: RequestInit) =>
        Promise.resolve(
          init?.method === "PUT"
            ? jsonResponse(
                { error: { code: "AI_BASE_URL_INVALID", message: "baseUrl must use http or https", requestId: "r", details: [] } },
                400,
              )
            : jsonResponse(VIEW),
        ),
      ),
    );
    renderWith(<AiSettings />);
    await waitFor(() => expect(screen.getByLabelText("Base URL")).toHaveValue("https://provider.example/v1"));
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("AI_BASE_URL_INVALID: baseUrl must use http or https");
  });
});
