import * as React from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
  changeTeamPassword,
  createApiToken,
  fetchApiTokens,
  revokeApiToken,
  signOutEveryone,
} from "@/lib/api";
import { errorText, when } from "@/lib/format";
import { useAuth } from "@/shell/auth";
import { SecretOnce } from "@/shell/SecretOnce";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

/** Team password, signing everyone out, and API tokens for CI. Secrets are shown once and never returned again. */
export function AccessSettings() {
  const auth = useAuth();
  const queryClient = useQueryClient();
  const tokens = useQuery({ queryKey: ["api-tokens"], queryFn: ({ signal }) => fetchApiTokens(signal) });
  const [pw, setPw] = React.useState<{ current: string; next: string } | null>(null);
  const [pwError, setPwError] = React.useState<string | null>(null);
  const [tokenName, setTokenName] = React.useState("");
  const [shown, setShown] = React.useState<{ name: string; secret: string } | null>(null);
  const [note, setNote] = React.useState<string | null>(null);

  const change = useMutation({
    mutationFn: () => changeTeamPassword(pw!.current, pw!.next),
    onSuccess: async () => {
      setPw(null);
      // Changing the password ends every session, this one included.
      await auth.refresh();
    },
    onError: (err) => setPwError(errorText(err)),
  });
  const everyone = useMutation({
    mutationFn: signOutEveryone,
    onSuccess: async () => {
      await auth.refresh();
    },
    onError: (err) => setNote(errorText(err)),
  });
  const create = useMutation({
    mutationFn: () => createApiToken(tokenName.trim()),
    onSuccess: async (res) => {
      setShown({ name: res.token.name, secret: res.secret });
      setTokenName("");
      setNote(null);
      await queryClient.invalidateQueries({ queryKey: ["api-tokens"] });
    },
    onError: (err) => setNote(errorText(err)),
  });
  const revoke = useMutation({
    mutationFn: (id: string) => revokeApiToken(id),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["api-tokens"] }),
    onError: (err) => setNote(errorText(err)),
  });

  const active = (tokens.data?.items ?? []).filter((t) => t.revokedAt == null);

  return (
    <div className="max-w-[980px] border border-line" data-testid="access-settings">
      <div className="grid grid-cols-[200px_1fr_auto] items-center gap-3 border-b border-line px-3 py-2 max-stack:grid-cols-1">
        <span>Team password</span>
        <span className="text-muted">One password for the team. Changing it signs everyone out.</span>
        <Button onClick={() => { setPwError(null); setPw({ current: "", next: "" }); }}>Change</Button>
      </div>
      {pw && (
        <form
          className="grid gap-2 border-b border-line bg-side px-3 py-2.5"
          onSubmit={(e) => {
            e.preventDefault();
            setPwError(null);
            change.mutate();
          }}
        >
          <label className="grid gap-1 text-muted">
            Current password
            <Input type="password" autoComplete="current-password" value={pw.current} onChange={(e) => setPw({ ...pw, current: e.target.value })} required />
          </label>
          <label className="grid gap-1 text-muted">
            New password (at least 12 characters)
            <Input type="password" autoComplete="new-password" minLength={12} value={pw.next} onChange={(e) => setPw({ ...pw, next: e.target.value })} required />
          </label>
          {pwError && (
            <p role="alert" className="text-del">
              {pwError}
            </p>
          )}
          <div className="flex gap-1.5">
            <Button type="submit" variant="default" disabled={change.isPending || pw.next.length < 12 || pw.current === ""}>
              Change password
            </Button>
            <Button onClick={() => setPw(null)}>Cancel</Button>
          </div>
        </form>
      )}
      <div className="grid grid-cols-[200px_1fr_auto] items-center gap-3 border-b border-line px-3 py-2 max-stack:grid-cols-1">
        <span>Signed in now</span>
        <span className="text-muted">You are {auth.session?.displayName ?? "signed in"}.</span>
        <Button
          disabled={everyone.isPending}
          onClick={() => {
            if (window.confirm("Sign everyone out, including you?")) everyone.mutate();
          }}
        >
          Sign everyone out
        </Button>
      </div>
      <div className="grid gap-2 px-3 py-2">
        <div className="grid grid-cols-[200px_1fr] items-center gap-3 max-stack:grid-cols-1">
          <span>API tokens for CI</span>
          <span className="text-muted">
            {tokens.isSuccess ? `${active.length} active token${active.length === 1 ? "" : "s"}` : tokens.isError ? "Could not load tokens" : "Loading tokens"}.
            Send as <span className="font-mono text-mono">Authorization: Bearer</span>. Their actions appear in Activity under the token name.
          </span>
        </div>
        {shown && <SecretOnce label={`API token ${shown.name}`} secret={shown.secret} onDone={() => setShown(null)} />}
        {active.map((t) => (
          <div key={t.id} className="flex items-center gap-3 border-t border-line pt-2" data-testid={`token-${t.name}`}>
            <span className="font-medium">{t.name}</span>
            <span className="font-mono text-mono text-muted">…{t.hint}</span>
            <span className="text-muted">
              by {t.createdBy}, {t.lastUsedAt ? `last used ${when(t.lastUsedAt)}` : "never used"}
            </span>
            <Button
              className="ml-auto"
              aria-label={`Revoke ${t.name}`}
              disabled={revoke.isPending}
              onClick={() => {
                if (window.confirm(`Revoke ${t.name}? Calls using it stop working.`)) revoke.mutate(t.id);
              }}
            >
              Revoke
            </Button>
          </div>
        ))}
        <form
          className="flex gap-1.5 border-t border-line pt-2"
          onSubmit={(e) => {
            e.preventDefault();
            create.mutate();
          }}
        >
          <label className="sr-only" htmlFor="token-name">
            Token name
          </label>
          <Input id="token-name" value={tokenName} onChange={(e) => setTokenName(e.target.value)} placeholder="Token name, for example ci-main" maxLength={64} className="max-w-xs" />
          <Button type="submit" disabled={create.isPending || tokenName.trim() === ""}>
            Create token
          </Button>
        </form>
        {note && (
          <p role="alert" className="text-del">
            {note}
          </p>
        )}
      </div>
    </div>
  );
}
