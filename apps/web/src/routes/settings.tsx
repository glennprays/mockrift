import { createRoute } from "@tanstack/react-router";
import { AdminTokenSettings } from "@/features/settings/AdminTokenSettings";
import { AiSettings } from "@/features/settings/AiSettings";
import { rootRoute } from "./__root";

export const settingsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/settings",
  component: () => (
    <section className="space-y-6">
      <h1 className="text-2xl font-semibold tracking-tight">Settings</h1>
      <AdminTokenSettings />
      <AiSettings />
    </section>
  ),
});
