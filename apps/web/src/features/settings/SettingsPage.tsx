import { AgentPolicySettings } from "./AgentPolicySettings";
import { ModelsSettings } from "./ModelsSettings";
import { AccessSettings } from "./AccessSettings";
import { ReceiverSettings } from "./ReceiverSettings";
import { AI_DATA_NOTICE } from "./ai-copy";
import { PageFrame } from "@/shell/PageFrame";
import { applyTheme, storedTheme, type Theme } from "@/lib/theme";
import { Button } from "@/components/ui/button";
import * as React from "react";

/** Applies to this Mockrift server. Sections follow the brief's order. */
export function SettingsPage() {
  const [theme, setTheme] = React.useState<Theme>(storedTheme);
  return (
    <PageFrame title="Settings" intro="Applies to this Mockrift server.">
      <h2 className="mt-1 mb-2 font-semibold">Models</h2>
      <p className="mb-2 max-w-[80ch] text-muted">The agent uses your own API keys. A key is stored encrypted on this server and is never shown again.</p>
      <ModelsSettings />
      <h2 className="mt-5 mb-2 font-semibold">What the agent may do</h2>
      <AgentPolicySettings />
      <h2 className="mt-5 mb-2 font-semibold">Data sent to the model</h2>
      <p className="max-w-[80ch] text-muted" data-testid="data-notice">{AI_DATA_NOTICE}</p>
      <h2 className="mt-5 mb-2 font-semibold">Access</h2>
      <AccessSettings />
      <h2 className="mt-5 mb-2 font-semibold">Webhook receivers</h2>
      <ReceiverSettings />
      <h2 className="mt-5 mb-2 font-semibold">Appearance</h2>
      <div className="flex gap-1.5">
        {(["dark", "light"] as const).map((t) => (
          <Button
            key={t}
            variant={theme === t ? "default" : "secondary"}
            aria-pressed={theme === t}
            onClick={() => {
              applyTheme(t);
              setTheme(t);
            }}
          >
            {t === "dark" ? "Dark" : "Light"}
          </Button>
        ))}
      </div>
    </PageFrame>
  );
}
