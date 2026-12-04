import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { describe, expect, it, vi } from "vitest";
import { Deliveries } from "@/features/deliveries/Deliveries";
import { describeError } from "@/features/deliveries/delivery-errors";

function renderWith(ui: React.ReactElement) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchInterval: false }, mutations: { retry: false } },
  });
  return render(<QueryClientProvider client={queryClient}>{ui}</QueryClientProvider>);
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

const RUN = { id: "0e7c2f4e-1b1c-4d3c-9a4b-1f2f3a4b5c6d", revision: 2, startedAt: "2026-01-01T00:00:00Z" };

function delivery(overrides: Record<string, unknown>) {
  return {
    eventId: "evt_1", eventType: "transfer.completed", webhook: "merchant", entityType: "transfer",
    entityKey: "k-1", url: "http://localhost:9000/hook", status: "DONE", attempts: 1, maxAttempts: 5,
    occurredAt: "2026-01-01T00:00:10Z", nextAttemptAt: null, lastErrorCode: null, lastOutcome: "SUCCESS",
    lastResponseCode: 200,
    ...overrides,
  };
}

/** GET deliveries answers list; PUT goes to putHandler. */
function stubFetch(list: unknown, putHandler: (init: RequestInit) => Response = () => new Response(null, { status: 204 })) {
  const fetchMock = vi.fn((_input: RequestInfo | URL, init?: RequestInit) => {
    if (init?.method === "PUT") {
      return Promise.resolve(putHandler(init));
    }
    return Promise.resolve(jsonResponse(list));
  });
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

describe("Deliveries", () => {
  it("renders each delivery with a text status, attempts and a readable last result", async () => {
    const fetchMock = stubFetch({
      run: RUN,
      items: [
        delivery({ eventId: "evt_done" }),
        delivery({
          eventId: "evt_retry", entityKey: "k-2", status: "PENDING", attempts: 2, nextAttemptAt: "2026-01-01T00:00:14Z",
          lastErrorCode: "HTTP_503", lastOutcome: "RETRYABLE", lastResponseCode: 503,
        }),
        delivery({
          eventId: "evt_blocked", entityKey: "k-3", status: "DEAD", attempts: 1, lastErrorCode: "BLOCKED",
          lastOutcome: "BLOCKED", lastResponseCode: null,
        }),
      ],
      total: 3,
    });
    renderWith(<Deliveries sandboxId="sb-1" />);

    await waitFor(() => expect(screen.getByTestId("delivery-row-evt_done")).toBeInTheDocument());
    expect(fetchMock.mock.calls[0]?.[0]).toBe("/api/v1/sandboxes/sb-1/deliveries?page=0&size=20");
    expect(screen.getByTestId("deliveries-run")).toHaveTextContent("revision 2");

    const done = within(screen.getByTestId("delivery-row-evt_done"));
    expect(done.getByText("Delivered")).toBeInTheDocument();
    expect(done.getByText("1 / 5")).toBeInTheDocument();
    expect(done.getByText("Receiver answered 200")).toBeInTheDocument();

    const retry = within(screen.getByTestId("delivery-row-evt_retry"));
    expect(retry.getByText("Waiting")).toBeInTheDocument();
    expect(retry.getByText("Receiver answered 503")).toBeInTheDocument();
    expect(retry.getByText("2026-01-01T00:00:14Z")).toBeInTheDocument();
    expect(done.queryByText(/next at/)).not.toBeInTheDocument();

    const blocked = within(screen.getByTestId("delivery-row-evt_blocked"));
    expect(blocked.getByText("Failed")).toBeInTheDocument();
    expect(blocked.getByText(/receiver host is not on the allowed list/)).toBeInTheDocument();
    expect(blocked.getByText("(BLOCKED)")).toBeInTheDocument();
  });

  it("renders the no-run and empty states", async () => {
    stubFetch({ run: null, items: [], total: 0 });
    const { unmount } = renderWith(<Deliveries sandboxId="sb-1" />);
    await waitFor(() => expect(screen.getByTestId("deliveries-no-run")).toBeInTheDocument());
    unmount();

    stubFetch({ run: RUN, items: [], total: 0 });
    renderWith(<Deliveries sandboxId="sb-1" />);
    await waitFor(() => expect(screen.getByTestId("deliveries-empty")).toBeInTheDocument());
  });

  it("renders an alert when the list fails to load", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        jsonResponse({ error: { code: "NOT_FOUND", message: "sandbox sb-1 not found", requestId: "r", details: [] } }, 404),
      ),
    );
    renderWith(<Deliveries sandboxId="sb-1" />);
    await waitFor(() =>
      expect(within(screen.getByTestId("deliveries")).getByRole("alert")).toHaveTextContent("sandbox sb-1 not found"),
    );
  });

  it("saves the signing secret write-only and clears the field", async () => {
    const fetchMock = stubFetch({ run: RUN, items: [], total: 0 });
    renderWith(<Deliveries sandboxId="sb-1" />);

    const input = screen.getByLabelText("New secret");
    expect(input).toHaveAttribute("type", "password");
    fireEvent.change(input, { target: { value: "s3cret" } });
    fireEvent.click(screen.getByRole("button", { name: "Save secret" }));

    await waitFor(() => expect(screen.getByTestId("signing-secret-saved")).toBeInTheDocument());
    const put = fetchMock.mock.calls.find((c) => c[1]?.method === "PUT");
    expect(put?.[0]).toBe("/api/v1/sandboxes/sb-1/callback-signing-secret");
    expect(JSON.parse(String(put?.[1]?.body))).toEqual({ secret: "s3cret" });
    expect(input).toHaveValue("");
    expect(screen.queryByText("s3cret")).not.toBeInTheDocument();
  });

  it("rejects a blank or too long secret without calling the server, and shows server errors", async () => {
    const fetchMock = stubFetch({ run: RUN, items: [], total: 0 }, () =>
      jsonResponse({ error: { code: "BAD_REQUEST", message: "secret rejected", requestId: "r", details: [] } }, 400),
    );
    renderWith(<Deliveries sandboxId="sb-1" />);
    const input = screen.getByLabelText("New secret");
    const save = screen.getByRole("button", { name: "Save secret" });

    fireEvent.change(input, { target: { value: "   " } });
    fireEvent.click(save);
    expect(within(screen.getByTestId("signing-secret")).getByRole("alert")).toHaveTextContent("1 to 128 characters");
    expect(input).toHaveAttribute("aria-invalid", "true");

    fireEvent.change(input, { target: { value: "x".repeat(129) } });
    fireEvent.click(save);
    expect(fetchMock.mock.calls.some((c) => c[1]?.method === "PUT")).toBe(false);

    fireEvent.change(input, { target: { value: "ok" } });
    fireEvent.click(save);
    await waitFor(() =>
      expect(within(screen.getByTestId("signing-secret")).getByRole("alert")).toHaveTextContent("secret rejected"),
    );
    expect(screen.queryByTestId("signing-secret-saved")).not.toBeInTheDocument();
  });

  it("explains every delivery error code the server can report", () => {
    for (const code of ["BLOCKED", "SIGNING_SECRET_MISSING", "TIMEOUT", "CONNECT_FAILED", "REDIRECT_NOT_FOLLOWED",
      "RESPONSE_TOO_LARGE", "LEASE_EXPIRED"]) {
      expect(describeError(code)).not.toBe(code);
    }
    expect(describeError("HTTP_429")).toBe("Receiver answered 429");
    expect(describeError(null)).toBeNull();
  });
});
