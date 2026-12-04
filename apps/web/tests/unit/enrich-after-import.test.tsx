import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, describe, expect, it, vi } from "vitest";
import { RevisionEditor } from "@/features/revision-editor/RevisionEditor";

vi.mock("@tanstack/react-router", () => ({
  Link: (props: Record<string, unknown>) => <a href="/settings">{props.children as React.ReactNode}</a>,
}));

function jsonResponse(body: unknown, status = 200, extraHeaders: Record<string, string> = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", ...extraHeaders },
  });
}

const revision = (definition: unknown) => ({
  sandboxId: "sb-1", revision: 1, status: "DRAFT", schemaVersion: "0.3", checksum: "x", definition,
  publishedAt: null, updatedAt: "",
});

function stubServer(detectedFormat: string) {
  vi.stubGlobal(
    "fetch",
    vi.fn((input: string) => {
      if (input.endsWith("/ai/config")) {
        return Promise.resolve(
          jsonResponse({
            providers: [
              {
                id: "p1", type: "openai", name: "OpenAI", baseUrl: null, keyLast4: "abcd", status: "connected",
                statusMessage: null, createdAt: "2026-01-01T00:00:00Z",
              },
            ],
            defaults: { providerId: "p1", model: "m1", effort: null },
            encryptionAvailable: true,
          }),
        );
      }
      if (input.endsWith("/revisions")) return Promise.resolve(jsonResponse({ items: [revision({})], total: 1 }));
      if (input.endsWith("/import")) {
        return Promise.resolve(
          jsonResponse({ revision: revision({}), detectedFormat, warnings: [], errors: [] }, 200, { ETag: '"2"' }),
        );
      }
      if (input.endsWith("/revisions/1")) {
        return Promise.resolve(
          jsonResponse(revision({ schemaVersion: "0.3", name: "demo", endpoints: [] }), 200, { ETag: '"1"' }),
        );
      }
      return Promise.resolve(jsonResponse({}));
    }),
  );
}

async function importText() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={queryClient}>
      <RevisionEditor sandboxId="sb-1" />
    </QueryClientProvider>,
  );
  const open = await screen.findByRole("button", { name: "Import" });
  await waitFor(() => expect(open).toBeEnabled());
  fireEvent.click(open);
  fireEvent.click(screen.getByLabelText("Paste"));
  fireEvent.change(screen.getByLabelText("JSON or YAML"), { target: { value: "openapi: 3.0.0" } });
  const dialog = screen.getByTestId("import-dialog");
  fireEvent.click(Array.from(dialog.querySelectorAll("button")).find((b) => b.textContent === "Import")!);
}

afterEach(() => vi.unstubAllGlobals());

describe("Enrich with AI after import", () => {
  it("is offered after an OpenAPI import and opens the panel in enrich mode", async () => {
    stubServer("openapi");
    await importText();
    const button = await screen.findByTestId("enrich-after-import");
    fireEvent.click(button);
    expect(await screen.findByTestId("ai-draft-panel")).toBeInTheDocument();
    expect(await screen.findByLabelText("Enrich the current draft")).toBeChecked();
    expect(screen.queryByTestId("import-dialog")).toBeNull();
  });

  it("is not offered after a Mockrift import", async () => {
    stubServer("mockrift");
    await importText();
    await screen.findByText("Imported mockrift document.");
    expect(screen.queryByTestId("enrich-after-import")).toBeNull();
  });
});
