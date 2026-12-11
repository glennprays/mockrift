import * as React from "react";
import { useQuery } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { methodClass, methodShort } from "@/lib/format";
import { cn } from "@/lib/utils";
import { fetchMock, fetchStatus, listMocks, type EndpointItem, type MockSummary, type ResourceItem } from "@/lib/v2";
import { useWorkspace } from "./workspace";

/** Mock, then endpoints grouped under their resource, Other endpoints, Scenarios, Webhooks. */
export function MockTree({ onImport }: { onImport: () => void }) {
  const workspace = useWorkspace();
  const [search, setSearch] = React.useState("");
  const [expanded, setExpanded] = React.useState<Record<string, boolean>>({});
  const mocks = useQuery({ queryKey: ["v2", "mocks"], queryFn: ({ signal }) => listMocks(signal), refetchInterval: 10_000 });
  const items = mocks.data?.items ?? [];
  const term = search.trim().toLowerCase();

  return (
    <aside className="w-side flex flex-col overflow-hidden border-r border-line bg-side" aria-label="Mocks">
      <div className="flex items-center gap-1.5 border-b border-line px-2.5 py-2">
        <b className="mr-auto font-semibold">Mocks</b>
        <Button size="sm" onClick={() => workspace.newEndpoint()} aria-keyshortcuts="Control+T">
          New
        </Button>
        <Button size="sm" onClick={onImport}>
          Import
        </Button>
      </div>
      <label className="mx-2.5 my-2 block">
        <span className="sr-only">Search mocks and endpoints</span>
        <input
          type="search"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Search mocks and endpoints"
          className="w-full rounded-base border border-line bg-bg px-[9px] py-1.5 text-ink placeholder:text-muted"
        />
      </label>
      <div className="overflow-auto pb-2.5" role="tree" aria-label="Mocks">
        {mocks.isPending && <p className="px-2.5 py-1.5 text-muted">Loading mocks</p>}
        {mocks.isError && (
          <p className="px-2.5 py-1.5 text-del" role="alert">
            Could not load mocks.
          </p>
        )}
        {mocks.isSuccess && items.length === 0 && <p className="px-2.5 py-1.5 text-muted">No mocks yet. Press New and write the first endpoint.</p>}
        {items.map((m) => (
          <MockNode
            key={m.id}
            mock={m}
            term={term}
            open={expanded[m.id] ?? true}
            onToggle={() => setExpanded((e) => ({ ...e, [m.id]: !(e[m.id] ?? true) }))}
          />
        ))}
      </div>
    </aside>
  );
}

function MockNode({ mock, term, open, onToggle }: { mock: MockSummary; term: string; open: boolean; onToggle: () => void }) {
  const workspace = useWorkspace();
  const view = useQuery({ queryKey: ["v2", "mock", mock.id], queryFn: ({ signal }) => fetchMock(mock.id, signal), enabled: open });
  const status = useQuery({ queryKey: ["v2", "status"], queryFn: ({ signal }) => fetchStatus(signal), refetchInterval: 15000 });
  const activeIds = new Set((status.data?.scenarios ?? []).filter((a) => a.mockId === mock.id).map((a) => a.scenarioId));
  const onCount = activeIds.size;
  const endpoints = view.data?.endpoints ?? [];
  const resources = view.data?.resources ?? [];
  const scenarios = view.data?.scenarios ?? [];
  const match = (e: EndpointItem) => term === "" || `${e.method} ${e.path} ${e.name}`.toLowerCase().includes(term) || mock.name.toLowerCase().includes(term);
  const grouped = (r: ResourceItem) => endpoints.filter((e) => e.data.resourceId === r.id && match(e));
  const other = endpoints.filter((e) => !e.data.resourceId && match(e));
  const hidden = term !== "" && !mock.name.toLowerCase().includes(term) && view.isSuccess && endpoints.every((e) => !match(e));
  if (hidden) return null;

  function openEndpoint(e: EndpointItem) {
    workspace.openEndpoint({ mockId: mock.id, itemId: e.id!, item: e, base: view.data!.currentRevision });
  }
  const row = (e: EndpointItem, level: string) => {
    const active = workspace.tabs.find((t) => t.id === workspace.active);
    const on = active?.kind === "endpoint" && active.mockId === mock.id && active.itemId === e.id;
    return (
      <button key={e.id} type="button" role="treeitem" aria-selected={on} onClick={() => openEndpoint(e)} className={cn("flex w-full items-center gap-[7px] py-[5px] pr-2.5 whitespace-nowrap hover:bg-hover", level, on && "bg-field shadow-[inset_2px_0_0_var(--mr-accent-line)]")}>
        <span className={cn("w-11 flex-none font-mono text-small font-medium", methodClass(e.method))}>{methodShort(e.method)}</span>
        <span className="truncate">{e.path}</span>
      </button>
    );
  };

  return (
    <div role="treeitem" aria-expanded={open} aria-selected={false}>
      <div className="flex items-center gap-[7px] px-2.5 py-[5px] hover:bg-hover">
        <button type="button" onClick={onToggle} className="w-2.5 flex-none text-[10px] text-faint" aria-label={open ? `Collapse ${mock.name}` : `Expand ${mock.name}`}>
          {open ? "▾" : "▸"}
        </button>
        <button type="button" className="min-w-0 flex-1 truncate text-left" onClick={() => workspace.openMock(mock.id)}>
          {mock.name}
        </button>
        <button
          type="button"
          aria-label={`New resource in ${mock.name}`}
          title="New resource"
          className="flex-none px-1 text-muted hover:text-ink"
          onClick={() => workspace.newResource(mock.id, view.data?.currentRevision ?? mock.currentRevision)}
        >
          +
        </button>
        <span className="flex-none text-[11.5px] text-muted">Live, rev {mock.currentRevision}</span>
      </div>
      {open && view.isSuccess && (
        <>
          {resources.map((r) => (
            <React.Fragment key={r.id}>
              <button
                type="button"
                role="treeitem"
                aria-selected={workspace.tabs.find((t) => t.id === workspace.active)?.itemId === r.id}
                onClick={() => workspace.openResource({ mockId: mock.id, itemId: r.id!, item: r, base: view.data!.currentRevision })}
                className={cn("flex w-full items-center gap-[7px] py-[5px] pr-2.5 pl-[26px] text-left hover:bg-hover", workspace.tabs.find((t) => t.id === workspace.active)?.itemId === r.id && "bg-field shadow-[inset_2px_0_0_var(--mr-accent-line)]")}
              >
                <span className="w-2.5 flex-none text-[10px] text-faint">▾</span>
                <span className="truncate">{r.name}</span>
                <span className="ml-auto text-[11.5px] text-muted">resource</span>
              </button>
              {grouped(r).map((e) => row(e, "pl-11"))}
            </React.Fragment>
          ))}
          {other.length > 0 && (
            <>
              {resources.length > 0 && (
                <div className="flex items-center gap-[7px] py-[5px] pr-2.5 pl-[26px] text-muted">
                  <span className="w-2.5 flex-none text-[10px] text-faint">▾</span>
                  Other endpoints
                </div>
              )}
              {other.map((e) => row(e, resources.length > 0 ? "pl-11" : "pl-[26px]"))}
            </>
          )}
          {endpoints.length === 0 && <p className="py-[5px] pr-2.5 pl-[26px] text-muted">No endpoints yet.</p>}
          <div className="flex items-center gap-[7px] py-[5px] pr-2.5 pl-[26px] text-muted hover:bg-hover hover:text-ink">
            <button type="button" className="flex min-w-0 flex-1 items-center gap-[7px] text-left" onClick={() => workspace.openScenarios(mock.id)}>
              <span className="w-2.5 flex-none text-[10px] text-faint">▾</span>
              Scenarios
              <span className="ml-auto text-[11.5px]">{onCount === 0 ? scenarios.length : `${onCount} on`}</span>
            </button>
            <button type="button" aria-label={`New scenario in ${mock.name}`} title="New scenario" className="px-1 text-muted hover:text-ink" onClick={() => workspace.newScenario(mock.id, view.data!.currentRevision)}>
              +
            </button>
          </div>
          {scenarios.map((sc) => (
            <button
              key={sc.id}
              type="button"
              role="treeitem"
              aria-selected={workspace.tabs.find((t) => t.id === workspace.active)?.itemId === sc.id}
              onClick={() => workspace.openScenario({ mockId: mock.id, itemId: sc.id!, item: sc, base: view.data!.currentRevision })}
              className={cn("flex w-full items-center gap-[7px] py-[5px] pr-2.5 pl-11 text-left whitespace-nowrap hover:bg-hover", workspace.tabs.find((t) => t.id === workspace.active)?.itemId === sc.id && "bg-field shadow-[inset_2px_0_0_var(--mr-accent-line)]")}
            >
              <span className="truncate">{sc.name}</span>
              {activeIds.has(sc.id!) && <span className="ml-auto text-[11.5px] text-accent-line">on</span>}
            </button>
          ))}
          <button type="button" onClick={() => workspace.openMock(mock.id, "webhooks")} className="flex w-full items-center gap-[7px] py-[5px] pr-2.5 pl-[26px] text-left text-muted hover:bg-hover hover:text-ink">
            <span className="w-2.5 flex-none" />
            Webhooks
            <span className="ml-auto text-[11.5px]">{view.data!.mock.receivers.length === 1 ? "1 receiver" : `${view.data!.mock.receivers.length} receivers`}</span>
          </button>
        </>
      )}
    </div>
  );
}
