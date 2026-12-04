import { render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { describe, expect, it, vi } from "vitest";
import { Instances } from "@/features/instances/Instances";

function renderWith(ui: React.ReactElement) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchInterval: false }, mutations: { retry: false } },
  });
  return render(<QueryClientProvider client={queryClient}>{ui}</QueryClientProvider>);
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

/** Routes the run-panel request away from the instances mock. */
function instancesFetch(handler: (url: string) => Response | Promise<Response>) {
  return vi.fn((input: string) =>
    Promise.resolve(
      input.includes("/runs/active")
        ? jsonResponse({ error: { code: "NO_ACTIVE_RUN", message: "none", requestId: "", details: [] } }, 404)
        : handler(input),
    ),
  );
}

const RUN = { id: "0e7c2f4e-1b1c-4d3c-9a4b-1f2f3a4b5c6d", revision: 3, startedAt: "2026-01-01T00:00:00Z" };

describe("Instances", () => {
  it("renders instances with state and next transition", async () => {
    const fetchMock = instancesFetch(() => jsonResponse({
        run: RUN,
        items: [
          {
            entityType: "transfer", key: "k-1", state: "PROCESSING", version: 0,
            createdAt: "2026-01-01T00:00:01Z", updatedAt: "2026-01-01T00:00:01Z",
            nextTransition: { targetState: "SUCCESS", dueAt: "2026-01-01T00:00:11Z" },
          },
          {
            entityType: "transfer", key: "k-2", state: "SUCCESS", version: 1,
            createdAt: "2026-01-01T00:00:00Z", updatedAt: "2026-01-01T00:00:10Z",
            nextTransition: null,
          },
        ],
        total: 2,
      }));
    vi.stubGlobal("fetch", fetchMock);
    renderWith(<Instances sandboxId="sb-1" />);

    await waitFor(() => expect(screen.getByTestId("instance-row-k-1")).toBeInTheDocument());
    expect(fetchMock.mock.calls.map((c) => c[0])).toContain("/api/v1/sandboxes/sb-1/instances?page=0&size=20");
    expect(screen.getByTestId("instances-run")).toHaveTextContent("Run started 2026-01-01T00:00:00Z · revision 3");
    const pending = within(screen.getByTestId("instance-row-k-1"));
    expect(pending.getByText("PROCESSING")).toBeInTheDocument();
    expect(pending.getByText("SUCCESS at 2026-01-01T00:00:11Z")).toBeInTheDocument();
    const done = within(screen.getByTestId("instance-row-k-2"));
    expect(done.getByText("SUCCESS")).toBeInTheDocument();
    expect(done.getByText("none")).toBeInTheDocument();
    expect(done.getByText("1")).toBeInTheDocument();
  });

  it("renders the no-run state", async () => {
    vi.stubGlobal("fetch", instancesFetch(() => jsonResponse({ run: null, items: [], total: 0 })));
    renderWith(<Instances sandboxId="sb-1" />);

    await waitFor(() => expect(screen.getByTestId("instances-no-run")).toBeInTheDocument());
    expect(screen.queryByTestId("instances-run")).not.toBeInTheDocument();
  });

  it("renders the empty-run state", async () => {
    vi.stubGlobal("fetch", instancesFetch(() => jsonResponse({ run: RUN, items: [], total: 0 })));
    renderWith(<Instances sandboxId="sb-1" />);

    await waitFor(() => expect(screen.getByTestId("instances-empty")).toBeInTheDocument());
    expect(screen.getByTestId("instances-run")).toHaveTextContent("revision 3");
  });

  it("renders an alert when loading fails", async () => {
    vi.stubGlobal(
      "fetch",
      instancesFetch(() => jsonResponse(
          { error: { code: "NOT_FOUND", message: "sandbox sb-1 not found", requestId: "r", details: [] } },
          404,
        ),
      ));
    renderWith(<Instances sandboxId="sb-1" />);

    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent("sandbox sb-1 not found"));
  });
});
