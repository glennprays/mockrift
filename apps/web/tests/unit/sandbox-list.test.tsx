import type { ReactNode } from "react";


vi.mock("@tanstack/react-router", () => ({
  Link: ({ children }: { children: ReactNode }) => <span>{children}</span>,
}));

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { describe, expect, it, vi } from "vitest";
import { SandboxList } from "@/features/sandboxes/SandboxList";
import type { SandboxList as SandboxListData } from "@/lib/api";

function renderList() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <SandboxList />
    </QueryClientProvider>,
  );
}

describe("SandboxList", () => {
  it("renders a loading state while the query resolves", () => {
    vi.stubGlobal("fetch", vi.fn(() => new Promise<Response>(() => {})));
    renderList();
    expect(screen.getByTestId("sandbox-list-loading")).toBeInTheDocument();
  });

  it("renders an empty state when no sandboxes exist", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ items: [], total: 0 }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }),
      ),
    );
    renderList();
    await waitFor(() => expect(screen.getByTestId("sandbox-list-empty")).toBeInTheDocument());
  });

  it("renders sandbox rows with status badges", async () => {
    const data: SandboxListData = {
      items: [
        { id: "s1", slug: "pay", name: "Payments", status: "ACTIVE", createdAt: "", updatedAt: "" },
        { id: "s2", slug: "old", name: "Legacy", status: "ARCHIVED", createdAt: "", updatedAt: "" },
      ],
      total: 2,
    };
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify(data), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }),
      ),
    );
    renderList();
    await waitFor(() => expect(screen.getByTestId("sandbox-list")).toBeInTheDocument());
    expect(screen.getByText("Payments")).toBeInTheDocument();
    expect(screen.getByText("Legacy")).toBeInTheDocument();
    expect(screen.getByText("ACTIVE")).toBeInTheDocument();
    expect(screen.getByText("ARCHIVED")).toBeInTheDocument();
  });

  it("renders the canonical API error message when the list fails", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ error: { code: "INTERNAL", message: "boom", requestId: "r1", details: [] } }), {
          status: 500,
          headers: { "Content-Type": "application/json" },
        }),
      ),
    );
    renderList();
    await waitFor(() => expect(screen.getByTestId("sandbox-list-error")).toHaveTextContent("boom"));
  });

  it("defaults to the active list and passes the selected status filter", async () => {
    const calls: string[] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        calls.push(input);
        return Promise.resolve(new Response(JSON.stringify({ items: [], total: 0 }), { status: 200, headers: { "Content-Type": "application/json" } }));
      }),
    );
    renderList();
    await waitFor(() => expect(screen.getByTestId("sandbox-list-empty")).toBeInTheDocument());
    expect(calls[0]).toBe("/api/v1/sandboxes?status=ACTIVE&page=0&size=20");

    fireEvent.change(screen.getByLabelText("Status filter"), { target: { value: "ARCHIVED" } });
    await waitFor(() => expect(calls.some((c) => c.includes("status=ARCHIVED"))).toBe(true));
  });

  it("pages through results with next and previous controls", async () => {
    const calls: string[] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string) => {
        calls.push(input);
        return Promise.resolve(
          new Response(JSON.stringify({ items: [], total: 45 }), { status: 200, headers: { "Content-Type": "application/json" } }),
        );
      }),
    );
    renderList();
    await waitFor(() => expect(screen.getByTestId("sandbox-list-pagination")).toBeInTheDocument());
    expect(calls[0]).toBe("/api/v1/sandboxes?status=ACTIVE&page=0&size=20");
    expect(screen.getByRole("button", { name: "Next page" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Previous page" })).toBeDisabled();

    fireEvent.click(screen.getByRole("button", { name: "Next page" }));
    await waitFor(() => expect(calls.some((c) => c.includes("page=1"))).toBe(true));
    await waitFor(() => expect(screen.getByRole("button", { name: "Previous page" })).toBeEnabled());
  });

  it("shows a visible error when archiving fails", async () => {
    const data = {
      items: [{ id: "s1", slug: "pay", name: "Payments", status: "ACTIVE", createdAt: "", updatedAt: "" }],
      total: 1,
    };
    let listServed = false;
    vi.stubGlobal(
      "fetch",
      vi.fn((input: string, init?: RequestInit) => {
        if (init?.method === "POST" && input.endsWith("/archive")) {
          return Promise.resolve(
            new Response(JSON.stringify({ error: { code: "SANDBOX_ARCHIVED", message: "sandbox is already archived", requestId: "r", details: [] } }), { status: 409, headers: { "Content-Type": "application/json" } }),
          );
        }
        if (!listServed) {
          listServed = true;
          return Promise.resolve(new Response(JSON.stringify(data), { status: 200, headers: { "Content-Type": "application/json" } }));
        }
        return Promise.resolve(new Response(JSON.stringify(data), { status: 200, headers: { "Content-Type": "application/json" } }));
      }),
    );
    renderList();
    await waitFor(() => expect(screen.getByTestId("sandbox-list")).toBeInTheDocument());
    screen.getByRole("button", { name: "Archive" }).click();
    await waitFor(() => expect(screen.getByTestId("sandbox-list-error")).toBeInTheDocument());
    expect(screen.getByTestId("sandbox-list-error")).toHaveTextContent("sandbox is already archived");
  });
});
