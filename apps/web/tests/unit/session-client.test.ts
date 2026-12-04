import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { apiFetch, fetchSandboxes, fetchSession, signIn, signOut } from "@/lib/api";
import { getCsrfToken, onSessionExpired, setCsrfToken } from "@/lib/session";

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}
const SESSION = { authRequired: true, signedIn: true, displayName: "Ada", csrfToken: "csrf-1", serverName: "Staging" };

beforeEach(() => setCsrfToken(null));
afterEach(() => vi.unstubAllGlobals());

describe("browser session client", () => {
  it("sends cookies, never an Authorization header, and CSRF only on writes", async () => {
    const calls: Array<{ url: string; init: RequestInit }> = [];
    vi.stubGlobal("fetch", vi.fn(async (url: string, init: RequestInit = {}) => {
      calls.push({ url, init });
      return init.method === "POST" && url.endsWith("/session") ? json(SESSION) : json({ items: [], total: 0 });
    }));
    await signIn("Ada", "pw");
    expect(getCsrfToken()).toBe("csrf-1");
    await fetchSandboxes();
    await apiFetch("/api/v1/sandboxes", { method: "POST", body: "{}" });
    const [, get, post] = calls;
    expect(new Headers(get!.init.headers).has("X-CSRF-Token")).toBe(false);
    expect(new Headers(post!.init.headers).get("X-CSRF-Token")).toBe("csrf-1");
    for (const c of calls) {
      expect(new Headers(c.init.headers).has("Authorization")).toBe(false);
      expect(c.init.credentials).toBe("same-origin");
    }
  });

  it("keeps no credential in browser storage", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json(SESSION)));
    await signIn("Ada", "super-secret-password");
    await fetchSession();
    const dump = JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage });
    expect(dump).not.toContain("super-secret-password");
    expect(dump).not.toContain("csrf-1");
  });

  it("announces expiry when a call made while signed in answers 401, but not before sign-in", async () => {
    const expired = vi.fn();
    const off = onSessionExpired(expired);
    vi.stubGlobal("fetch", vi.fn(async () => json({ error: { code: "UNAUTHORIZED", message: "x", requestId: "r", details: [] } }, 401)));
    await expect(fetchSandboxes()).rejects.toMatchObject({ code: "UNAUTHORIZED" });
    expect(expired).not.toHaveBeenCalled();
    setCsrfToken("csrf-1");
    await expect(fetchSandboxes()).rejects.toMatchObject({ code: "UNAUTHORIZED" });
    expect(expired).toHaveBeenCalledTimes(1);
    expect(getCsrfToken()).toBeNull();
    off();
  });

  it("drops the CSRF token on sign-out", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response(null, { status: 204 })));
    setCsrfToken("csrf-1");
    await signOut();
    expect(getCsrfToken()).toBeNull();
  });

  it("restores the CSRF token from GET /session after a reload", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json(SESSION)));
    await fetchSession();
    expect(getCsrfToken()).toBe("csrf-1");
    vi.stubGlobal("fetch", vi.fn(async () => json({ authRequired: true, signedIn: false, serverName: "Staging" })));
    await fetchSession();
    expect(getCsrfToken()).toBeNull();
  });
});
