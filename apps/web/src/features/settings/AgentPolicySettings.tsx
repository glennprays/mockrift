import * as React from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import { fetchAgentToolSettings, setAgentToolSetting, type AgentToolSetting } from "@/lib/api";
import { errorText } from "@/lib/format";
import { Select } from "@/components/ui/combo";
import { TOOL_SETTINGS_KEY } from "./ai-config";



const MODES = [
  { value: "ask", label: "Ask every time" },
  { value: "allow", label: "Allow" },
];

/** What the agent may do. Reading is always allowed; each change it can make asks first unless allowed here. */
export function AgentPolicySettings() {
  const queryClient = useQueryClient();
  const tools = useQuery({ queryKey: TOOL_SETTINGS_KEY, queryFn: ({ signal }) => fetchAgentToolSettings(signal) });
  const [error, setError] = React.useState<string | null>(null);
  const change = useMutation({
    mutationFn: (v: { tool: string; mode: "ask" | "allow" }) => setAgentToolSetting(v.tool, v.mode),
    onSuccess: async () => {
      setError(null);
      await queryClient.invalidateQueries({ queryKey: TOOL_SETTINGS_KEY });
    },
    onError: (err) => setError(errorText(err)),
  });

  if (tools.isPending) return <p className="text-muted">Loading what the agent may do</p>;
  if (tools.isError) {
    return (
      <p role="alert" className="text-del">
        Could not load what the agent may do.
      </p>
    );
  }
  const items: AgentToolSetting[] = tools.data.items;
  const reads = items.filter((t) => t.kind === "read");
  const acts = items.filter((t) => t.kind === "act");

  return (
    <div className="max-w-[980px]">
      <p className="mb-2 max-w-[80ch] text-muted">
        The agent reads the mock it is opened on without asking. Everything it changes asks first, unless you allow it here. Every change it
        makes is recorded in Activity, allowed or not.
      </p>
      <ul className="border border-line" aria-label="What the agent may do">
        {reads.map((t) => (
          <li key={t.tool} className="flex items-center gap-3 border-b border-line px-3 py-2" data-testid={`tool-${t.tool}`}>
            <span className="mr-auto">{t.label}</span>
            <span className="text-muted">Always allowed</span>
          </li>
        ))}
        {acts.map((t) => (
          <li key={t.tool} className="flex items-center gap-3 border-b border-line px-3 py-2 last:border-b-0" data-testid={`tool-${t.tool}`}>
            <span className="mr-auto">{t.label}</span>
            {t.canAllow ? (
              <Select
                className="w-44"
                label={t.label}
                value={t.mode}
                options={MODES}
                disabled={change.isPending}
                onChange={(mode) => change.mutate({ tool: t.tool, mode: mode as "ask" | "allow" })}
              />
            ) : (
              <span className="text-muted">Always asks</span>
            )}
          </li>
        ))}
      </ul>
      <p className="mt-2 max-w-[80ch] text-muted">Publishing a change that resets state always asks, whatever Publish is set to.</p>
      {error && (
        <p role="alert" className="mt-2 text-del">
          {error}
        </p>
      )}
    </div>
  );
}
