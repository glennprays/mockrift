import { useWorkspace } from "@/shell/workspace";
import { EndpointTabView } from "./EndpointTab";
import { ResourceTabView } from "./ResourceTab";
import { ScenarioTabView } from "./ScenarioTab";
import { MockTabView } from "./MockTab";
import { ScenariosTabView } from "./ScenariosTab";
import { ImportTabView } from "./ImportTab";
import { StartScreen } from "./StartScreen";

/** The editor area: the active tab, or the four ways in when nothing is open. */
export function Home() {
  const workspace = useWorkspace();
  const tab = workspace.tabs.find((t) => t.id === workspace.active);
  if (tab?.kind === "endpoint") return <EndpointTabView key={tab.id} tab={tab} />;
  if (tab?.kind === "resource") return <ResourceTabView key={tab.id} tab={tab} />;
  if (tab?.kind === "scenario") return <ScenarioTabView key={tab.id} tab={tab} />;
  if (tab?.kind === "mock") return <MockTabView key={tab.id} tab={tab} />;
  if (tab?.kind === "scenarios") return <ScenariosTabView key={tab.id} tab={tab} />;
  if (tab?.kind === "import") return <ImportTabView key={tab.id} tab={tab} />;
  return <StartScreen />;
}
