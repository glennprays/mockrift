import * as React from "react";

import { signIn } from "@/lib/api";
import { rememberName, rememberedName } from "@/lib/session";
import { useAuth } from "@/shell/auth";
import { Wordmark } from "@/shell/icons";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

/** One team password plus a display name that labels this person's actions in Activity. */
export function SignInPage({ serverName }: { serverName: string }) {
  const auth = useAuth();
  const [name, setName] = React.useState(rememberedName);
  const [password, setPassword] = React.useState("");
  const [error, setError] = React.useState<string | null>(null);
  const [busy, setBusy] = React.useState(false);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const session = await signIn(name.trim(), password);
      rememberName(name.trim());
      setPassword("");
      auth.markSignedIn(session);
    } catch (err) {
      const e2 = err as { code?: string; message?: string };
      setPassword("");
      setError(
        e2.code === "INVALID_CREDENTIALS"
          ? "Wrong password."
          : e2.code === "TOO_MANY_ATTEMPTS"
            ? "Too many attempts. Wait a minute and try again."
            : e2.code === "NO_TEAM_PASSWORD"
              ? "This server has no team password yet. Ask the server operator."
              : (e2.message ?? "Could not sign in."),
      );
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="grid min-h-dvh place-items-center bg-bg p-4">
      <form onSubmit={submit} className="grid w-full max-w-[320px] gap-3" aria-labelledby="signin-title">
        <Wordmark />
        <h1 id="signin-title" className="text-title font-semibold">
          Sign in to {serverName}
        </h1>
        {auth.expired && (
          <p className="text-muted" role="status">
            Your session ended. Sign in again; unsaved edits are kept.
          </p>
        )}
        <label className="grid gap-1 text-muted">
          Your name
          <Input value={name} onChange={(e) => setName(e.target.value)} autoComplete="nickname" maxLength={64} required />
        </label>
        <label className="grid gap-1 text-muted">
          Team password
          <Input
            type="password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            autoComplete="current-password"
            required
          />
        </label>
        {error && (
          <p role="alert" className="text-del">
            {error}
          </p>
        )}
        <Button type="submit" variant="default" disabled={busy || name.trim() === "" || password === ""} className="justify-self-start">
          {busy ? "Signing in" : "Sign in"}
        </Button>
        <p className="text-muted">Your name is shown in the activity log. There is one password for the team.</p>
      </form>
    </main>
  );
}
