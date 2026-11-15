import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { describe, expect, it, vi } from "vitest";
import { RevisionEditor } from "@/features/revision-editor/RevisionEditor";

function renderEditor(sandboxId = "sb-1") {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  const utils = render(
    <QueryClientProvider client={queryClient}>
      <RevisionEditor sandboxId={sandboxId} />
    </QueryClientProvider>,
  );
  return { ...utils, rerenderEditor: (nextId: string) =>
    utils.rerender(
      <QueryClientProvider client={queryClient}>
        <RevisionEditor sandboxId={nextId} />
      </QueryClientProvider>,
    ) };
}

function jsonResponse(body: unknown, status = 200, extraHeaders: Record<string, string> = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", ...extraHeaders },
  });
}

function revisionList(sandboxId: string, status: "DRAFT" | "PUBLISHED" = "DRAFT") {
  return {
    items: [{ sandboxId, revision: 1, status, schemaVersion: "0.2", checksum: "x", definition: {}, publishedAt: status === "PUBLISHED" ? "" : null, updatedAt: "" }],
    total: 1,
  };
}

function revisionBody(sandboxId: string, name: string) {
  return {
    sandboxId,
    revision: 1,
    status: "DRAFT",
    schemaVersion: "0.2",
    checksum: "x",
    definition: { schemaVersion: "0.2", name, endpoints: [] },
    publishedAt: null,
    updatedAt: "",
  };
}

describe("RevisionEditor", () => {
  it("renders the no-open-draft state when only published revisions exist", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        if (input.endsWith("/revisions")) {
          return Promise.resolve(
            jsonResponse({
              items: [
                { sandboxId: "sb-1", revision: 1, status: "PUBLISHED", schemaVersion: "0.2", checksum: "x", definition: {}, publishedAt: "", updatedAt: "" },
              ],
              total: 1,
            }),
          );
        }
        return Promise.resolve(jsonResponse({}));
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("no-open-draft")).toBeInTheDocument());
    expect(screen.getByText(/Latest published revision is 1/)).toBeInTheDocument();
  });

  it("anchors server validation errors on the failing endpoint field", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        if (input.endsWith("/revisions")) {
          return Promise.resolve(
            jsonResponse({
              items: [
                { sandboxId: "sb-1", revision: 2, status: "DRAFT", schemaVersion: "0.2", checksum: "x", definition: {}, publishedAt: null, updatedAt: "" },
                { sandboxId: "sb-1", revision: 1, status: "PUBLISHED", schemaVersion: "0.2", checksum: "x", definition: {}, publishedAt: "", updatedAt: "" },
              ],
              total: 2,
            }),
          );
        }
        if (input.endsWith("/revisions/2")) {
          return Promise.resolve(
            jsonResponse({
              sandboxId: "sb-1", revision: 2, status: "DRAFT", schemaVersion: "0.2", checksum: "x",
              definition: {
                schemaVersion: "0.2",
                name: "demo",
                endpoints: [{ method: "POST", path: "/t", response: { status: 200, delayMs: 999999 } }],
              },
              publishedAt: null, updatedAt: "",
            }),
          );
        }
        if (input.endsWith("/validate")) {
          return Promise.resolve(
            jsonResponse({
              valid: false,
              errors: [
                { pointer: "/endpoints/0/response/delayMs", code: "DELAY_OUT_OF_RANGE", message: "delayMs must be between 0 and 60000" },
              ],
              warnings: [],
            }),
          );
        }
        return Promise.resolve(jsonResponse({}));
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());

    screen.getByRole("button", { name: "Validate" }).click();
    await waitFor(() => expect(screen.getByTestId("validation-errors")).toBeInTheDocument());
    const panel = screen.getByTestId("validation-errors");
    expect(panel).toHaveTextContent("DELAY_OUT_OF_RANGE");
    expect(panel).toHaveTextContent("/endpoints/0/response/delayMs");
    // the failing input is highlighted and its message is anchored to it
    const delayInput = screen.getByLabelText("Delay (ms)");
    expect(delayInput).toHaveAttribute("aria-invalid", "true");
    expect(delayInput).toHaveAccessibleDescription(/DELAY_OUT_OF_RANGE/);
  });

  it("shows publish errors with pointer details when publish is rejected with 422", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        if (input.endsWith("/revisions")) {
          return Promise.resolve(
            jsonResponse({
              items: [
                { sandboxId: "sb-1", revision: 2, status: "DRAFT", schemaVersion: "0.2", checksum: "x", definition: {}, publishedAt: null, updatedAt: "" },
              ],
              total: 1,
            }),
          );
        }
        if (input.endsWith("/revisions/2")) {
          return Promise.resolve(
            jsonResponse({
              sandboxId: "sb-1", revision: 2, status: "DRAFT", schemaVersion: "0.2", checksum: "x",
              definition: { schemaVersion: "0.2", name: "demo", endpoints: [] },
              publishedAt: null, updatedAt: "",
            }),
          );
        }
        if (input.endsWith("/publish")) {
          return Promise.resolve(
            jsonResponse({
              error: {
                code: "VALIDATION_ERROR",
                message: "definition failed validation",
                requestId: "r-9",
                details: [
                  { pointer: "/endpoints/0/path", code: "PATH_NOT_ABSOLUTE", message: "path must start with '/'" },
                ],
              },
            }, 422),
          );
        }
        return Promise.resolve(jsonResponse({}));
      }),
    );
    // silence the confirm dialog
    vi.stubGlobal("confirm", vi.fn(() => true));
    renderEditor();
    await waitFor(() => expect(screen.getByRole("button", { name: "Add endpoint" })).toBeInTheDocument());

    // add an endpoint then publish
    screen.getByRole("button", { name: "Add endpoint" }).click();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    screen.getByRole("button", { name: "Publish" }).click();

    await waitFor(() => expect(screen.getByTestId("validation-errors")).toBeInTheDocument());
    expect(screen.getByTestId("validation-errors")).toHaveTextContent("PATH_NOT_ABSOLUTE");
  });

  it("persists local edits before publishing", async () => {
    const calls: Array<{ input: string; method: string }> = [];
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string, init?: RequestInit) => {
        calls.push({ input, method: init?.method ?? "GET" });
        if (input.endsWith("/revisions")) {
          return Promise.resolve(
            jsonResponse({
              items: [{ sandboxId: "sb-1", revision: 2, status: "DRAFT", schemaVersion: "0.2", checksum: "x", definition: {}, publishedAt: null, updatedAt: "" }],
              total: 1,
            }),
          );
        }
        if (input.endsWith("/revisions/2")) {
          return Promise.resolve(
            jsonResponse({
              sandboxId: "sb-1", revision: 2, status: "DRAFT", schemaVersion: "0.2", checksum: "x",
              definition: { schemaVersion: "0.2", name: "demo", endpoints: [] },
              publishedAt: null, updatedAt: "",
            }, 200, { ETag: '"1"' }),
          );
        }
        if (input.endsWith("/drafts/2")) {
          return Promise.resolve(
            jsonResponse({
              sandboxId: "sb-1", revision: 2, status: "DRAFT", schemaVersion: "0.2", checksum: "y",
              definition: { schemaVersion: "0.2", name: "demo", endpoints: [{ method: "GET", path: "/", response: { status: 200 } }] },
              publishedAt: null, updatedAt: "",
            }, 200, { ETag: '"2"' }),
          );
        }
        if (input.endsWith("/publish")) {
          return Promise.resolve(jsonResponse({
            sandboxId: "sb-1", revision: 2, status: "PUBLISHED", schemaVersion: "0.2", checksum: "y",
            definition: { schemaVersion: "0.2", name: "demo", endpoints: [{ method: "GET", path: "/", response: { status: 200 } }] },
            publishedAt: "", updatedAt: "",
          }));
        }
        return Promise.resolve(jsonResponse({}));
      }),
    );
    vi.stubGlobal("confirm", vi.fn(() => true));
    renderEditor();
    await waitFor(() => expect(screen.getByRole("button", { name: "Add endpoint" })).toBeInTheDocument());
    screen.getByRole("button", { name: "Add endpoint" }).click();
    screen.getByRole("button", { name: "Publish" }).click();
    await waitFor(() => expect(screen.getByText("Revision published.")).toBeInTheDocument());

    const putIndex = calls.findIndex((c) => c.method === "PUT" && c.input.endsWith("/drafts/2"));
    const publishIndex = calls.findIndex((c) => c.method === "POST" && c.input.endsWith("/publish"));
    expect(putIndex).toBeGreaterThan(-1);
    expect(publishIndex).toBeGreaterThan(putIndex);
  });

  it("renders a visible error when publish fails with a network error", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        if (input.endsWith("/revisions")) {
          return Promise.resolve(jsonResponse(revisionList("sb-1")));
        }
        if (input.endsWith("/revisions/1")) {
          return Promise.resolve(jsonResponse(revisionBody("sb-1", "demo"), 200, { ETag: '"1"' }));
        }
        return Promise.reject(new TypeError("Failed to fetch"));
      }),
    );
    vi.stubGlobal("confirm", vi.fn(() => true));
    renderEditor();
    await waitFor(() => expect(screen.getByRole("button", { name: "Publish" })).toBeInTheDocument());
    screen.getByRole("button", { name: "Publish" }).click();
    await waitFor(() => expect(screen.getByTestId("mutation-error")).toBeInTheDocument());
    expect(screen.getByTestId("mutation-error")).toHaveTextContent(/network|fetch/i);
  });

  it("renders a visible error when the revisions list fails to load", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(() => Promise.reject(new TypeError("Failed to fetch"))),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByRole("alert")).toBeInTheDocument());
    expect(screen.getByRole("alert")).toHaveTextContent(/network|fetch/i);
  });

  it("renders a visible error when the draft fetch fails", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        if (input.endsWith("/revisions")) {
          return Promise.resolve(jsonResponse(revisionList("sb-1")));
        }
        return Promise.reject(new TypeError("Failed to fetch"));
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("draft-error")).toBeInTheDocument());
    expect(screen.getByTestId("draft-error")).toHaveTextContent(/network|fetch/i);
  });

  it("reloads editor state when navigating between sandboxes with the same revision number", async () => {
    const seen: string[] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        seen.push(input);
        if (input.endsWith("/revisions")) {
          const sandboxId = seen.length > 2 ? "sb-2" : "sb-1";
          return Promise.resolve(jsonResponse(revisionList(sandboxId)));
        }
        const m = input.match(/\/sandboxes\/(sb-\d+)\/revisions\/1$/);
        if (m) {
          return Promise.resolve(jsonResponse(revisionBody(m[1], `demo-${m[1]}`), 200, { ETag: '"9"' }));
        }
        return Promise.resolve(jsonResponse({}));
      }),
    );
    const { rerenderEditor } = renderEditor("sb-1");
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toHaveValue("demo-sb-1"));

    rerenderEditor("sb-2");
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toHaveValue("demo-sb-2"));
  });

  it("adds match entries through the add row and keeps value editable", async () => {
    const putBodies: unknown[] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string, init?: RequestInit) => {
        if (input.endsWith("/revisions")) {
          return jsonResponse(revisionList("sb-1"));
        }
        if (input.endsWith("/revisions/1")) {
          return jsonResponse(revisionBody("sb-1", "demo"), 200, { ETag: '"1"' });
        }
        if (input.endsWith("/drafts/1") && init?.method === "PUT") {
          putBodies.push(JSON.parse(init.body as string));
          return jsonResponse({
            ...revisionBody("sb-1", "demo"),
            definition: { schemaVersion: "0.2", name: "demo", endpoints: [] },
          }, 200, { ETag: '"2"' });
        }
        return jsonResponse({});
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByRole("button", { name: "Add endpoint" })).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "Add endpoint" }));
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    await waitFor(() => expect(screen.getByLabelText("Add Query match key")).toBeInTheDocument());

    fireEvent.change(screen.getByLabelText("Add Query match key"), { target: { value: "currency" } });
    fireEvent.click(screen.getByRole("button", { name: "Add Query match" }));
    await waitFor(() => expect(screen.getByLabelText("Query match value")).toBeInTheDocument());

    fireEvent.change(screen.getByLabelText("Query match value"), { target: { value: "IDR" } });

    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());
    expect(putBodies.length).toBeGreaterThan(0);
    const endpoints = (putBodies[0] as { endpoints: Array<{ match?: { query?: Record<string, string> } }> }).endpoints;
    expect(endpoints[0]?.match?.query).toEqual({ currency: "IDR" });
  });

  it("edits response headers and saves them on the endpoint", async () => {
    const putBodies: unknown[] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string, init?: RequestInit) => {
        if (input.endsWith("/revisions")) {
          return jsonResponse(revisionList("sb-1"));
        }
        if (input.endsWith("/revisions/1")) {
          return jsonResponse(revisionBody("sb-1", "demo"), 200, { ETag: '"1"' });
        }
        if (input.endsWith("/drafts/1") && init?.method === "PUT") {
          putBodies.push(JSON.parse(init.body as string));
          return jsonResponse(revisionBody("sb-1", "demo"), 200, { ETag: '"2"' });
        }
        return jsonResponse({});
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByRole("button", { name: "Add endpoint" })).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "Add endpoint" }));
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    await waitFor(() => expect(screen.getByLabelText("Add Response header key")).toBeInTheDocument());

    fireEvent.change(screen.getByLabelText("Add Response header key"), { target: { value: "X-Mock" } });
    fireEvent.click(screen.getByRole("button", { name: "Add Response header" }));
    await waitFor(() => expect(screen.getByLabelText("Response header value")).toBeInTheDocument());
    fireEvent.change(screen.getByLabelText("Response header value"), { target: { value: "1" } });

    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());
    expect(putBodies.length).toBeGreaterThan(0);
    const endpoints = (putBodies[0] as { endpoints: Array<{ response: { headers?: Record<string, string> } }> }).endpoints;
    expect(endpoints[0]?.response?.headers).toEqual({ "X-Mock": "1" });
  });

  it("blocks save and publish while response body JSON is invalid", async () => {
    const calls: Array<{ input: string; method: string }> = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string, init?: RequestInit) => {
        calls.push({ input, method: init?.method ?? "GET" });
        if (input.endsWith("/revisions")) {
          return jsonResponse(revisionList("sb-1"));
        }
        if (input.endsWith("/revisions/1")) {
          return jsonResponse({
            ...revisionBody("sb-1", "demo"),
            definition: {
              schemaVersion: "0.2",
              name: "demo",
              endpoints: [{ method: "GET", path: "/", response: { status: 200, bodyJson: { ok: true } } }],
            },
          }, 200, { ETag: '"1"' });
        }
        return jsonResponse({});
      }),
    );
    vi.stubGlobal("confirm", vi.fn(() => true));
    renderEditor();
    await waitFor(() => expect(screen.getByLabelText("Response body JSON")).toBeInTheDocument());

    fireEvent.change(screen.getByLabelText("Response body JSON"), { target: { value: "{ not json" } });
    await waitFor(() => expect(screen.getByTestId("body-json-invalid")).toBeInTheDocument());

    expect(screen.getByRole("button", { name: "Save draft" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Publish" })).toBeDisabled();
    expect(calls.filter((c) => c.method === "PUT")).toHaveLength(0);
  });
});
