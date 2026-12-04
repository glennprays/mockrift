import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { useNavigate, useParams } from "@tanstack/react-router";

import { fetchRevision, fetchSandboxes, type Definition, type Sandbox } from "@/lib/api";
import { isLive, methodClass, methodShort, mockStatus } from "@/lib/format";
import { Button } from "@/components/ui/button";
import { useWorkspace, tabId } from "./workspace";
import { NewMockDialog } from "@/features/sandboxes/NewMockDialog";

const PAGE = 100;

/** Flat, searchable tree: mocks, each with its endpoints, state flows and webhooks from the draft (or live revision). */
export function MockTree() {
  const navigate = useNavigate();
  const params = useParams({ strict: false }) as { mockId?: string };
  const workspace = useWorkspace();
  const [search, setSearch] = React.useState("");
  const [expanded, setExpanded] = React.useState<Record<string, boolean>>({});
  const [creating, setCreating] = React.useState<"new" | "import" | null>(null);

  const mocks = useQuery({
    queryKey: ["sandboxes", "tree"],
    queryFn: ({ signal }) => fetchSandboxes("ACTIVE", 0, PAGE, signal),
    refetchInterval: 10_000,
  });

  const items = mocks.data?.items ?? [];
  const term = search.trim().toLowerCase();
  const visible = term === "" ? items : items.filter((m) => `${m.name} ${m.slug}`.toLowerCase().includes(term));

  function open(mock: Sandbox) {
    workspace.openTab({ id: tabId("mock", mock.id), kind: "mock", mockId: mock.id, title: mock.name });
    void navigate({ to: "/mocks/$mockId", params: { mockId: mock.id } });
  }

  return (
    <aside className="w-side flex flex-col overflow-hidden border-r border-line bg-side" aria-label="Mocks">
      <div className="flex items-center gap-1.5 border-b border-line px-2.5 py-2">
        <b className="mr-auto font-semibold">Mocks</b>
        <Button size="sm" onClick={() => setCreating("new")}>
          New
        </Button>
        <Button size="sm" onClick={() => setCreating("import")}>
          Import
        </Button>
      </div>
      <label className="mx-2.5 my-2 block">
        <span className="sr-only">Search mocks</span>
        <input
          type="search"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Search mocks"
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
        {mocks.isSuccess && visible.length === 0 && (
          <p className="px-2.5 py-1.5 text-muted">{term === "" ? "No mocks yet." : "No mock matches."}</p>
        )}
        {visible.map((mock) => (
          <MockNode
            key={mock.id}
            mock={mock}
            selected={params.mockId === mock.id}
            expanded={expanded[mock.id] ?? params.mockId === mock.id}
            onToggle={() => setExpanded((e) => ({ ...e, [mock.id]: !(e[mock.id] ?? params.mockId === mock.id) }))}
            onOpen={() => open(mock)}
            changed={(workspace.draftChanges[mock.id] ?? 0) > 0}
          />
        ))}
      </div>
      {creating && (
        <NewMockDialog
          mode={creating}
          onClose={() => setCreating(null)}
          onCreated={(mock) => {
            setCreating(null);
            open(mock);
          }}
        />
      )}
    </aside>
  );
}

function MockNode({
  mock,
  selected,
  expanded,
  onToggle,
  onOpen,
  changed,
}: {
  mock: Sandbox;
  selected: boolean;
  expanded: boolean;
  onToggle: () => void;
  onOpen: () => void;
  changed: boolean;
}) {
  const revision = mock.draftRevision ?? mock.liveRevision;
  const definition = useQuery({
    queryKey: ["revision", mock.id, revision],
    queryFn: ({ signal }) => fetchRevision(mock.id, revision!, signal),
    enabled: expanded && revision != null,
  });
  const def = (definition.data?.definition ?? null) as Partial<Definition> | null;
  const endpoints = Array.isArray(def?.endpoints) ? def.endpoints : [];
  const entities = def?.entities ?? [];
  const webhooks = def?.webhooks ?? [];

  return (
    <div role="treeitem" aria-expanded={expanded} aria-selected={selected}>
      <div className={"flex items-center gap-[7px] px-2.5 py-[5px] hover:bg-hover " + (selected ? "bg-field" : "")}>
        <button type="button" onClick={onToggle} className="w-2.5 flex-none text-[10px] text-faint" aria-label={expanded ? `Collapse ${mock.name}` : `Expand ${mock.name}`}>
          {expanded ? "▾" : "▸"}
        </button>
        <button type="button" onClick={onOpen} className="flex min-w-0 flex-1 items-center gap-[7px] text-left whitespace-nowrap">
          <span className="truncate">{mock.name}</span>
          {changed && <span className="size-1.5 flex-none bg-muted" title="Unsaved changes" aria-label="Unsaved changes" />}
          <span className={"ml-auto flex-none text-small " + (isLive(mock) ? "text-ink" : "text-muted")}>{mockStatus(mock)}</span>
        </button>
      </div>
      {expanded && (
        <>
          <Group label="Endpoints" />
          {revision == null && <Row indent={2} muted label="No endpoints yet" />}
          {endpoints.map((ep, i) => (
            <button key={ep.id ?? i} type="button" onClick={onOpen} className="flex w-full items-center gap-[7px] py-[5px] pr-2.5 pl-11 whitespace-nowrap hover:bg-hover">
              <span className={"w-[34px] flex-none font-mono text-small font-medium " + methodClass(ep.method)}>{methodShort(ep.method)}</span>
              <span className="truncate">{ep.path}</span>
            </button>
          ))}
          {entities.length > 0 && <Group label="States" />}
          {entities.map((en) => (
            <Row key={en.type} indent={2} tag="flow" label={en.type} onClick={onOpen} />
          ))}
          {webhooks.length > 0 && <Group label="Webhooks" />}
          {webhooks.map((w) => (
            <Row key={w.name} indent={2} tag="hook" label={w.name} onClick={onOpen} />
          ))}
        </>
      )}
    </div>
  );
}

function Group({ label }: { label: string }) {
  return (
    <div className="flex items-center gap-[7px] py-[5px] pr-2.5 pl-[26px] text-muted" role="presentation">
      <span className="w-2.5 flex-none text-[10px] text-faint">▾</span>
      {label}
    </div>
  );
}

function Row({ indent, tag, label, muted, onClick }: { indent: number; tag?: string; label: string; muted?: boolean; onClick?: () => void }) {
  const cls = "flex w-full items-center gap-[7px] py-[5px] pr-2.5 whitespace-nowrap " + (indent === 2 ? "pl-11 " : "pl-[26px] ") + (onClick ? "hover:bg-hover " : "") + (muted ? "text-muted" : "");
  const body = (
    <>
      {tag && <span className="w-[34px] flex-none font-mono text-small font-medium text-muted">{tag}</span>}
      <span className="truncate">{label}</span>
    </>
  );
  return onClick ? (
    <button type="button" onClick={onClick} className={cls}>
      {body}
    </button>
  ) : (
    <div className={cls}>{body}</div>
  );
}
