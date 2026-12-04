import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createRouter, RouterProvider } from "@tanstack/react-router";
import { rootRoute } from "@/routes/__root";
import { indexRoute } from "@/routes/index";
import {
  sandboxDefinitionRoute,
  sandboxDeliveriesRoute,
  sandboxInstancesRoute,
  sandboxPlaygroundRoute,
  sandboxRequestsRoute,
} from "@/routes/sandboxes";
import { settingsRoute } from "@/routes/settings";
import "@/styles/globals.css";

const queryClient = new QueryClient();

const router = createRouter({
  routeTree: rootRoute.addChildren([
    indexRoute,
    sandboxDefinitionRoute,
    sandboxRequestsRoute,
    sandboxInstancesRoute,
    sandboxDeliveriesRoute,
    sandboxPlaygroundRoute,
    settingsRoute,
  ]),
});

declare module "@tanstack/react-router" {
  interface Register {
    router: typeof router;
  }
}

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
);
