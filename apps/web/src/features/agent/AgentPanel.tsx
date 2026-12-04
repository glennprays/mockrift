import { Link } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";

import { fetchAiSettings, fetchSandbox } from "@/lib/api";

/**
 * Agent panel: scope line, then the conversation. The multi-turn agent with tools and approvals arrives with the
 * agent backend; until then the panel states its scope and whether a model is configured, and offers nothing it cannot do.
 */
export function AgentPanel({ mockId }: { mockId?: string }) {
  const settings = useQuery({ queryKey: ["ai-settings"], queryFn: ({ signal }) => fetchAiSettings(signal) });
  const mock = useQuery({
    queryKey: ["sandbox", mockId],
    queryFn: ({ signal }) => fetchSandbox(mockId!, signal),
    enabled: mockId != null,
  });
  const name = mock.data?.name;

  return (
    <aside className="w-agent flex flex-col overflow-hidden border-l border-line bg-side" aria-label="Agent">
      <div className="flex items-center gap-2 border-b border-line px-3 py-2">
        <b className="mr-auto font-semibold">Agent</b>
        {name && <span className="text-muted">{name}</span>}
      </div>
      <div className="flex flex-1 flex-col gap-3 overflow-auto p-3">
        {name ? (
          <p className="rounded-base border border-line px-2.5 py-2 text-muted" data-testid="agent-scope">
            <b className="font-medium text-ink">Scope: {name}.</b> Reads the definition, traffic and webhooks. Asks before it edits the draft,
            switches a fault, sends a test call, publishes or resets.
          </p>
        ) : (
          <p className="rounded-base border border-line px-2.5 py-2 text-muted" data-testid="agent-scope">
            <b className="font-medium text-ink">No mock open.</b> Open a mock to give the agent its scope.
          </p>
        )}
        {settings.isSuccess && !settings.data.ready && (
          <p className="text-muted" data-testid="agent-no-model">
            Add a model key in <Link to="/settings" className="text-ink underline">Settings</Link> to use the agent. Everything else works without it.
          </p>
        )}
      </div>
    </aside>
  );
}
