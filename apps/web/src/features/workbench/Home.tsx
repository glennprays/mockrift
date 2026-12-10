import { Button } from "@/components/ui/button";
import { useWorkspace } from "@/shell/workspace";
import { EndpointTabView } from "./EndpointTab";
import { ResourceTabView } from "./ResourceTab";
import { ScenarioTabView } from "./ScenarioTab";
import { MockTabView } from "./MockTab";

/** The editor area: the active tab, or the four ways in when nothing is open. */
export function Home() {
  const workspace = useWorkspace();
  const tab = workspace.tabs.find((t) => t.id === workspace.active);
  if (tab?.kind === "endpoint") return <EndpointTabView key={tab.id} tab={tab} />;
  if (tab?.kind === "resource") return <ResourceTabView key={tab.id} tab={tab} />;
  if (tab?.kind === "scenario") return <ScenarioTabView key={tab.id} tab={tab} />;
  if (tab?.kind === "mock") return <MockTabView key={tab.id} tab={tab} />;
  return (
    <div className="grid max-w-[560px] content-start gap-3 p-6" data-testid="no-tabs">
      <h1 className="text-title font-semibold">No tabs open</h1>
      <p className="text-muted">Open something from the tree, or start here.</p>
      <div className="flex flex-wrap gap-1.5">
        <Button variant="default" onClick={() => workspace.newEndpoint()}>
          New endpoint
        </Button>
      </div>
    </div>
  );
}
