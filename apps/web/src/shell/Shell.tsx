import * as React from "react";
import { Link, Outlet, useRouterState } from "@tanstack/react-router";

import { isDirtyTab, useWorkspace, type Tab } from "./workspace";
import { useAuth } from "./auth";
import { methodClass, methodShort } from "@/lib/format";
import { cn } from "@/lib/utils";
import { MockTree } from "./MockTree";
import { AgentPanel } from "@/features/agent/AgentPanel";
import { ActivityIcon, AgentIcon, FaultsIcon, MocksIcon, SettingsIcon, TrafficIcon, Wordmark } from "./icons";

type View = "mocks" | "traffic" | "scenarios" | "activity" | "settings";

const RAIL: Array<{ view: View; label: string; to: string; Icon: () => React.ReactElement; end?: boolean }> = [
  { view: "mocks", label: "Mocks", to: "/", Icon: MocksIcon },
  { view: "traffic", label: "Traffic", to: "/traffic", Icon: TrafficIcon },
  { view: "scenarios", label: "Scenarios", to: "/scenarios", Icon: FaultsIcon },
  { view: "activity", label: "Activity", to: "/activity", Icon: ActivityIcon },
  { view: "settings", label: "Settings", to: "/settings", Icon: SettingsIcon, end: true },
];

function viewOf(pathname: string): View {
  if (pathname.startsWith("/traffic")) return "traffic";
  if (pathname.startsWith("/scenarios")) return "scenarios";
  if (pathname.startsWith("/activity")) return "activity";
  if (pathname.startsWith("/settings")) return "settings";
  return "mocks";
}

/** Workbench frame: top bar, rail, tree, tabs and editor (Outlet), agent, tools, status bar. */
export function Shell() {
  useLiveEvents();
  const auth = useAuth();
  const workspace = useWorkspace();
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const view = viewOf(pathname);
  const [agentOn, setAgentOn] = React.useState(() => window.matchMedia?.("(min-width: 1181px)").matches ?? true);
  const full = view !== "mocks";
  const active = workspace.tabs.find((t) => t.id === workspace.active);

  // "Describe it to the agent" shows the panel (state follows the request while rendering) and then puts the cursor in its composer.
  const [seenFocus, setSeenFocus] = React.useState(workspace.agentFocus);
  if (seenFocus !== workspace.agentFocus) {
    setSeenFocus(workspace.agentFocus);
    setAgentOn(true);
  }
  React.useEffect(() => {
    if (workspace.agentFocus === 0) return;
    const t = setTimeout(() => document.getElementById("agent-message")?.focus(), 0);
    return () => clearTimeout(t);
  }, [workspace.agentFocus]);

  // Ctrl+T opens a new endpoint tab, Ctrl+W closes the current one (asks first when it has unsaved changes).
  React.useEffect(() => {
    function onKey(e: KeyboardEvent) {
      if (!(e.ctrlKey || e.metaKey)) return;
      if (e.key.toLowerCase() === "t") {
        e.preventDefault();
        workspace.newEndpoint();
      } else if (e.key.toLowerCase() === "w" && active) {
        e.preventDefault();
        closeWithConfirm(active);
      }
    }
    function closeWithConfirm(tab: Tab) {
      if (isDirtyTab(tab) && !window.confirm("This tab has unsaved changes. Close it anyway?")) return;
      workspace.closeTab(tab.id);
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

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
              (view === v ? "border-accent-line text-ink" : "border-transparent text-muted") +
              (end ? " rail-end mt-auto" : "")
            }
          >
            <Icon />
            {label}
          </Link>
        ))}
      </nav>

      {!full && <MockTree onImport={() => workspace.openImport()} />}

      <main className="w-main grid min-h-0 grid-rows-[auto_minmax(0,1fr)] overflow-hidden">
        {full ? <div /> : <TabStrip />}
        <div className={"flex min-h-0 flex-col overflow-hidden " + (full ? "row-span-2 row-start-1" : "")}>
          <Outlet />
        </div>
      </main>

      {!full && <AgentPanel mockId={active?.mockId ?? undefined} />}

      <div className="w-tools flex flex-col items-center gap-1 border-l border-line bg-bar py-2" role="toolbar" aria-label="Tools" aria-orientation="vertical">
        <button
          type="button"
          aria-label="Agent"
          aria-pressed={agentOn && !full}
          disabled={full}
          onClick={() => setAgentOn((v) => !v)}
          className={"grid size-[30px] place-items-center rounded-base hover:bg-hover hover:text-ink disabled:opacity-40 " + (agentOn && !full ? "bg-field text-ink" : "text-muted")}
        >
          <AgentIcon />
        </button>
      </div>

      <footer className="w-foot flex items-center gap-4 overflow-hidden border-t border-line bg-bar px-3 text-[12px] whitespace-nowrap text-muted">
        {auth.offline && (
          <span className="text-del" role="status">
            Server unreachable. Editing continues; Send and Save are paused.
          </span>
        )}
        {active?.mockId && <MockStatus mockId={active.mockId} />}
        <EveryoneStatus />
        <span data-testid="unsaved-count">{workspace.unsavedCount === 0 ? "No unsaved tabs" : `${workspace.unsavedCount} unsaved tab${workspace.unsavedCount === 1 ? "" : "s"}`}</span>
        <span className="ml-auto">Signed in as {auth.session?.displayName}</span>
        <button type="button" className="text-inherit hover:text-ink" onClick={() => void auth.signOut()}>
          Sign out
        </button>
      </footer>
    </div>
  );
}

import { useQuery } from "@tanstack/react-query";
import { fetchStatus, listMocks, timeLeft } from "@/lib/v2";
import { useLiveEvents } from "./live";

function MockStatus({ mockId }: { mockId: string }) {
  const mocks = useQuery({ queryKey: ["v2", "mocks"], queryFn: ({ signal }) => listMocks(signal) });
  const m = mocks.data?.items.find((x) => x.id === mockId);
  if (!m) return null;
  return (
    <span>
      <b className="font-medium text-ink">{m.name}</b> live, revision {m.currentRevision}
      {m.lastBy ? `, saved by ${m.lastBy}` : ""}
    </span>
  );
}

/** Scenarios on for everyone: the name, who turned them on and the time left, for every signed-in user. */
function EveryoneStatus() {
  const status = useQuery({ queryKey: ["v2", "status"], queryFn: ({ signal }) => fetchStatus(signal), refetchInterval: 15000 });
  const [, tick] = React.useState(0);
  React.useEffect(() => {
    const t = setInterval(() => tick((n) => n + 1), 30000);
    return () => clearInterval(t);
  }, []);
  const items = status.data?.scenarios ?? [];
  if (items.length === 0) return <span data-testid="everyone-status">No scenario on for everyone</span>;
  return (
    <span className="text-accent-line" data-testid="everyone-status">
      {items.map((a) => `${a.scenarioName ?? "A scenario"} on for everyone, by ${a.by}, ${timeLeft(a.until)}`).join("; ")}
    </span>
  );
}

function tabLabel(tab: Tab, mockName: (id: string) => string | undefined): { method: string; text: string } {
  if (tab.kind === "resource") return { method: "", text: tab.draft.name || "New resource" };
  if (tab.kind === "scenario") return { method: "", text: tab.draft.name || "New scenario" };
  if (tab.kind === "mock") return { method: "", text: mockName(tab.mockId) ?? "Mock" };
  if (tab.kind === "scenarios") return { method: "", text: "Scenarios" };
  if (tab.kind === "import") return { method: "", text: "Import" };
  return { method: tab.draft.method, text: tab.draft.name || tab.draft.path || "Untitled endpoint" };
}

function TabStrip() {
  const workspace = useWorkspace();
  const mocks = useQuery({ queryKey: ["v2", "mocks"], queryFn: ({ signal }) => listMocks(signal) });
  const mockName = (id: string) => mocks.data?.items.find((m) => m.id === id)?.name;
  return (
    <div className="flex min-h-[var(--mr-layout-tabs)] items-stretch overflow-x-auto border-b border-line bg-side" role="tablist" aria-label="Open items">
      {workspace.tabs.map((t) => {
        const on = t.id === workspace.active;
        const dirty = isDirtyTab(t);
        const { method, text } = tabLabel(t, mockName);
        return (
          <div key={t.id} className={cn("flex flex-none items-center gap-[7px] border-r border-line pr-2 pl-3 whitespace-nowrap", on ? "bg-bg text-ink shadow-[inset_0_-2px_0_var(--mr-accent-line)]" : "text-muted")}>
            <button type="button" role="tab" aria-selected={on} onClick={() => workspace.activate(t.id)} className="flex items-center gap-[7px] self-stretch">
              {method ? (
                <span className={cn("font-mono text-small font-medium", methodClass(method))}>{methodShort(method)}</span>
              ) : (
                <span className="font-mono text-small font-medium text-muted">{t.kind === "scenario" || t.kind === "scenarios" ? "scn" : t.kind === "mock" ? "mock" : t.kind === "import" ? "imp" : "res"}</span>
              )}
              {text}
              {dirty && <i className="size-1.5 rounded-[1px] bg-muted" title="Unsaved changes" aria-label="Unsaved changes" />}
            </button>
            <button
              type="button"
              aria-label={`Close ${text}`}
              className="grid size-5 place-items-center rounded-[2px] text-faint hover:bg-hover hover:text-ink"
              onClick={() => {
                if (dirty && !window.confirm("This tab has unsaved changes. Close it anyway?")) return;
                workspace.closeTab(t.id);
              }}
            >
              ×
            </button>
          </div>
        );
      })}
      <button type="button" aria-label="New endpoint" onClick={() => workspace.newEndpoint()} className="flex-none px-3 text-muted hover:text-ink">
        +
      </button>
    </div>
  );
}
