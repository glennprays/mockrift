import { createRootRoute, Link, Outlet } from "@tanstack/react-router";

export const rootRoute = createRootRoute({
  component: () => (
    <main className="mx-auto max-w-3xl px-4 py-10">
      <nav aria-label="Main" className="mb-6 flex gap-4 text-sm">
        <Link to="/" className="underline-offset-4 hover:underline">
          Sandboxes
        </Link>
        <Link to="/settings" data-testid="nav-settings" className="underline-offset-4 hover:underline">
          Settings
        </Link>
      </nav>
      <Outlet />
    </main>
  ),
});
