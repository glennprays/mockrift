import { createRoute } from "@tanstack/react-router";
import { SandboxHeader } from "@/features/sandboxes/SandboxHeader";
import { RevisionEditor } from "@/features/revision-editor/RevisionEditor";
import { RequestLog } from "@/features/request-log/RequestLog";
import { Instances } from "@/features/instances/Instances";
import { Deliveries } from "@/features/deliveries/Deliveries";
import { Playground } from "@/features/playground/Playground";
import { rootRoute } from "./__root";

export const sandboxDefinitionRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/sandboxes/$sandboxId",
  component: function SandboxDefinition() {
    const { sandboxId } = sandboxDefinitionRoute.useParams();
    return (
      <section className="space-y-4">
        <SandboxHeader sandboxId={sandboxId} active="definition" />
        <RevisionEditor sandboxId={sandboxId} />
      </section>
    );
  },
});

export const sandboxRequestsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/sandboxes/$sandboxId/requests",
  component: function SandboxRequests() {
    const { sandboxId } = sandboxRequestsRoute.useParams();
    return (
      <section className="space-y-4">
        <SandboxHeader sandboxId={sandboxId} active="requests" />
        <RequestLog sandboxId={sandboxId} />
      </section>
    );
  },
});

export const sandboxPlaygroundRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/sandboxes/$sandboxId/playground",
  component: function SandboxPlayground() {
    const { sandboxId } = sandboxPlaygroundRoute.useParams();
    return (
      <section className="space-y-4">
        <SandboxHeader sandboxId={sandboxId} active="playground" />
        <Playground sandboxId={sandboxId} />
      </section>
    );
  },
});

export const sandboxInstancesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/sandboxes/$sandboxId/instances",
  component: function SandboxInstances() {
    const { sandboxId } = sandboxInstancesRoute.useParams();
    return (
      <section className="space-y-4">
        <SandboxHeader sandboxId={sandboxId} active="instances" />
        <Instances sandboxId={sandboxId} />
      </section>
    );
  },
});

export const sandboxDeliveriesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/sandboxes/$sandboxId/deliveries",
  component: function SandboxDeliveries() {
    const { sandboxId } = sandboxDeliveriesRoute.useParams();
    return (
      <section className="space-y-4">
        <SandboxHeader sandboxId={sandboxId} active="deliveries" />
        <Deliveries sandboxId={sandboxId} />
      </section>
    );
  },
});
