import { createRootRoute, createRoute, createRouter, Navigate } from "@tanstack/react-router";

import { useAuth } from "@/shell/auth";
import { Shell } from "@/shell/Shell";
import { WorkspaceProvider } from "@/shell/workspace";
import { SignInPage } from "@/features/auth/SignInPage";
import { Home } from "@/features/workbench/Home";
import { TrafficPage } from "@/features/traffic/TrafficPage";
import { ScenariosPage } from "@/features/scenarios/ScenariosPage";
import { ActivityPage } from "@/features/activity/ActivityPage";
import { SettingsPage } from "@/features/settings/SettingsPage";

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
const indexRoute = createRoute({ getParentRoute: () => rootRoute, path: "/", component: Home });
const trafficRoute = createRoute({ getParentRoute: () => rootRoute, path: "/traffic", component: TrafficPage });
const scenariosRoute = createRoute({ getParentRoute: () => rootRoute, path: "/scenarios", component: ScenariosPage });
const activityRoute = createRoute({ getParentRoute: () => rootRoute, path: "/activity", component: ActivityPage });
const settingsRoute = createRoute({ getParentRoute: () => rootRoute, path: "/settings", component: SettingsPage });
const signInRoute = createRoute({ getParentRoute: () => rootRoute, path: "/sign-in", component: () => <Navigate to="/" replace /> });

const routeTree = rootRoute.addChildren([indexRoute, trafficRoute, scenariosRoute, activityRoute, settingsRoute, signInRoute]);

export const router = createRouter({ routeTree });

declare module "@tanstack/react-router" {
  interface Register {
    router: typeof router;
  }
}
