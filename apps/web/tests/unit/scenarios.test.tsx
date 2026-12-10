import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AuthProvider } from "@/shell/auth";
import { WorkspaceProvider } from "@/shell/workspace";
import { Home } from "@/features/workbench/Home";
import { timeLeft } from "@/lib/v2";
import { untilFor } from "@/features/workbench/ScenarioDuration";
import { setCsrfToken } from "@/lib/session";

type Call = { method: string; url: string; body?: unknown };
let calls: Call[] = [];
let active: Array<Record<string, unknown>> = [];
let handlers: Array<(c: Call) => Response | null> = [];
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const err = (status: number, code: string, message: string, details: unknown[] = []) => json({ error: { code, message, requestId: "r", details } }, status);

const EP = { id: "e1", name: "", method: "POST", path: "/transfers", data: { action: "none", resourceId: null, mapping: {}, callbackFrom: "none" }, responses: [{ id: "r1", name: "", status: 201, delayMs: 0, headers: {}, body: null, rule: null }, { id: "r2", name: "", status: 402, delayMs: 0, headers: {}, body: null, rule: { source: "header", name: "X", op: "exists", value: "" } }], idempotency: { mode: "off", header: "Idempotency-Key", ttlSeconds: 86400, conflictStatus: 409 } };
const SC = { id: "s1", name: "Insufficient balance", slug: "insufficient-balance", effects: [{ id: "f1", kind: "use_response", target: { endpointId: "e1" }, params: { responseId: "r2" }, pattern: { type: "always" } }] };
const VIEW = { mock: { id: "m1", slug: "pay", name: "Payments", receivers: [] }, currentRevision: 7, endpoints: [EP], resources: [], scenarios: [SC] };

beforeEach(() => {
  localStorage.clear();
  calls = [];
  active = [];
  handlers = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (u: string, init?: RequestInit) => {
      const c: Call = { method: init?.method ?? "GET", url: u, body: init?.body ? JSON.parse(String(init.body)) : undefined };
      calls.push(c);
      for (const h of handlers) {
        const r = h(c);
        if (r) return r;
      }
      if (u.endsWith("/api/v1/session")) return json({ authRequired: true, signedIn: true, displayName: "Team", csrfToken: "c", serverName: "S" });
      if (u.endsWith("/api/v1/server-info")) return json({ serverName: "S", listenerBaseUrl: "http://m.test" });
      if (u.endsWith("/api/v1/status")) return json({ scenarios: active, now: new Date().toISOString() });
      if (u.endsWith("/api/v1/mocks")) return json({ items: [{ id: "m1", slug: "pay", name: "Payments", currentRevision: 7, updatedAt: "2026-01-01T00:00:00Z", requireAccessKey: false }] });
      if (/\/api\/v1\/mocks\/m1$/.test(u)) return json(VIEW);
      if (c.method === "POST" && u.includes("/activation")) {
        active = [{ id: "a1", mockId: "m1", mockName: "Payments", mockSlug: "pay", scenarioId: "s1", scenarioName: "Insufficient balance", slug: "insufficient-balance", by: "Team", since: new Date().toISOString(), until: (c.body as { until: string | null }).until }];
        return json(active[0]);
      }
      if (c.method === "DELETE" && u.includes("/activation")) {
        active = [];
        return new Response(null, { status: 204 });
      }
      return err(404, "NOT_FOUND", "no handler for " + u);
    }),
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  setCsrfToken(null);
});

function seed(tab: object) {
  localStorage.setItem("mockrift.workbench.v2", JSON.stringify({ active: "t1", tabs: [tab] }));
}
const tab = (over: object = {}) => ({ id: "t1", kind: "scenario", mockId: "m1", itemId: "s1", base: 7, saved: SC, draft: SC, ...over });

function mount() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={qc}>
      <AuthProvider>
        <WorkspaceProvider>
          <Home />
        </WorkspaceProvider>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

describe("scenario tab", () => {
  it("shows the header value derived from the name and the effect in words", async () => {
    seed(tab({ itemId: null, saved: null, draft: { name: "", slug: "", effects: [] } }));
    mount();
    const name = await screen.findByLabelText("Name");
    fireEvent.change(name, { target: { value: "Provider timeout" } });
    expect(screen.getByLabelText("Header value")).toHaveValue("provider-timeout");
    expect(screen.getByText(/No effects yet/)).toBeInTheDocument();
  });

  it("saves new effects with the endpoint, parameters and pattern the person chose", async () => {
    handlers.push((c) => (c.method === "PUT" ? json({ item: (c.body as { item: object }).item, revision: 8, created: false }) : null));
    seed(tab());
    mount();
    const add = await screen.findByRole("button", { name: "+ Add effect" });
    await waitFor(() => expect(add).toBeEnabled());
    fireEvent.click(add);
    const second = await screen.findByRole("group", { name: "Effect 2" });
    expect(within(second).getByRole("combobox", { name: "Effect" })).toHaveTextContent("Fail with a status");
    fireEvent.change(within(second).getByLabelText("Status"), { target: { value: "504" } });
    fireEvent.click(within(second).getByRole("combobox", { name: "Pattern" }));
    fireEvent.click(await screen.findByRole("option", { name: "Every Nth call" }));
    fireEvent.change(within(second).getByLabelText("Pattern number"), { target: { value: "3" } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    await waitFor(() => expect(calls.some((c) => c.method === "PUT")).toBe(true));
    const sent = (calls.find((c) => c.method === "PUT")!.body as { item: { effects: Array<Record<string, unknown>> } }).item.effects[1];
    expect(sent).toMatchObject({ kind: "status", target: { endpointId: "e1" }, params: { status: 504 }, pattern: { type: "every_nth", n: 3 } });
  });

  it("turns a scenario on for everyone with a chosen duration and shows who and the time left", async () => {
    seed(tab());
    mount();
    const box = await screen.findByTestId("everyone");
    fireEvent.click(within(box).getByRole("combobox", { name: "Duration" }));
    fireEvent.click(await screen.findByRole("option", { name: "For 15 minutes" }));
    fireEvent.click(within(box).getByRole("switch", { name: "On for everyone" }));
    await waitFor(() => expect(within(screen.getByTestId("everyone")).getByText(/On for everyone, by Team, \d+ min left/)).toBeInTheDocument());
    const post = calls.find((c) => c.method === "POST" && c.url.includes("/activation"))!;
    const until = new Date((post.body as { until: string }).until).getTime() - Date.now();
    expect(until).toBeGreaterThan(14 * 60_000);
    expect(until).toBeLessThanOrEqual(15 * 60_000);
    fireEvent.click(within(screen.getByTestId("everyone")).getByRole("switch", { name: "On for everyone" }));
    await waitFor(() => expect(within(screen.getByTestId("everyone")).getByText("Turn on for everyone")).toBeInTheDocument());
    expect(calls.some((c) => c.method === "DELETE")).toBe(true);
  });

  it("shows a validation message on the effect that has it", async () => {
    handlers.push((c) => (c.method === "PUT" ? err(422, "VALIDATION", "Pick one of the endpoint's responses.", [{ field: "effects[0].params.responseId", message: "Pick one of the endpoint's responses." }]) : null));
    seed(tab({ draft: { ...SC, name: "Insufficient balance!" } }));
    mount();
    fireEvent.click(await screen.findByRole("button", { name: "Save" }));
    expect(await screen.findByText("Pick one of the endpoint's responses.")).toHaveAttribute("role", "alert");
  });
});

describe("time left and durations", () => {
  it("formats the time left", () => {
    const now = Date.parse("2026-01-01T10:00:00Z");
    expect(timeLeft(null)).toBe("until turned off");
    expect(timeLeft("2026-01-01T10:42:00Z", now)).toBe("42 min left");
    expect(timeLeft("2026-01-01T11:05:00Z", now)).toBe("1 h 5 min left");
    expect(timeLeft("2026-01-01T12:00:00Z", now)).toBe("2 h left");
    expect(timeLeft("2026-01-01T09:00:00Z", now)).toBe("ending");
  });
  it("computes the end for each choice", () => {
    const now = new Date("2026-01-01T10:00:00Z");
    expect(untilFor("forever", now)).toBeNull();
    expect(new Date(untilFor("15m", now)!).getTime() - now.getTime()).toBe(15 * 60_000);
    expect(new Date(untilFor("1h", now)!).getTime() - now.getTime()).toBe(3_600_000);
    expect(new Date(untilFor("day", now)!).getTime()).toBeGreaterThan(now.getTime());
  });
});
