import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { apiError, fetchSandboxes, getAdminToken, setAdminToken } from "@/lib/api";

function ok() {
  return new Response(JSON.stringify({ items: [], total: 0, page: 0, size: 20 }), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  });
}

function sentHeaders(fetchMock: { mock: { calls: Parameters<typeof fetch>[] } }): Headers {
  return new Headers(fetchMock.mock.calls[0]![1]?.headers);
}

beforeEach(() => localStorage.clear());
afterEach(() => vi.unstubAllGlobals());

describe("admin token", () => {
  it("sends a stored token as a Bearer header on management requests", async () => {
    const fetchMock = vi.fn<typeof fetch>(() => Promise.resolve(ok()));
    vi.stubGlobal("fetch", fetchMock);
    setAdminToken("  s3cret  ");
    expect(getAdminToken()).toBe("s3cret");
    await fetchSandboxes();
    expect(sentHeaders(fetchMock).get("Authorization")).toBe("Bearer s3cret");
    expect(String(fetchMock.mock.calls[0]![0])).not.toContain("s3cret");
  });

  it("sends no Authorization header when blank and clears storage", async () => {
    const fetchMock = vi.fn<typeof fetch>(() => Promise.resolve(ok()));
    vi.stubGlobal("fetch", fetchMock);
    setAdminToken("x");
    setAdminToken("   ");
    expect(localStorage.getItem("mockrift.adminToken")).toBeNull();
    await fetchSandboxes();
    expect(sentHeaders(fetchMock).has("Authorization")).toBe(false);
  });

  it("parses the canonical 401 body", async () => {
    const body = { error: { code: "UNAUTHORIZED", message: "a valid admin token is required", requestId: "r", details: [] } };
    const res = new Response(JSON.stringify(body), { status: 401, headers: { "Content-Type": "application/json" } });
    expect((await apiError(res)).code).toBe("UNAUTHORIZED");
  });
});
