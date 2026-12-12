import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { effectSentence, fetchMock, fetchStatus, SaveError, timeLeft, turnOffScenario, turnOnScenario, type MockView, type ScenarioItem } from "@/lib/v2";
import { useAuth } from "@/shell/auth";
import { useWorkspace, type ScenariosTab as Tab } from "@/shell/workspace";
import { DurationMenu, untilFor, type Duration } from "./ScenarioDuration";

/** Every scenario of one mock with what each effect does in a sentence; Edit opens the scenario's own tab. */
export function ScenariosTabView({ tab }: { tab: Tab }) {
  const workspace = useWorkspace();
  const view = useQuery({ queryKey: ["v2", "mock", tab.mockId], queryFn: ({ signal }) => fetchMock(tab.mockId, signal) });
  const status = useQuery({ queryKey: ["v2", "status"], queryFn: ({ signal }) => fetchStatus(signal), refetchInterval: 15000 });
  const mock = view.data;
  return (
    <div className="flex min-h-0 flex-1 flex-col" data-testid="scenarios-tab">
      <div className="flex flex-wrap items-center gap-2 px-4 pt-2.5">
        <span className="text-muted">{mock?.mock.name ?? ""} /</span>
        <b className="font-semibold">Scenarios</b>
        <span className="ml-auto" />
        {mock && (
          <Button variant="default" onClick={() => workspace.newScenario(tab.mockId, mock.currentRevision)}>
            New scenario
          </Button>
        )}
      </div>
      <div className="min-h-0 flex-1 overflow-auto px-4 py-3">
        <p className="mb-3 max-w-[110ch] text-muted">
          A scenario changes how endpoints answer. Send <span className="font-mono text-mono text-ink">Mockrift-Scenario: name</span> to use one for a single call, or turn it on for everyone for a while.
        </p>
        {view.isPending && <p className="text-muted">Loading</p>}
        {view.isError && (
          <p role="alert" className="text-del">
            Could not load this mock.
          </p>
        )}
        {mock && mock.scenarios.length === 0 && <p className="text-muted">No scenarios yet. Press New scenario.</p>}
        <div className="grid max-w-[1000px] gap-3.5">
          {mock?.scenarios.map((s) => (
            <ScenarioBlock key={s.id} mockId={tab.mockId} view={mock} scenario={s} active={status.data?.scenarios.find((a) => a.scenarioId === s.id)} />
          ))}
        </div>
      </div>
    </div>
  );
}

function ScenarioBlock({ mockId, view, scenario, active }: { mockId: string; view: MockView; scenario: ScenarioItem; active?: { by: string; until?: string | null } }) {
  const workspace = useWorkspace();
  const queryClient = useQueryClient();
  const auth = useAuth();
  const [duration, setDuration] = React.useState<Duration>("1h");
  const [error, setError] = React.useState<string | undefined>();
  const open = () => workspace.openScenario({ mockId, itemId: scenario.id!, item: scenario, base: view.currentRevision });
  async function change(on: boolean) {
    setError(undefined);
    try {
      if (on) await turnOnScenario(mockId, scenario.id!, untilFor(duration));
      else await turnOffScenario(mockId, scenario.id!);
      await queryClient.invalidateQueries({ queryKey: ["v2", "status"] });
    } catch (e) {
      setError(e instanceof SaveError ? e.message : "Could not reach the server.");
    }
  }
  const target = (e: ScenarioItem["effects"][number]) => {
    const ep = view.endpoints.find((x) => x.id === e.target.endpointId);
    if (ep) return `${ep.method} ${ep.path}`;
    const res = view.resources.find((r) => r.id === e.target.resourceId);
    return res ? `${res.name} webhooks` : "Removed target";
  };
  return (
    <section className="rounded-base border border-line" aria-label={scenario.name} data-testid={`scenario-block-${scenario.slug}`}>
      <div className="flex flex-wrap items-center gap-x-2.5 gap-y-1.5 border-b border-line px-3 py-2">
        <span className="flex min-w-0 items-baseline gap-2.5">
          <b className="font-semibold">{scenario.name}</b>
          <span className="truncate font-mono text-mono text-muted">{scenario.slug}</span>
        </span>
        <span className="ml-auto flex flex-none items-center gap-2.5 whitespace-nowrap">
          {active ? (
            <>
              <span className="text-accent-line">
                On for everyone, by {active.by}, {timeLeft(active.until)}
              </span>
              <Button size="sm" onClick={() => void change(false)} disabled={auth.offline}>
                Turn off
              </Button>
            </>
          ) : (
            <>
              <span className="sr-only">Off for everyone</span>
              <DurationMenu value={duration} onChange={setDuration} />
              <Button size="sm" onClick={() => void change(true)} disabled={auth.offline}>
                Turn on for everyone
              </Button>
            </>
          )}
        </span>
      </div>
      {scenario.effects.map((e, i) => (
        <div key={e.id ?? i} className="grid grid-cols-[minmax(0,13rem)_minmax(0,1fr)_auto] items-center gap-3 border-b border-line px-3 py-1.5">
          <span className="truncate font-mono text-mono">{target(e)}</span>
          <span>{effectSentence(e, view.endpoints)}</span>
          <Button size="sm" variant="ghost" onClick={open}>
            Edit
          </Button>
        </div>
      ))}
      <button type="button" onClick={open} className="block w-full px-3 py-1.5 text-left text-muted hover:bg-hover hover:text-ink">
        + Add effect
      </button>
      {error && (
        <p role="alert" className="border-t border-line px-3 py-1.5 text-del">
          {error}
        </p>
      )}
    </section>
  );
}
