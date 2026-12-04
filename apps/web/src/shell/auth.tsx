import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";

import { fetchSession, signOut as signOutRequest, type Session } from "@/lib/api";
import { onSessionExpired } from "@/lib/session";

type AuthCtx = {
  session: Session | null;
  /** True once a signed-in session ended (expiry, password change, signed out elsewhere). */
  expired: boolean;
  /** The server could not be reached; the last known session is kept so editing continues. */
  offline: boolean;
  refresh: () => Promise<void>;
  signOut: () => Promise<void>;
  markSignedIn: (s: Session) => void;
};

const AuthContext = React.createContext<AuthCtx | null>(null);

/** Restores the session on load and tracks expiry. Unsaved edits live in editor state and survive an expiry. */
export function AuthProvider({ children }: { children: React.ReactNode }) {
  const queryClient = useQueryClient();
  const query = useQuery({
    queryKey: ["session"],
    queryFn: ({ signal }) => fetchSession(signal),
    retry: false,
    staleTime: Infinity,
  });
  const [expired, setExpired] = React.useState(false);
  const [override, setOverride] = React.useState<Session | null>(null);
  const serverName = React.useRef("Mockrift");

  React.useEffect(
    () =>
      onSessionExpired(() => {
        setExpired(true);
        setOverride({ authRequired: true, signedIn: false, serverName: serverName.current });
      }),
    [],
  );

  const session = override ?? query.data ?? null;
  React.useEffect(() => {
    if (session?.serverName) serverName.current = session.serverName;
  }, [session?.serverName]);

  const value = React.useMemo<AuthCtx>(
    () => ({
      session,
      expired,
      offline: query.isError,
      refresh: async () => {
        setExpired(false);
        setOverride(null);
        await queryClient.invalidateQueries({ queryKey: ["session"] });
      },
      signOut: async () => {
        await signOutRequest();
        setExpired(false);
        setOverride({ authRequired: true, signedIn: false, serverName: session?.serverName ?? "Mockrift" });
        queryClient.removeQueries({ predicate: (q) => q.queryKey[0] !== "session" });
      },
      markSignedIn: (s) => {
        setExpired(false);
        setOverride(s);
        queryClient.setQueryData(["session"], s);
      },
    }),
    [session, expired, query.isError, queryClient],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthCtx {
  const ctx = React.useContext(AuthContext);
  if (!ctx) throw new Error("useAuth outside AuthProvider");
  return ctx;
}
