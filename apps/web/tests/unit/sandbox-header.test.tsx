import { render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { describe, expect, it, vi } from "vitest";
import { SandboxHeader } from "@/features/sandboxes/SandboxHeader";

vi.mock("@tanstack/react-router", () => ({
  Link: (props: Record<string, unknown>) => <span>{props.children as React.ReactNode}</span>,
}));

function renderHeader(sandboxId = "sb-1") {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={qc}>
      <SandboxHeader sandboxId={sandboxId} active="definition" />
    </QueryClientProvider>,
  );
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

describe("SandboxHeader", () => {
  it("renders name, status badge and slug for an existing sandbox", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(() =>
        Promise.resolve(
          jsonResponse({ id: "sb-1", slug: "pay", name: "Payments", status: "ACTIVE", createdAt: "", updatedAt: "" }),
        ),
      ),
    );
    renderHeader();
    await waitFor(() => expect(screen.getByTestId("sandbox-title")).toHaveTextContent("Payments"));
    expect(screen.getByText("ACTIVE")).toBeInTheDocument();
    expect(screen.getByText("/s/pay")).toBeInTheDocument();
  });

  it("renders a visible alert when the sandbox cannot be loaded", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(() =>
        Promise.resolve(
          jsonResponse({ error: { code: "NOT_FOUND", message: "sandbox sb-1 not found", requestId: "r", details: [] } }, 404),
        ),
      ),
    );
    renderHeader();
    await waitFor(() => expect(screen.getByTestId("sandbox-header-error")).toBeInTheDocument());
    expect(screen.getByTestId("sandbox-header-error")).toHaveTextContent("sandbox sb-1 not found");
    expect(screen.getByRole("alert")).toBeInTheDocument();
  });
});
