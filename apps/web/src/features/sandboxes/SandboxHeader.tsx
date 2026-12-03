import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { fetchSandbox } from "@/lib/api";
import { Badge } from "@/components/ui/badge";

export type SandboxTab = "definition" | "requests" | "instances" | "deliveries" | "playground";

const TABS: Array<{ id: SandboxTab; label: string }> = [
  { id: "definition", label: "Definition" },
  { id: "requests", label: "Requests" },
  { id: "instances", label: "Instances" },
  { id: "deliveries", label: "Deliveries" },
  { id: "playground", label: "Playground" },
];

const TAB_PATHS = {
  definition: "/sandboxes/$sandboxId",
  requests: "/sandboxes/$sandboxId/requests",
  instances: "/sandboxes/$sandboxId/instances",
  deliveries: "/sandboxes/$sandboxId/deliveries",
  playground: "/sandboxes/$sandboxId/playground",
} as const;
/** Extracts a displayable message from any thrown error (API shape or native). */
function errorMessage(err: unknown): string {
  const e = err as { message?: unknown } | null;
  if (e && typeof e === "object" && typeof e.message === "string" && e.message.length > 0) {
    return e.message;
  }
  return err instanceof Error ? err.message : "request failed";
}

export function SandboxHeader({ sandboxId, active }: { sandboxId: string; active: SandboxTab }) {
  const sandbox = useQuery({ queryKey: ["sandbox", sandboxId], queryFn: ({ signal }) => fetchSandbox(sandboxId, signal) });

  return (
    <div className="space-y-3">
      <Link to="/" className="text-sm text-muted-foreground underline-offset-4 hover:underline">
        ← All sandboxes
      </Link>
      {sandbox.isError ? (
        <p role="alert" className="text-sm text-destructive" data-testid="sandbox-header-error">
          {errorMessage(sandbox.error)}
        </p>
      ) : (
        <div className="flex items-center gap-3">
          <h1 className="text-2xl font-semibold tracking-tight" data-testid="sandbox-title">
            {sandbox.data?.name ?? "…"}
          </h1>
          {sandbox.data && <Badge variant={sandbox.data.status === "ACTIVE" ? "success" : "secondary"}>{sandbox.data.status}</Badge>}
          {sandbox.data && (
            <span className="font-mono text-xs text-muted-foreground">/s/{sandbox.data.slug}</span>
          )}
        </div>
      )}
      <nav className="flex gap-1 border-b pb-px" aria-label="Sandbox sections">
        {TABS.map((t) => (
          <Link
            key={t.id}
            to={TAB_PATHS[t.id]}
            params={{ sandboxId }}
            aria-current={active === t.id ? "page" : undefined}
            data-testid={`tab-${t.id}`}
            className={
              "rounded-t-md px-3 py-1.5 text-sm " +
              (active === t.id
                ? "border border-b-0 border-input bg-muted font-medium"
                : "text-muted-foreground hover:text-foreground")
            }
          >
            {t.label}
          </Link>
        ))}
      </nav>
    </div>
  );
}
