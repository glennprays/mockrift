import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { Link, Outlet, useNavigate, useParams, useRouterState } from "@tanstack/react-router";

import { fetchFaults, fetchSandbox } from "@/lib/api";
import { isLive, mockStatus } from "@/lib/format";
import { useAuth } from "./auth";
import { useWorkspace, tabId } from "./workspace";
import { MockTree } from "./MockTree";
import { AgentPanel } from "@/features/agent/AgentPanel";
import { ActivityIcon, AgentIcon, CodeIcon, FaultsIcon, InfoIcon, MocksIcon, SettingsIcon, TrafficIcon, Wordmark } from "./icons";

type View = "mocks" | "traffic" | "faults" | "activity" | "settings";

const RAIL: Array<{ view: View; label: string; to: string; Icon: () => React.ReactElement; end?: boolean }> = [
  { view: "mocks", label: "Mocks", to: "/", Icon: MocksIcon },
  { view: "traffic", label: "Traffic", to: "/traffic", Icon: TrafficIcon },
  { view: "faults", label: "Faults", to: "/faults", Icon: FaultsIcon },
  { view: "activity", label: "Activity", to: "/activity", Icon: ActivityIcon },
  { view: "settings", label: "Settings", to: "/settings", Icon: SettingsIcon, end: true },
];

function viewOf(pathname: string): View {
  if (pathname.startsWith("/traffic")) return "traffic";
  if (pathname.startsWith("/faults")) return "faults";
  if (pathname.startsWith("/activity")) return "activity";
  if (pathname.startsWith("/settings")) return "settings";
  return "mocks";
}

/** Workbench frame: top bar, rail, tree, tabs and editor (Outlet), agent, tools, status bar. */
export function Shell() {
  const auth = useAuth();
  const workspace = useWorkspace();
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const params = useParams({ strict: false }) as { mockId?: string };
  const view = viewOf(pathname);
  const [agentOn, setAgentOn] = React.useState(() => window.matchMedia?.("(min-width: 1181px)").matches ?? true);
  const mockId = view === "mocks" ? params.mockId : undefined;

  const mock = useQuery({
    queryKey: ["sandbox", mockId],
    queryFn: ({ signal }) => fetchSandbox(mockId!, signal),
    enabled: mockId != null,
  });

  const full = view !== "mocks";
  const faults = useQuery({ queryKey: ["faults"], queryFn: ({ signal }) => fetchFaults(signal), refetchInterval: 5000 });
  const faultsOn = (faults.data?.items ?? []).filter((f) => f.on).length;
  const changes = mockId ? (workspace.dirty[mockId] ? 1 : 0) : 0;

  return (
    <div className="app" data-agent={agentOn && !full ? "on" : "off"} data-page={full ? "full" : "mocks"}>
      <header className="w-top flex items-center gap-3.5 border-b border-line bg-bar px-3">
        <Wordmark />
        <span className="text-muted">{auth.session?.serverName ?? "Mockrift"}</span>
      </header>

      <nav className="w-rail flex flex-col border-r border-line bg-bar py-1.5" aria-label="Sections">
        {RAIL.map(({ view: v, label, to, Icon, end }) => (
          <Link
            key={v}
            to={to}
            aria-current={view === v ? "true" : undefined}
            className={
              "grid justify-items-center gap-[3px] border-l-2 py-[9px] text-[10.5px] hover:text-ink " +
              (view === v ? "border-accent text-ink" : "border-transparent text-muted") +
              (end ? " rail-end mt-auto" : "")
            }
          >
            <Icon />
            {label}
          </Link>
        ))}
      </nav>

      {!full && <MockTree />}

      <main className="w-main grid min-h-0 grid-rows-[var(--mr-layout-tabs)_minmax(0,1fr)] overflow-hidden">
        {full ? <div /> : <TabStrip activeMockId={mockId} mockName={mock.data?.name} mockStatus={mock.data ? mockStatus(mock.data) : undefined} />}
        <div className={"min-h-0 overflow-hidden " + (full ? "row-span-2 row-start-1" : "")}>
          <Outlet />
        </div>
      </main>

      {!full && <AgentPanel mockId={mockId} />}

      <div className="w-tools flex flex-col items-center gap-1 border-l border-line bg-bar py-2" role="toolbar" aria-label="Tools" aria-orientation="vertical">
        <ToolButton label="Agent" pressed={agentOn && !full} disabled={full} onClick={() => setAgentOn((v) => !v)}>
          <AgentIcon />
        </ToolButton>
        <ToolButton label="Code snippet" disabled>
          <CodeIcon />
        </ToolButton>
        <ToolButton label="About this endpoint" disabled>
          <InfoIcon />
        </ToolButton>
      </div>

      <footer className="w-foot flex items-center gap-4 border-t border-line bg-bar px-3 text-[12px] text-muted">
        {auth.offline && <span className="text-del" role="status">Server unreachable. Editing continues; saving is paused.</span>}
        {mock.data && (
          <span>
            <b className="font-medium text-ink">{mock.data.name}</b> {isLive(mock.data) ? `live, revision ${mock.data.liveRevision}` : mockStatus(mock.data).toLowerCase()}
          </span>
        )}
        <span>{faultsOn === 0 ? "No faults on" : `${faultsOn} fault${faultsOn === 1 ? "" : "s"} on`}</span>
        {mockId && <span>{changes === 0 ? "No unsaved changes" : "Draft has unsaved changes"}</span>}
        <span className="ml-auto">Signed in as {auth.session?.displayName}</span>
        <button type="button" className="text-inherit hover:text-ink" onClick={() => void auth.signOut()}>
          Sign out
        </button>
      </footer>
    </div>
  );
}

function ToolButton({ label, pressed, disabled, onClick, children }: { label: string; pressed?: boolean; disabled?: boolean; onClick?: () => void; children: React.ReactNode }) {
  return (
    <button
      type="button"
      aria-label={label}
      aria-pressed={pressed}
      disabled={disabled}
      onClick={onClick}
      className={"grid size-[30px] place-items-center rounded-base hover:bg-hover hover:text-ink disabled:opacity-40 " + (pressed ? "bg-field text-ink" : "text-muted")}
    >
      {children}
    </button>
  );
}

function TabStrip({ activeMockId, mockName, mockStatus: status }: { activeMockId?: string; mockName?: string; mockStatus?: string }) {
  const workspace = useWorkspace();
  const navigate = useNavigate();
  const tabs = workspace.tabs;

  return (
    <div className="flex items-stretch overflow-hidden border-b border-line bg-side" role="tablist" aria-label="Open items">
      {tabs.length === 0 && <span className="flex items-center px-3 text-muted">Nothing open</span>}
      {tabs.map((t) => {
        const active = t.mockId === activeMockId && t.id === tabId("mock", t.mockId);
        return (
          <div key={t.id} className={"flex items-center gap-[7px] border-r border-line whitespace-nowrap pl-3 " + (active ? "bg-bg text-ink shadow-[inset_0_-2px_0_var(--mr-accent)]" : "text-muted")}>
            <button
              type="button"
              role="tab"
              aria-selected={active}
              className="flex items-center gap-[7px] py-0"
              onClick={() => void navigate({ to: "/mocks/$mockId", params: { mockId: t.mockId } })}
            >
              {t.title}
              {workspace.dirty[t.mockId] && <i className="size-1.5 rounded-[1px] bg-muted" title="Unsaved changes" aria-label="Unsaved changes" />}
            </button>
            <button
              type="button"
              aria-label={`Close ${t.title}`}
              className="px-2 text-faint hover:text-ink"
              onClick={() => {
                workspace.closeTab(t.id);
                if (active) void navigate({ to: "/" });
              }}
            >
              ×
            </button>
          </div>
        );
      })}
      {mockName && status && (
        <div className="ml-auto flex items-center border-l border-line px-3 text-ink">
          {mockName}: {status}
        </div>
      )}
    </div>
  );
}
