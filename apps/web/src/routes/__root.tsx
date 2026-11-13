import { createRootRoute, Outlet } from "@tanstack/react-router";

export const rootRoute = createRootRoute({
  component: () => (
    <main className="mx-auto max-w-3xl px-4 py-10">
      <Outlet />
    </main>
  ),
});
