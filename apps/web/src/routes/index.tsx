import { createRoute } from "@tanstack/react-router";
import { HealthCard } from "@/features/health/HealthCard";
import { SandboxList } from "@/features/sandboxes/SandboxList";
import { rootRoute } from "./__root";

export const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/",
  component: () => (
    <section className="space-y-8">
      <div className="space-y-4">
        <h1 className="text-2xl font-semibold tracking-tight">Mockrift</h1>
        <HealthCard />
      </div>
      <SandboxList />
    </section>
  ),
});
