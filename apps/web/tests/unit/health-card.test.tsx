import { render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { describe, expect, it, vi } from "vitest";
import { HealthCard } from "@/features/health/HealthCard";

function renderCard() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchInterval: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <HealthCard />
    </QueryClientProvider>,
  );
}

describe("HealthCard", () => {
  it("renders a pending badge while the query is loading", () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(() => new Promise<Response>(() => {})),
    );
    renderCard();
    expect(screen.getByTestId("health-loading")).toHaveTextContent("Checking…");
  });

  it("renders an UP badge when the service reports UP", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ status: "UP" }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }),
      ),
    );
    renderCard();
    await waitFor(() =>
      expect(screen.getByTestId("health-status")).toHaveTextContent("UP"),
    );
  });

  it("renders a DOWN badge when the health fetch fails", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockRejectedValue(new Error("connection refused")),
    );
    renderCard();
    await waitFor(() =>
      expect(screen.getByTestId("health-status")).toHaveTextContent("DOWN"),
    );
  });
});
