import * as React from "react";

/**
 * Open items (tabs) and unsaved-change markers for the workbench. Tabs persist per browser tab in
 * sessionStorage (ids only, never credentials or definitions). Dirty flags are set by editors.
 */

export type TabKind = "mock" | "endpoint" | "state" | "webhook";

export type Tab = {
  /** Stable id: `${kind}:${mockId}[:${ref}]` */
  id: string;
  kind: TabKind;
  mockId: string;
  /** Endpoint id (or stable key), state entity type, or webhook name. */
  ref?: string;
  title: string;
  method?: string;
};

type State = { tabs: Tab[]; dirty: Record<string, boolean>; draftChanges: Record<string, number> };

type Ctx = State & {
  openTab: (tab: Tab) => void;
  closeTab: (id: string) => void;
  closeMock: (mockId: string) => void;
  setDirty: (mockId: string, dirty: boolean) => void;
  setDraftChanges: (mockId: string, count: number) => void;
};

const STORAGE_KEY = "mockrift.tabs";
const WorkspaceContext = React.createContext<Ctx | null>(null);

export function tabId(kind: TabKind, mockId: string, ref?: string): string {
  return ref === undefined ? `${kind}:${mockId}` : `${kind}:${mockId}:${ref}`;
}

function load(): Tab[] {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : [];
    return Array.isArray(parsed) ? (parsed as Tab[]).filter((t) => typeof t?.id === "string") : [];
  } catch {
    return [];
  }
}

export function WorkspaceProvider({ children }: { children: React.ReactNode }) {
  const [state, setState] = React.useState<State>(() => ({ tabs: load(), dirty: {}, draftChanges: {} }));

  React.useEffect(() => {
    try {
      sessionStorage.setItem(STORAGE_KEY, JSON.stringify(state.tabs));
    } catch {
      /* tabs are simply not restored after a reload */
    }
  }, [state.tabs]);

  const value = React.useMemo<Ctx>(
    () => ({
      ...state,
      openTab: (tab) =>
        setState((s) => (s.tabs.some((t) => t.id === tab.id)
          ? { ...s, tabs: s.tabs.map((t) => (t.id === tab.id ? { ...t, ...tab } : t)) }
          : { ...s, tabs: [...s.tabs, tab] })),
      closeTab: (id) => setState((s) => ({ ...s, tabs: s.tabs.filter((t) => t.id !== id) })),
      closeMock: (mockId) => setState((s) => ({ ...s, tabs: s.tabs.filter((t) => t.mockId !== mockId) })),
      setDirty: (mockId, dirty) =>
        setState((s) => (!!s.dirty[mockId] === dirty ? s : { ...s, dirty: { ...s.dirty, [mockId]: dirty } })),
      setDraftChanges: (mockId, count) =>
        setState((s) => (s.draftChanges[mockId] === count ? s : { ...s, draftChanges: { ...s.draftChanges, [mockId]: count } })),
    }),
    [state],
  );

  return <WorkspaceContext.Provider value={value}>{children}</WorkspaceContext.Provider>;
}

export function useWorkspace(): Ctx {
  const ctx = React.useContext(WorkspaceContext);
  if (!ctx) throw new Error("useWorkspace outside WorkspaceProvider");
  return ctx;
}
