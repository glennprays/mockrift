import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, describe, expect, it, vi } from "vitest";
import { NewMockDialog } from "@/features/sandboxes/NewMockDialog";

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}
const TEMPLATES = {
  items: [
    { id: "payment-transfer", title: "Payment transfer", summary: "s1", needsReceiver: true },
    { id: "payout-webhook", title: "Payout with webhook", summary: "s2", needsReceiver: true },
    { id: "card-charge-3ds", title: "Card charge with 3DS", summary: "s3", needsReceiver: false },
    { id: "kyc-check", title: "KYC check", summary: "s4", needsReceiver: false },
    { id: "webhook-only", title: "Webhook only", summary: "s5", needsReceiver: true },
  ],
};
const MOCK = { id: "m1", slug: "pay", name: "Pay", status: "ACTIVE", createdAt: "", updatedAt: "", liveRevision: null, draftRevision: 1, signingSecret: "whsec_ONLYONCE" };

let invalidated = 0;
function mount(mode: "new" | "import" = "new", onCreated = vi.fn()) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  invalidated = 0;
  const original = qc.invalidateQueries.bind(qc);
  qc.invalidateQueries = ((...a: Parameters<typeof original>) => {
    invalidated++;
    return original(...a);
  }) as typeof qc.invalidateQueries;
  render(
    <QueryClientProvider client={qc}>
      <NewMockDialog mode={mode} onClose={vi.fn()} onCreated={onCreated} />
    </QueryClientProvider>,
  );
  return onCreated;
}

function route(over: (url: string, init?: RequestInit) => Response | undefined) {
  const calls: Array<{ url: string; body?: unknown }> = [];
  vi.stubGlobal("fetch", vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, body: init?.body ? JSON.parse(String(init.body)) : undefined });
    const custom = over(url, init);
    if (custom) return custom;
    if (url.endsWith("/templates")) return json(TEMPLATES);
    if (url.includes("/server-info")) return json({ serverName: "Staging", listenerBaseUrl: "https://staging.example.dev" });
    if (url.includes("/slug-check")) {
      const name = decodeURIComponent(url.split("name=")[1]!);
      return json({ slug: name.toLowerCase().replace(/\s+/g, "-"), available: true, suggestion: "" });
    }
    return json({});
  }));
  return calls;
}

afterEach(() => vi.unstubAllGlobals());

describe("new mock dialog", () => {
  it("offers all five templates and shows the address before creating", async () => {
    route(() => undefined);
    mount();
    for (const t of TEMPLATES.items) expect(await screen.findByText(t.title)).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "My Payments" } });
    await waitFor(() => expect(screen.getByTestId("slug-preview")).toHaveTextContent("https://staging.example.dev/s/my-payments"));
  });

  it("asks for a receiver only for templates that send webhooks", async () => {
    route(() => undefined);
    mount();
    await screen.findByText("KYC check");
    expect(screen.getByLabelText(/Webhook receiver URL/)).toBeInTheDocument(); // payment-transfer is preselected
    fireEvent.click(screen.getByLabelText(/KYC check/));
    expect(screen.queryByLabelText(/Webhook receiver URL/)).not.toBeInTheDocument();
  });

  it("reports a taken address with a free suggestion and blocks Create until it changes", async () => {
    route((url) => (url.includes("/slug-check")
      ? json({ slug: "taken", available: false, suggestion: "taken-2" })
      : undefined));
    mount();
    await screen.findByText("KYC check");
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Taken" } });
    expect(await screen.findByRole("alert")).toHaveTextContent("Taken. Try taken-2");
    expect(screen.getByRole("button", { name: "Create" })).toBeDisabled();
  });

  it("creates from the chosen template and shows the signing secret exactly once", async () => {
    const calls = route((url, init) =>
      url.endsWith("/from-template") && init?.method === "POST"
        ? json({ mock: MOCK, warnings: [], problems: [{ pointer: "/webhooks/0/url", code: "RECEIVER_NOT_ALLOWED", message: "receiver host x.test is not on the allowed list." }] }, 201)
        : undefined);
    const onCreated = mount();
    await screen.findByText("KYC check");
    fireEvent.click(screen.getByLabelText(/Payout with webhook/));
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Pay" } });
    fireEvent.change(screen.getByLabelText(/Webhook receiver URL/), { target: { value: "https://x.test/h" } });
    fireEvent.click(screen.getByRole("button", { name: "Create" }));

    expect(await screen.findByTestId("secret-once")).toHaveTextContent("whsec_ONLYONCE");
    expect(calls.find((c) => c.url.endsWith("/from-template"))!.body).toEqual({
      templateId: "payout-webhook", name: "Pay", receiverUrl: "https://x.test/h",
    });
    // the draft problem is shown inline with its pointer
    expect(screen.getByRole("alert", { name: "Problems in the draft" })).toHaveTextContent("/webhooks/0/url");
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain("whsec_");
    // the mock list is not refreshed while the secret is on screen (that could unmount the host screen)
    expect(invalidated).toBe(0);
    fireEvent.click(screen.getByRole("button", { name: "Done" }));
    expect(invalidated).toBeGreaterThan(0);
    expect(onCreated).toHaveBeenCalledWith(expect.objectContaining({ id: "m1" }));
  });

  it("shows a server error without closing and creates nothing on failure", async () => {
    route((url, init) =>
      url.endsWith("/from-template") && init?.method === "POST"
        ? json({ error: { code: "DUPLICATE_SLUG", message: "the address 'pay' is taken; try 'pay-2'", requestId: "r", details: [] } }, 409)
        : undefined);
    mount();
    await screen.findByText("KYC check");
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Pay" } });
    fireEvent.click(screen.getByLabelText(/KYC check/));
    fireEvent.click(screen.getByRole("button", { name: "Create" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("try 'pay-2'");
    expect(screen.queryByTestId("secret-once")).not.toBeInTheDocument();
  });

  it("imports a document in one request and lists what was skipped", async () => {
    const calls = route((url, init) =>
      url.endsWith("/from-import") && init?.method === "POST"
        ? json({ mock: MOCK, warnings: ["Skipped oauth2 security scheme"], problems: [] }, 201)
        : undefined);
    mount("import");
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Pay" } });
    fireEvent.change(screen.getByLabelText(/OpenAPI or Mockrift document/), { target: { value: "openapi: 3.0.3" } });
    fireEvent.click(screen.getByRole("button", { name: "Import" }));
    expect(await screen.findByLabelText("Skipped during import")).toHaveTextContent("oauth2");
    expect(calls.filter((c) => c.url.includes("/drafts"))).toHaveLength(0);
    expect(calls.find((c) => c.url.endsWith("/from-import"))!.body).toMatchObject({ name: "Pay", format: "auto" });
  });
});
