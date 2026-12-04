import * as React from "react";
import { createRootRoute, createRoute, createRouter, Navigate, useNavigate, useParams } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";

import { fetchSandbox, fetchSandboxes } from "@/lib/api";
import { useAuth } from "@/shell/auth";
import { Shell } from "@/shell/Shell";
import { WorkspaceProvider, useWorkspace, tabId } from "@/shell/workspace";
import { SignInPage } from "@/features/auth/SignInPage";
import { MockPage } from "@/features/sandboxes/MockPage";
import { NewMockDialog } from "@/features/sandboxes/NewMockDialog";
import { TrafficPage } from "@/features/traffic/TrafficPage";
import { FaultsPage } from "@/features/faults/FaultsPage";
import { ActivityPage } from "@/features/activity/ActivityPage";
import { SettingsPage } from "@/features/settings/SettingsPage";
import { Button } from "@/components/ui/button";

/** Session gate: restore the session, show sign-in when one is required, otherwise the workbench. */
function Root() {
  const auth = useAuth();
  if (auth.session === null) {
    return auth.offline ? (
      <main className="grid min-h-dvh place-items-center p-4">
        <p role="alert" className="text-del">
          Could not reach the server.
        </p>
      </main>
    ) : (
      <main className="grid min-h-dvh place-items-center p-4">
        <p className="text-muted">Loading</p>
      </main>
    );
  }
  if (auth.session.authRequired && !auth.session.signedIn) {
    return <SignInPage serverName={auth.session.serverName} />;
  }
  return (
    <WorkspaceProvider>
      <Shell />
    </WorkspaceProvider>
  );
}

const rootRoute = createRootRoute({ component: Root });

function Start() {
  const mocks = useQuery({ queryKey: ["sandboxes", "tree"], queryFn: ({ signal }) => fetchSandboxes("ACTIVE", 0, 100, signal) });
  const [creating, setCreating] = React.useState<"new" | "import" | null>(null);
  const workspace = useWorkspace();
  const navigate = useNavigate();
  if (mocks.isPending) return <p className="p-3.5 text-muted">Loading mocks</p>;
  if (mocks.isError) {
    return (
      <p className="p-3.5 text-del" role="alert">
        Could not load mocks.
      </p>
    );
  }
  if (mocks.data.items.length > 0) {
    return <p className="p-3.5 text-muted">Pick a mock in the tree, or press New.</p>;
  }
  return (
    <div className="grid max-w-[520px] gap-3 p-6" data-testid="no-mocks">
      <h1 className="text-title font-semibold">No mocks yet.</h1>
      <p className="text-muted">Create a mock by name, or import an OpenAPI file. Then publish it, copy its URL and watch your app call it.</p>
      <div className="flex gap-1.5">
        <Button variant="default" onClick={() => setCreating("new")}>
          New mock
        </Button>
        <Button onClick={() => setCreating("import")}>Import</Button>
      </div>
      {creating && (
        <NewMockDialog
          mode={creating}
          onClose={() => setCreating(null)}
          onCreated={(m) => {
            setCreating(null);
            workspace.openTab({ id: tabId("mock", m.id), kind: "mock", mockId: m.id, title: m.name });
            void navigate({ to: "/mocks/$mockId", params: { mockId: m.id } });
          }}
        />
      )}
    </div>
  );
}

const indexRoute = createRoute({ getParentRoute: () => rootRoute, path: "/", component: Start });

function MockRoute() {
  const { mockId } = useParams({ strict: false }) as { mockId: string };
  const workspace = useWorkspace();
  const { openTab } = workspace;
  const mock = useQuery({ queryKey: ["sandbox", mockId], queryFn: ({ signal }) => fetchSandbox(mockId, signal) });
  React.useEffect(() => {
    if (mock.data) openTab({ id: tabId("mock", mockId), kind: "mock", mockId, title: mock.data.name });
  }, [mock.data, mockId, openTab]);
  return <MockPage key={mockId} mockId={mockId} />;
}

const mockRoute = createRoute({ getParentRoute: () => rootRoute, path: "/mocks/$mockId", component: MockRoute });
const endpointRoute = createRoute({ getParentRoute: () => rootRoute, path: "/mocks/$mockId/endpoints/$endpointRef", component: MockRoute });
const trafficRoute = createRoute({ getParentRoute: () => rootRoute, path: "/traffic", component: TrafficPage });
const faultsRoute = createRoute({ getParentRoute: () => rootRoute, path: "/faults", component: FaultsPage });
const activityRoute = createRoute({ getParentRoute: () => rootRoute, path: "/activity", component: ActivityPage });
const settingsRoute = createRoute({ getParentRoute: () => rootRoute, path: "/settings", component: SettingsPage });
const signInRoute = createRoute({ getParentRoute: () => rootRoute, path: "/sign-in", component: () => <Navigate to="/" replace /> });

/** Old deep links keep working: /sandboxes/{id}[/requests|instances|deliveries|playground] opens the mock. */
function LegacyMock() {
  const { sandboxId } = useParams({ strict: false }) as { sandboxId: string };
  return <Navigate to="/mocks/$mockId" params={{ mockId: sandboxId }} replace />;
}
const legacyRoutes = ["", "/requests", "/instances", "/deliveries", "/playground"].map((suffix) =>
  createRoute({ getParentRoute: () => rootRoute, path: `/sandboxes/$sandboxId${suffix}`, component: LegacyMock }),
);

const routeTree = rootRoute.addChildren([
  indexRoute,
  mockRoute,
  endpointRoute,
  trafficRoute,
  faultsRoute,
  activityRoute,
  settingsRoute,
  signInRoute,
  ...legacyRoutes,
]);

export const router = createRouter({ routeTree });

declare module "@tanstack/react-router" {
  interface Register {
    router: typeof router;
  }
}
