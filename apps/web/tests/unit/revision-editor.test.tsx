import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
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

/** Opens an endpoint sub-tab (the panels of the other tabs are hidden). */
function openTab(name: string, index = 0) {
  fireEvent.click(within(screen.getByTestId(`endpoint-card-${index}`)).getByRole("tab", { name: new RegExp(`^${name}`) }));
}

/** Picks an option in a custom select by its accessible name. */
function pick(name: string, label: string) {
  fireEvent.click(screen.getByRole("combobox", { name }));
  fireEvent.click(screen.getByRole("option", { name: new RegExp(`^${label}`) }));
}

const HOT_PREVIEW = { classification: "hot", changes: [], liveItems: 0, needsConfirmation: false, checksum: "c1", liveRevision: 1 };
const STATE_PREVIEW = {
  classification: "state",
  changes: [{ kind: "STATE", pointer: "/entities/0", summary: "A move of transfer now takes a different time" }],
  liveItems: 4,
  needsConfirmation: true,
  checksum: "c2",
  liveRevision: 1,
};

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
    const delayInput = screen.getByLabelText("Delay");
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
        if (input.endsWith("/publish-preview")) {
          return Promise.resolve(jsonResponse(HOT_PREVIEW));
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
        if (input.endsWith("/publish-preview")) {
          return Promise.resolve(jsonResponse(HOT_PREVIEW));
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
    await waitFor(() => expect(screen.getByRole("button", { name: "Publish" })).toBeEnabled());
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
    openTab("Match");
    await waitFor(() => expect(screen.getByLabelText("Add Query match key")).toBeInTheDocument());

    fireEvent.change(screen.getByLabelText("Add Query match key"), { target: { value: "currency" } });
    fireEvent.click(screen.getByRole("button", { name: "Add Query match" }));
    await waitFor(() => expect(screen.getByLabelText("Query match value")).toBeInTheDocument());

    fireEvent.change(screen.getByLabelText("Query match value"), { target: { value: "IDR" } });
    fireEvent.blur(screen.getByLabelText("Query match value"));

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
    openTab("Headers");
    await waitFor(() => expect(screen.getByLabelText("Add Response header key")).toBeInTheDocument());

    fireEvent.change(screen.getByLabelText("Add Response header key"), { target: { value: "X-Mock" } });
    fireEvent.click(screen.getByRole("button", { name: "Add Response header" }));
    await waitFor(() => expect(screen.getByLabelText("Response header value")).toBeInTheDocument());
    fireEvent.change(screen.getByLabelText("Response header value"), { target: { value: "1" } });
    fireEvent.blur(screen.getByLabelText("Response header value"));

    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());
    expect(putBodies.length).toBeGreaterThan(0);
    const endpoints = (putBodies[0] as { endpoints: Array<{ response: { headers?: Record<string, string> } }> }).endpoints;
    expect(endpoints[0]?.response?.headers).toEqual({ "X-Mock": "1" });
  });

  it("disables actions while a new draft identity is loading", async () => {
    const seen: string[] = [];
    let gateFirstDraft!: () => void;
    const firstDraftLoaded = new Promise<void>((resolve) => {
      gateFirstDraft = resolve;
    });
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
          if (m[1] === "sb-2") {
            // hold sb-2's draft in flight; sb-1's stale state must not be actionable
            return firstDraftLoaded.then(() =>
              jsonResponse(revisionBody("sb-2", "demo-sb-2"), 200, { ETag: '"9"' }),
            );
          }
          return Promise.resolve(jsonResponse(revisionBody(m[1], `demo-${m[1]}`), 200, { ETag: '"9"' }));
        }
        return Promise.resolve(jsonResponse({}));
      }),
    );
    const { rerenderEditor } = renderEditor("sb-1");
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toHaveValue("demo-sb-1"));

    rerenderEditor("sb-2");
    // old definition may briefly render, but actions must be gated while the
    // new identity's draft is pending
    await waitFor(() => expect(screen.getByRole("button", { name: "Save draft" })).toBeDisabled());
    expect(screen.getByRole("button", { name: "Validate" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Publish" })).toBeDisabled();

    gateFirstDraft();
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toHaveValue("demo-sb-2"));
    await waitFor(() => expect(screen.getByRole("button", { name: "Save draft" })).toBeEnabled());
  });

  it("keeps remaining endpoint state correct after removing the first endpoint", async () => {
    const putBodies: Array<{ endpoints: Array<{ path: string; response: { bodyJson?: unknown } }> }> = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string, init?: RequestInit) => {
        if (input.endsWith("/revisions")) {
          return jsonResponse(revisionList("sb-1"));
        }
        if (input.endsWith("/revisions/1")) {
          return jsonResponse({
            ...revisionBody("sb-1", "demo"),
            definition: {
              schemaVersion: "0.2",
              name: "demo",
              endpoints: [
                { method: "GET", path: "/first", response: { status: 200, bodyJson: { n: 1 } } },
                { method: "GET", path: "/second", response: { status: 200, bodyJson: { n: 2 } } },
              ],
            },
          }, 200, { ETag: '"1"' });
        }
        if (input.endsWith("/drafts/1") && init?.method === "PUT") {
          putBodies.push(JSON.parse(init.body as string));
          return jsonResponse({ ...revisionBody("sb-1", "demo") }, 200, { ETag: '"2"' });
        }
        return jsonResponse({});
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());

    // corrupt the first endpoint's body so it becomes invalid
    fireEvent.change(screen.getAllByLabelText("Response body JSON")[0], { target: { value: "{ broken" } });
    await waitFor(() => expect(screen.getByTestId("body-json-invalid")).toBeInTheDocument());
    expect(screen.getByRole("button", { name: "Save draft" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Validate" })).toBeDisabled();

    // remove the FIRST endpoint; the remaining one has valid JSON and must be editable/savable
    screen.getByRole("button", { name: "Remove endpoint 1" }).click();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    expect(screen.getByLabelText("Path")).toHaveValue("/second");
    expect(screen.getByLabelText("Response body JSON")).toHaveTextContent('{ "n": 2 }'.slice(0, 5));
    expect(screen.queryByTestId("body-json-invalid")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Save draft" })).toBeEnabled();

    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());
    expect(putBodies[0]?.endpoints).toHaveLength(1);
    expect(putBodies[0]?.endpoints[0]?.path).toBe("/second");
    expect(putBodies[0]?.endpoints[0]?.response.bodyJson).toEqual({ n: 2 });
  });

  it("does not clobber local edits made while a save is in flight", async () => {
    let releasePut: (() => void) | null = null;
    const putInFlight = new Promise<void>((resolve) => { releasePut = resolve; });
    const putBodies: unknown[] = [];
    let putCount = 0;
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
          putCount += 1;
          if (putCount === 1) {
            await putInFlight; // hold the first PUT so the edit lands mid-flight
          }
          return jsonResponse(revisionBody("sb-1", `saved-${putCount}`), 200, { ETag: `"${putCount + 1}"` });
        }
        return jsonResponse({});
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toBeEnabled());

    // start a save
    screen.getByRole("button", { name: "Save draft" }).click();
    // while the PUT is in flight the inputs are disabled, so no user edit can race it
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toBeDisabled());
    expect(screen.getByRole("button", { name: "Add endpoint" })).toBeDisabled();

    releasePut!();
    // response handler applies server state; the user was never able to type B
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());
    expect(screen.getByTestId("mock-name-input")).toHaveValue("saved-1");
    expect(screen.getByTestId("mock-name-input")).toBeEnabled();
    expect(screen.getByRole("button", { name: "Save draft" })).toBeEnabled();
  });

  it("anchors nested bodyJson template errors on the body textarea", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        if (input.endsWith("/revisions")) {
          return Promise.resolve(jsonResponse(revisionList("sb-1")));
        }
        if (input.endsWith("/revisions/1")) {
          return jsonResponse({
            ...revisionBody("sb-1", "demo"),
            definition: {
              schemaVersion: "0.2",
              name: "demo",
              endpoints: [{ method: "GET", path: "/", response: { status: 200, bodyJson: { amount: "{{bad.helper}}" } } }],
            },
          }, 200, { ETag: '"1"' });
        }
        if (input.endsWith("/validate")) {
          return jsonResponse({
            valid: false,
            errors: [
              { pointer: "/endpoints/0/response/bodyJson/amount", code: "TEMPLATE_HELPER_NOT_ALLOWED", message: "template '{{bad.helper}}' uses a helper outside the whitelist" },
            ],
            warnings: [],
          });
        }
        return jsonResponse({});
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());

    screen.getByRole("button", { name: "Validate" }).click();
    await waitFor(() => expect(screen.getByTestId("validation-errors")).toBeInTheDocument());
    const bodyInput = screen.getByLabelText("Response body JSON");
    expect(bodyInput).toHaveAttribute("aria-invalid", "true");
    expect(bodyInput).toHaveAccessibleDescription(/TEMPLATE_HELPER_NOT_ALLOWED/);
  });

  it("anchors a root /name validation error on the mock name input", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        if (input.endsWith("/revisions")) {
          return jsonResponse(revisionList("sb-1"));
        }
        if (input.endsWith("/revisions/1")) {
          return jsonResponse({
            ...revisionBody("sb-1", ""), // name deliberately empty
          }, 200, { ETag: '"1"' });
        }
        if (input.endsWith("/validate")) {
          return jsonResponse({
            valid: false,
            errors: [{ pointer: "/name", code: "SCHEMA_VIOLATION", message: "must be at least 1 character long" }],
            warnings: [],
          });
        }
        return jsonResponse({});
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toBeEnabled());

    screen.getByRole("button", { name: "Validate" }).click();
    await waitFor(() => expect(screen.getByTestId("validation-errors")).toBeInTheDocument());
    const nameInput = screen.getByTestId("mock-name-input");
    expect(nameInput).toHaveAttribute("aria-invalid", "true");
    expect(nameInput).toHaveAccessibleDescription(/must be at least 1 character/);
  });

  it("keeps a match row mounted while its value is cleared and re-typed", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        if (input.endsWith("/revisions")) {
          return jsonResponse(revisionList("sb-1"));
        }
        if (input.endsWith("/revisions/1")) {
          return jsonResponse({
            ...revisionBody("sb-1", "demo"),
            definition: {
              schemaVersion: "0.2",
              name: "demo",
              endpoints: [{ method: "GET", path: "/", match: { query: { currency: "IDR" } }, response: { status: 200 } }],
            },
          }, 200, { ETag: '"1"' });
        }
        return jsonResponse({});
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByLabelText("Query match value")).toBeInTheDocument());

    const valueInput = screen.getByLabelText("Query match value") as HTMLInputElement;
    // clear the value entirely — the row must stay mounted for re-typing
    fireEvent.change(valueInput, { target: { value: "" } });
    expect(screen.getByLabelText("Query match value")).toBeInTheDocument();

    // commit via blur (Enter or blur); empty commits empty string, not deletion
    fireEvent.blur(valueInput);
    await waitFor(() => expect(screen.getByLabelText("Query match value")).toBeInTheDocument());
  });

  it("does not apply a save response after navigating to another sandbox", async () => {
    let releasePut: (() => void) | null = null;
    const putInFlight = new Promise<void>((resolve) => { releasePut = resolve; });
    const seen: string[] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string, init?: RequestInit) => {
        seen.push(input);
        if (init?.method === "PUT" && input.endsWith("/drafts/1")) {
          await putInFlight;
          return jsonResponse({ ...revisionBody("sb-1", "saved-old") }, 200, { ETag: '"7"' });
        }
        if (input.endsWith("/revisions")) {
          const sandboxId = seen.filter((c) => c.endsWith("/revisions")).length > 1 ? "sb-2" : "sb-1";
          return jsonResponse(revisionList(sandboxId));
        }
        const m = input.match(/\/sandboxes\/(sb-\d+)\/revisions\/1$/);
        if (m) {
          return jsonResponse(revisionBody(m[1], `demo-${m[1]}`), 200, { ETag: '"1"' });
        }
        return jsonResponse({});
      }),
    );
    const { rerenderEditor } = renderEditor("sb-1");
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toHaveValue("demo-sb-1"));

    // save starts, then the user navigates away mid-flight; sb-2's draft
    // finishes loading BEFORE the stale PUT resolves (worst-case ordering for
    // the guard: the live ref already points at sb-2 when the response lands)
    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toBeDisabled());
    rerenderEditor("sb-2");
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toHaveValue("demo-sb-2"));
    releasePut!();

    // the stale sb-1 response must not overwrite sb-2's editor state or announce
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toBeEnabled());
    expect(screen.getByTestId("mock-name-input")).toHaveValue("demo-sb-2");
    expect(screen.queryByText("Draft saved.")).not.toBeInTheDocument();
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
    expect(screen.getByRole("button", { name: "Validate" })).toBeDisabled();
    expect(calls.filter((c) => c.method === "PUT")).toHaveLength(0);
  });

  it("preserves entities, schema version and unknown fields on save", async () => {
    const entities = [
      {
        type: "transfer",
        states: ["PROCESSING", "SUCCESS"],
        initialState: "PROCESSING",
        transitions: [{ from: "PROCESSING", to: "SUCCESS", afterMs: 10000 }],
      },
    ];
    const endpointEntity = { type: "transfer", action: "create" };
    const definition = {
      schemaVersion: "0.3",
      name: "stateful",
      "x-note": "keep",
      entities,
      endpoints: [{ method: "POST", path: "/transfers", entity: endpointEntity, response: { status: 202 } }],
    };
    const putBodies: Array<Record<string, unknown>> = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string, init?: RequestInit) => {
        if (input.endsWith("/revisions")) {
          return jsonResponse(revisionList("sb-1"));
        }
        if (input.endsWith("/revisions/1")) {
          return jsonResponse({ ...revisionBody("sb-1", "stateful"), schemaVersion: "0.3", definition }, 200, {
            ETag: '"1"',
          });
        }
        if (input.endsWith("/drafts/1") && init?.method === "PUT") {
          const body = JSON.parse(init.body as string) as Record<string, unknown>;
          putBodies.push(body);
          return jsonResponse({ ...revisionBody("sb-1", "renamed"), definition: body }, 200, { ETag: '"2"' });
        }
        return jsonResponse({});
      }),
    );
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toBeInTheDocument());

    fireEvent.change(screen.getByTestId("mock-name-input"), { target: { value: "renamed" } });
    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());

    const saved = putBodies[0]!;
    expect(saved.schemaVersion).toBe("0.3");
    expect(saved.name).toBe("renamed");
    expect(saved.entities).toEqual(entities);
    expect((saved.endpoints as Array<{ entity?: unknown }>)[0]?.entity).toEqual(endpointEntity);
    expect(saved["x-note"]).toBe("keep");
  });

  /** Stubs fetch with a draft holding `definition`; returns the captured PUT bodies. */
  function stubDraft(definition: Record<string, unknown>, validate?: unknown, preview: unknown = HOT_PREVIEW) {
    const putBodies: Array<Record<string, unknown>> = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string, init?: RequestInit) => {
        if (input.endsWith("/revisions")) {
          return jsonResponse(revisionList("sb-1"));
        }
        if (input.endsWith("/revisions/1")) {
          return jsonResponse({ ...revisionBody("sb-1", "demo"), definition }, 200, { ETag: '"1"' });
        }
        if (input.endsWith("/drafts/1") && init?.method === "PUT") {
          const body = JSON.parse(init.body as string) as Record<string, unknown>;
          putBodies.push(body);
          return jsonResponse({ ...revisionBody("sb-1", "demo"), definition: body }, 200, { ETag: '"2"' });
        }
        if (input.endsWith("/validate") && validate !== undefined) {
          return jsonResponse(validate);
        }
        if (input.endsWith("/publish-preview")) {
          return jsonResponse(preview);
        }
        return jsonResponse({});
      }),
    );
    return putBodies;
  }

  const TRANSFER = {
    type: "transfer",
    states: ["PROCESSING", "SUCCESS"],
    initialState: "PROCESSING",
    transitions: [{ from: "PROCESSING", to: "SUCCESS", afterMs: 10000 }],
  };

  it("adds a state model and raises the schema version", async () => {
    const putBodies = stubDraft({ schemaVersion: "0.2", name: "demo", endpoints: [] });
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("entities-empty")).toBeInTheDocument());

    fireEvent.click(screen.getByRole("button", { name: "Add a state flow" }));
    await waitFor(() => expect(screen.getByTestId("entity-type-0")).toHaveValue("transfer"));
    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());

    const saved = putBodies[0]!;
    expect(saved.schemaVersion).toBe("0.3");
    expect((saved.entities as Array<{ type: string }>)[0]?.type).toBe("transfer");
  });

  it("binds an endpoint to create and read", async () => {
    const putBodies = stubDraft({
      schemaVersion: "0.3",
      name: "demo",
      entities: [TRANSFER],
      endpoints: [
        { method: "PUT", path: "/transfers/{id}", match: { query: { a: "1" } }, response: { status: 200 } },
      ],
    });
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    openTab("Match");
    expect(screen.getByLabelText("Query match key")).toBeInTheDocument();

    openTab("State");
    pick("State binding", "Reads an item");
    await waitFor(() => expect(screen.getByRole("combobox", { name: "Key path parameter" })).toHaveAttribute("data-value", "id"));
    expect(screen.getByRole("combobox", { name: "Method" })).toBeDisabled();
    // a bound endpoint has no match rules, so the Match tab is gone
    expect(screen.queryByRole("tab", { name: /^Match/ })).not.toBeInTheDocument();
    expect(screen.getByTestId("endpoint-instance-hint-0")).toHaveTextContent("{{instance.state}}");

    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());
    const endpoint = (putBodies[0]!.endpoints as Array<Record<string, unknown>>)[0]!;
    expect(endpoint.method).toBe("GET");
    expect(endpoint.entity).toEqual({ type: "transfer", action: "read", keyPathParam: "id" });
    expect(endpoint).not.toHaveProperty("match");
  });

  it("sets the Idempotency-Key requirement on create and drops it on read", async () => {
    const putBodies = stubDraft({
      schemaVersion: "0.3",
      name: "demo",
      entities: [TRANSFER],
      endpoints: [
        {
          method: "POST",
          path: "/transfers/{id}",
          entity: { type: "transfer", action: "create", idempotencyKey: "optional" },
          response: { status: 202 },
        },
      ],
    });
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    openTab("Idempotency");
    expect(screen.getByRole("combobox", { name: "Idempotency-Key" })).toHaveAttribute("data-value", "optional");

    pick("Idempotency-Key", "Required");
    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());
    const first = (putBodies[0]!.endpoints as Array<Record<string, unknown>>)[0]!;
    expect(first.entity).toEqual({ type: "transfer", action: "create", idempotencyKey: "required" });

    openTab("State");
    pick("State binding", "Reads an item");
    await waitFor(() => expect(screen.queryByRole("tab", { name: /^Idempotency/ })).not.toBeInTheDocument());
    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(putBodies).toHaveLength(2));
    const second = (putBodies[1]!.endpoints as Array<Record<string, unknown>>)[0]!;
    expect(second.entity).toEqual({ type: "transfer", action: "read", keyPathParam: "id" });
  });

  it("removing an entity clears endpoint bindings", async () => {
    const putBodies = stubDraft({
      schemaVersion: "0.3",
      name: "demo",
      entities: [TRANSFER],
      endpoints: [
        { method: "POST", path: "/transfers", entity: { type: "transfer", action: "create" }, response: { status: 202 } },
      ],
    });
    renderEditor();
    await waitFor(() => expect(screen.getByRole("button", { name: "Remove flow 1" })).toBeInTheDocument());

    fireEvent.click(screen.getByRole("button", { name: "Remove flow 1" }));
    await waitFor(() => expect(screen.getByTestId("entities-empty")).toBeInTheDocument());
    expect(screen.queryByRole("tab", { name: /^State/ })).not.toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "Method" })).toBeEnabled();

    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());
    const saved = putBodies[0]!;
    expect(saved).not.toHaveProperty("entities");
    expect((saved.endpoints as Array<Record<string, unknown>>)[0]).not.toHaveProperty("entity");
  });

  it("edits states as a list, never as comma-separated text, and keeps moves pointing at real states", async () => {
    const putBodies = stubDraft({ schemaVersion: "0.3", name: "demo", entities: [TRANSFER], endpoints: [] });
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("entity-section-0")).toBeInTheDocument());
    expect(screen.queryByLabelText(/comma-separated/i)).not.toBeInTheDocument();
    expect(screen.getByLabelText("State 1")).toHaveValue("PROCESSING");
    expect(screen.getByLabelText("State 2")).toHaveValue("SUCCESS");

    fireEvent.change(screen.getByPlaceholderText(/New state/), { target: { value: "failed" } });
    fireEvent.click(screen.getByRole("button", { name: "Add state" }));
    expect(await screen.findByLabelText("State 3")).toHaveValue("FAILED");
    // duplicates are ignored
    fireEvent.change(screen.getByPlaceholderText(/New state/), { target: { value: "failed" } });
    fireEvent.click(screen.getByRole("button", { name: "Add state" }));
    expect(screen.queryByLabelText("State 4")).not.toBeInTheDocument();

    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());
    expect((putBodies[0]!.entities as Array<{ states: string[] }>)[0]!.states).toEqual(["PROCESSING", "SUCCESS", "FAILED"]);
  });

  it("types durations as text and saves milliseconds", async () => {
    const putBodies = stubDraft({
      schemaVersion: "0.3",
      name: "demo",
      entities: [TRANSFER],
      endpoints: [{ method: "GET", path: "/a", response: { status: 200, delayMs: 120 } }],
    });
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    const delay = screen.getByLabelText("Delay");
    expect(delay).toHaveValue("120 ms");
    expect(delay).toHaveAttribute("type", "text");
    fireEvent.change(delay, { target: { value: "2 s" } });
    const after = screen.getByLabelText("After");
    expect(after).toHaveValue("10 s");
    fireEvent.change(after, { target: { value: "2 min" } });
    screen.getByRole("button", { name: "Save draft" }).click();
    await waitFor(() => expect(screen.getByText("Draft saved.")).toBeInTheDocument());
    const saved = putBodies[0]!;
    expect((saved.endpoints as Array<{ response: { delayMs: number } }>)[0]!.response.delayMs).toBe(2000);
    expect((saved.entities as Array<{ transitions: Array<{ afterMs: number }> }>)[0]!.transitions[0]!.afterMs).toBe(120_000);
  });

  it("states what the endpoint does, derived from the definition, and updates as it is edited", async () => {
    stubDraft({
      schemaVersion: "0.3",
      name: "demo",
      entities: [TRANSFER],
      endpoints: [{ method: "POST", path: "/transfers", entity: { type: "transfer", action: "create" }, response: { status: 201 } }],
    });
    renderEditor();
    const sentence = await screen.findByTestId("endpoint-sentence-0");
    expect(sentence).toHaveTextContent("Creates a transfer in PROCESSING and answers 201. It moves to SUCCESS after 10 s.");
    fireEvent.change(screen.getByLabelText("After"), { target: { value: "30 s" } });
    expect(screen.getByTestId("endpoint-sentence-0")).toHaveTextContent("after 30 s");
  });

  it("counts problems on the tab that holds them", async () => {
    stubDraft(
      { schemaVersion: "0.3", name: "demo", entities: [TRANSFER], endpoints: [{ method: "GET", path: "/a", response: { status: 200 } }] },
      {
        valid: false,
        errors: [{ pointer: "/endpoints/0/response/headers", code: "HEADER_INVALID", message: "bad header" }],
        warnings: [],
      },
    );
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    screen.getByRole("button", { name: "Validate" }).click();
    await waitFor(() => expect(screen.getByTestId("validation-errors")).toBeInTheDocument());
    expect(within(screen.getByTestId("endpoint-card-0")).getByRole("tab", { name: /Headers.*1 to fix/ })).toBeInTheDocument();
    expect(within(screen.getByTestId("endpoint-card-0")).getByRole("tab", { name: /^Response$/ })).toBeInTheDocument();
  });

  const publishEditor = () =>
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })}>
        <RevisionEditor sandboxId="sb-1" />
      </QueryClientProvider>,
    );

  it("asks for confirmation naming the cleared items and sends the checksum when a publish changes state", async () => {
    stubDraft({ schemaVersion: "0.3", name: "demo", endpoints: [{ method: "GET", path: "/a", response: { status: 200 } }] }, undefined, STATE_PREVIEW);
    const confirm = vi.spyOn(window, "confirm").mockReturnValue(true);
    publishEditor();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "Publish" }));
    await waitFor(() => expect(screen.getByText("Revision published.")).toBeInTheDocument());
    expect(confirm.mock.calls[0][0]).toContain("clears 4 items");
    expect(confirm.mock.calls[0][0]).toContain("takes a different time");
    const publish = vi.mocked(fetch).mock.calls.find(([u, i]) => String(u).endsWith("/publish") && i?.method === "POST");
    expect(JSON.parse(String(publish?.[1]?.body))).toEqual({ confirmChecksum: "c2" });
  });

  it("publishes nothing when the confirmation is declined", async () => {
    stubDraft({ schemaVersion: "0.3", name: "demo", endpoints: [{ method: "GET", path: "/a", response: { status: 200 } }] }, undefined, STATE_PREVIEW);
    vi.spyOn(window, "confirm").mockReturnValue(false);
    publishEditor();
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "Publish" }));
    await waitFor(() => expect(screen.getByRole("button", { name: "Publish" })).toBeEnabled());
    const posted = vi.mocked(fetch).mock.calls.filter(([u, i]) => String(u).endsWith("/publish") && i?.method === "POST");
    expect(posted).toHaveLength(0);
  });

  it("refreshes the mock's own status after publishing, not just the tree", async () => {
    stubDraft({ schemaVersion: "0.3", name: "demo", endpoints: [{ method: "GET", path: "/a", response: { status: 200 } }] });
    const qc = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
    const spy = vi.spyOn(qc, "invalidateQueries");
    vi.spyOn(window, "confirm").mockReturnValue(true);
    render(
      <QueryClientProvider client={qc}>
        <RevisionEditor sandboxId="sb-1" />
      </QueryClientProvider>,
    );
    await waitFor(() => expect(screen.getByTestId("endpoint-card-0")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "Publish" }));
    await waitFor(() => expect(screen.getByText("Revision published.")).toBeInTheDocument());
    const keys = spy.mock.calls.map((c) => JSON.stringify((c[0] as { queryKey: unknown[] }).queryKey));
    expect(keys).toContain(JSON.stringify(["sandbox", "sb-1"]));
    expect(keys).toContain(JSON.stringify(["sandboxes"]));
  });

  it("shows no permanent JSON preview and offers none of the old schema wording", async () => {
    stubDraft({ schemaVersion: "0.3", name: "demo", endpoints: [] });
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("mock-name-input")).toBeInTheDocument());
    expect(screen.queryByTestId("definition-preview")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "View JSON" }));
    expect(screen.getByTestId("definition-preview")).toHaveTextContent('"name": "demo"');
    fireEvent.click(screen.getByRole("button", { name: "Hide JSON" }));
    expect(screen.queryByTestId("definition-preview")).toBeNull();
  });

  it("anchors entity validation errors", async () => {
    stubDraft(
      { schemaVersion: "0.3", name: "demo", entities: [{ ...TRANSFER, initialState: "DONE" }], endpoints: [] },
      {
        valid: false,
        errors: [
          {
            pointer: "/entities/0/initialState",
            code: "UNKNOWN_STATE",
            message: "initialState 'DONE' is not one of the entity's states",
          },
          { pointer: "/entities/0/transitions", code: "TRANSITION_CYCLE", message: "transitions revisit a state" },
        ],
        warnings: [],
      },
    );
    renderEditor();
    await waitFor(() => expect(screen.getByTestId("entity-section-0")).toBeInTheDocument());

    screen.getByRole("button", { name: "Validate" }).click();
    await waitFor(() => expect(screen.getByTestId("validation-errors")).toBeInTheDocument());
    const initial = screen.getByRole("combobox", { name: "Initial state" });
    expect(initial).toHaveAttribute("aria-invalid", "true");
    expect(initial).toHaveAccessibleDescription(/UNKNOWN_STATE/);
    // An error without its own control shows under the entity heading.
    expect(screen.getByTestId("entity-section-0")).toHaveTextContent("TRANSITION_CYCLE");
  });
});
