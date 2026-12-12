import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";

import { Switch } from "@/shell/Switch";
import { PageFrame, PageTable, TableRow } from "@/shell/PageFrame";
import { fetchMock, fetchStatus, listMocks, SaveError, timeLeft, turnOffScenario, turnOnScenario, type ScenarioItem } from "@/lib/v2";
import { useWorkspace } from "@/shell/workspace";
import { DurationMenu, untilFor, type Duration } from "@/features/workbench/ScenarioDuration";

// below the stack breakpoint the table keeps its columns and scrolls sideways, as the preview does
const COLUMNS = "grid-cols-[minmax(0,1.2fr)_minmax(0,1fr)_minmax(0,1.2fr)_minmax(0,1.4fr)_auto] max-stack:min-w-[720px]";

/** Every scenario on the server with its mock, header value and a switch for everyone. */
export function ScenariosPage() {
  const mocks = useQuery({ queryKey: ["v2", "mocks"], queryFn: ({ signal }) => listMocks(signal) });
  return (
    <PageFrame title="Scenarios" intro="Every scenario on this server. Send its header value to use it for one call, or turn it on for everyone for a while.">
      {mocks.isPending && <p className="text-muted">Loading</p>}
      {mocks.isSuccess && mocks.data.items.length === 0 && <p className="text-muted">No mocks yet.</p>}
      <PageTable label="Scenarios" columns={COLUMNS} head={["Scenario", "Mock", "Header value", "Now", "For everyone"]}>
        {mocks.data?.items.map((m) => <MockRows key={m.id} mockId={m.id} mockName={m.name} />)}
      </PageTable>
    </PageFrame>
  );
}

function MockRows({ mockId, mockName }: { mockId: string; mockName: string }) {
  const view = useQuery({ queryKey: ["v2", "mock", mockId], queryFn: ({ signal }) => fetchMock(mockId, signal) });
  const status = useQuery({ queryKey: ["v2", "status"], queryFn: ({ signal }) => fetchStatus(signal), refetchInterval: 15000 });
  return (
    <>
      {view.data?.scenarios.map((s) => (
        <ScenarioRow key={s.id} scenario={s} mockId={mockId} mockName={mockName} revision={view.data.currentRevision} active={status.data?.scenarios.find((a) => a.scenarioId === s.id)} />
      ))}
    </>
  );
}

function ScenarioRow({ scenario, mockId, mockName, revision, active }: { scenario: ScenarioItem; mockId: string; mockName: string; revision: number; active?: { by: string; until?: string | null } }) {
  const queryClient = useQueryClient();
  const workspace = useWorkspace();
  const navigate = useNavigate();
  const [duration, setDuration] = React.useState<Duration>("1h");
  const [error, setError] = React.useState<string | undefined>();
  async function toggle(on: boolean) {
    setError(undefined);
    try {
      if (on) await turnOnScenario(mockId, scenario.id!, untilFor(duration));
      else await turnOffScenario(mockId, scenario.id!);
      await queryClient.invalidateQueries({ queryKey: ["v2", "status"] });
    } catch (e) {
      setError(e instanceof SaveError ? e.message : "Could not reach the server.");
    }
  }
  return (
    <TableRow columns={COLUMNS} testId={`scenario-${scenario.slug}`}>
      <button
        type="button"
        className="truncate text-left hover:underline"
        onClick={() => {
          workspace.openScenario({ mockId, itemId: scenario.id!, item: scenario, base: revision });
          void navigate({ to: "/" });
        }}
      >
        {scenario.name}
      </button>
      <span className="truncate text-muted">{mockName}</span>
      <span className="truncate font-mono text-mono">{scenario.slug}</span>
      <span className={active ? "text-accent-line" : "text-muted"}>{active ? `On, by ${active.by}, ${timeLeft(active.until)}` : "By header only"}</span>
      <span className="flex items-center gap-2">
        {!active && <DurationMenu value={duration} onChange={setDuration} />}
        <Switch checked={!!active} onChange={(on) => void toggle(on)} label={`${scenario.name} for everyone`} />
      </span>
      {error && (
        <span role="alert" className="col-span-full text-small text-del">
          {error}
        </span>
      )}
    </TableRow>
  );
}
