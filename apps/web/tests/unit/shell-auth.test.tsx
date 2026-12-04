import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AuthProvider } from "@/shell/auth";
import { SignInPage } from "@/features/auth/SignInPage";
import { useAuth } from "@/shell/auth";
import { setCsrfToken } from "@/lib/session";
import { fetchSandboxes } from "@/lib/api";

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}
const OUT = { authRequired: true, signedIn: false, serverName: "Staging" };
const IN = { authRequired: true, signedIn: true, displayName: "Ada", csrfToken: "c", serverName: "Staging" };

function Gate() {
  const auth = useAuth();
  if (!auth.session) return <p>loading</p>;
  if (auth.session.authRequired && !auth.session.signedIn) return <SignInPage serverName={auth.session.serverName} />;
  return <p>workbench for {auth.session.displayName}</p>;
}

function mount() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={qc}>
      <AuthProvider>
        <Gate />
      </AuthProvider>
    </QueryClientProvider>,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
  setCsrfToken(null);
});

describe("sign-in gate", () => {
  it("shows the sign-in page, says only 'Wrong password.' on a bad password, and clears the field", async () => {
    vi.stubGlobal("fetch", vi.fn(async (_u: string, init?: RequestInit) =>
      init?.method === "POST"
        ? json({ error: { code: "INVALID_CREDENTIALS", message: "the name or password is not correct", requestId: "r", details: [] } }, 401)
        : json(OUT)));
    mount();
    expect(await screen.findByRole("heading", { name: "Sign in to Staging" })).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Your name"), { target: { value: "Ada" } });
    fireEvent.change(screen.getByLabelText("Team password"), { target: { value: "nope-nope-nope" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Wrong password.");
    expect(screen.getByLabelText("Team password")).toHaveValue("");
  });

  it("signs in, remembers the display name, and shows the workbench", async () => {
    vi.stubGlobal("fetch", vi.fn(async (_u: string, init?: RequestInit) => (init?.method === "POST" ? json(IN) : json(OUT))));
    mount();
    fireEvent.change(await screen.findByLabelText("Your name"), { target: { value: "Ada" } });
    fireEvent.change(screen.getByLabelText("Team password"), { target: { value: "right-password-1" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    expect(await screen.findByText("workbench for Ada")).toBeInTheDocument();
    expect(localStorage.getItem("mockrift.displayName")).toBe("Ada");
    expect(JSON.stringify({ ...localStorage })).not.toContain("right-password-1");
  });

  it("restores a live session without asking again", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json(IN)));
    mount();
    expect(await screen.findByText("workbench for Ada")).toBeInTheDocument();
  });

  it("returns to sign-in with an explanation when a call answers 401 mid-session", async () => {
    vi.stubGlobal("fetch", vi.fn(async (url: string) =>
      url.endsWith("/session") ? json(IN) : json({ error: { code: "UNAUTHORIZED", message: "authentication is required", requestId: "r", details: [] } }, 401)));
    mount();
    expect(await screen.findByText("workbench for Ada")).toBeInTheDocument();
    await fetchSandboxes().catch(() => undefined);
    await waitFor(() => expect(screen.getByRole("status")).toHaveTextContent("Your session ended"));
    expect(screen.getByRole("heading", { name: "Sign in to Staging" })).toBeInTheDocument();
  });
});
