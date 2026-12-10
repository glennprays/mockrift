import * as React from "react";

import { blankEndpoint, blankResource, type EndpointItem, type ResourceItem } from "@/lib/v2";

/**
 * Open tabs and their unsaved work. An unsaved tab IS the draft: there is no draft or publish on the server.
 * Tabs persist in localStorage so they survive reloads, session expiry and being offline. Only definitions are
 * stored: never credentials, session ids, CSRF tokens or the request typed into Send.
 */

export type EndpointTab = {
  id: string;
  kind: "endpoint";
  /** null until the first Save puts it in a mock. */
  mockId: string | null;
  itemId: string | null;
  /** What the editor shows. */
  draft: EndpointItem;
  /** The last version known to be live (null for a tab that was never saved). */
  saved: EndpointItem | null;
  /** The mock revision this tab's saved version came from; sent as baseRevision. */
  base: number;
  /** "Added by the agent. Not saved yet." or "Filled from an unmatched call ..." */
  note?: { kind: "agent" | "call"; text: string };
};

export type ResourceTab = {
  id: string;
  kind: "resource";
  mockId: string;
  itemId: string | null;
  draft: ResourceItem;
  saved: ResourceItem | null;
  base: number;
};

export type Tab = EndpointTab | ResourceTab;

type State = { tabs: Tab[]; active: string | null };

type Ctx = State & {
  openEndpoint: (init: { mockId: string | null; itemId: string | null; item: EndpointItem; base: number; note?: EndpointTab["note"]; unsaved?: boolean }) => string;
  newEndpoint: (seed?: Partial<EndpointItem>, note?: EndpointTab["note"]) => string;
  openResource: (init: { mockId: string; itemId: string | null; item: ResourceItem; base: number }) => string;
  newResource: (mockId: string, base: number) => string;
  updateResource: (id: string, update: (draft: ResourceItem) => ResourceItem) => void;
  markResourceSaved: (id: string, saved: { itemId: string; item: ResourceItem; base: number }) => void;
  activate: (id: string) => void;
  closeTab: (id: string) => void;
  closeMock: (mockId: string) => void;
  updateDraft: (id: string, update: (draft: EndpointItem) => EndpointItem) => void;
  /** After a successful Save or after loading theirs. */
  markSaved: (id: string, saved: { mockId: string; itemId: string; item: EndpointItem; base: number }) => void;
  isDirty: (tab: Tab) => boolean;
  unsavedCount: number;
};

const STORAGE_KEY = "mockrift.workbench.v2";
const Context = React.createContext<Ctx | null>(null);

let counter = 0;
function newId(): string {
  counter += 1;
  return `t${Date.now().toString(36)}${counter}`;
}

/** Comparable form: server-added bookkeeping and generated ids do not make a tab dirty. */
export function normalize(item: EndpointItem | null): string {
  if (item === null) return "";
  const { touchedRevision: _t, updatedBy: _u, updatedAt: _a, id: _i, ...rest } = item;
  void _t;
  void _u;
  void _a;
  void _i;
  return JSON.stringify({ ...rest, responses: item.responses.map(({ id: _r, ...r }) => (void _r, r)) });
}

function normalizeResource(item: ResourceItem | null): string {
  if (item === null) return "";
  const { id: _i, touchedRevision: _t, ...rest } = item;
  void _i;
  void _t;
  return JSON.stringify({ ...rest, stateChanges: item.stateChanges.map(({ id: _c, ...c }) => (void _c, c)) });
}

export function isDirtyTab(tab: Tab): boolean {
  if (tab.kind === "resource") {
    return tab.itemId === null ? normalizeResource(tab.draft) !== normalizeResource(blankResource()) : normalizeResource(tab.draft) !== normalizeResource(tab.saved);
  }
  if (tab.itemId === null) return normalize(tab.draft) !== normalize(blankEndpoint()) || tab.note?.kind === "agent";
  return normalize(tab.draft) !== normalize(tab.saved);
}

function load(): State {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    const parsed = raw ? (JSON.parse(raw) as Partial<State>) : {};
    const tabs = Array.isArray(parsed.tabs) ? parsed.tabs.filter((t): t is Tab => typeof t?.id === "string" && (t.kind === "endpoint" || t.kind === "resource")) : [];
    const active = typeof parsed.active === "string" && tabs.some((t) => t.id === parsed.active) ? parsed.active : (tabs[0]?.id ?? null);
    return { tabs, active };
  } catch {
    return { tabs: [], active: null };
  }
}

export function WorkspaceProvider({ children }: { children: React.ReactNode }) {
  const [state, setState] = React.useState<State>(load);

  React.useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
    } catch {
      /* storage full or blocked: tabs are simply not restored */
    }
  }, [state]);

  const value = React.useMemo<Ctx>(() => {
    const openEndpoint: Ctx["openEndpoint"] = ({ mockId, itemId, item, base, note, unsaved }) => {
      let id = "";
      setState((s) => {
        const existing = itemId === null ? undefined : s.tabs.find((t) => t.kind === "endpoint" && t.mockId === mockId && t.itemId === itemId);
        if (existing) {
          id = existing.id;
          return { ...s, active: existing.id };
        }
        id = newId();
        const tab: EndpointTab = { id, kind: "endpoint", mockId, itemId, draft: item, saved: unsaved ? null : item, base, note };
        return { tabs: [...s.tabs, tab], active: id };
      });
      return id;
    };
    return {
      ...state,
      openEndpoint,
      newEndpoint: (seed, note) => {
        const id = newId();
        setState((s) => ({
          tabs: [...s.tabs, { id, kind: "endpoint", mockId: null, itemId: null, draft: { ...blankEndpoint(), ...seed }, saved: null, base: 0, note }],
          active: id,
        }));
        return id;
      },
      openResource: ({ mockId, itemId, item, base }) => {
        let id = "";
        setState((s) => {
          const existing = itemId === null ? undefined : s.tabs.find((t) => t.kind === "resource" && t.mockId === mockId && t.itemId === itemId);
          if (existing) {
            id = existing.id;
            return { ...s, active: existing.id };
          }
          id = newId();
          return { tabs: [...s.tabs, { id, kind: "resource", mockId, itemId, draft: item, saved: item, base }], active: id };
        });
        return id;
      },
      newResource: (mockId, base) => {
        const id = newId();
        setState((s) => ({ tabs: [...s.tabs, { id, kind: "resource", mockId, itemId: null, draft: blankResource(), saved: null, base }], active: id }));
        return id;
      },
      updateResource: (id, update) =>
        setState((s) => ({ ...s, tabs: s.tabs.map((t) => (t.id === id && t.kind === "resource" ? { ...t, draft: update(t.draft) } : t)) })),
      markResourceSaved: (id, saved) =>
        setState((s) => ({
          ...s,
          tabs: s.tabs.map((t) => (t.id === id && t.kind === "resource" ? { ...t, itemId: saved.itemId, draft: saved.item, saved: saved.item, base: saved.base } : t)),
        })),
      activate: (id) => setState((s) => (s.tabs.some((t) => t.id === id) ? { ...s, active: id } : s)),
      closeTab: (id) =>
        setState((s) => {
          const at = s.tabs.findIndex((t) => t.id === id);
          if (at < 0) return s;
          const tabs = s.tabs.filter((t) => t.id !== id);
          const active = s.active === id ? (tabs[Math.min(at, tabs.length - 1)]?.id ?? null) : s.active;
          return { tabs, active };
        }),
      closeMock: (mockId) =>
        setState((s) => {
          const tabs = s.tabs.filter((t) => t.mockId !== mockId);
          return { tabs, active: tabs.some((t) => t.id === s.active) ? s.active : (tabs[0]?.id ?? null) };
        }),
      updateDraft: (id, update) =>
        setState((s) => ({ ...s, tabs: s.tabs.map((t) => (t.id === id && t.kind === "endpoint" ? { ...t, draft: update(t.draft) } : t)) })),
      markSaved: (id, saved) =>
        setState((s) => ({
          ...s,
          tabs: s.tabs.map((t) =>
            t.id === id && t.kind === "endpoint" ? { ...t, mockId: saved.mockId, itemId: saved.itemId, draft: saved.item, saved: saved.item, base: saved.base, note: undefined } : t,
          ),
        })),
      isDirty: isDirtyTab,
      unsavedCount: state.tabs.filter(isDirtyTab).length,
    };
  }, [state]);

  return <Context.Provider value={value}>{children}</Context.Provider>;
}

export function useWorkspace(): Ctx {
  const ctx = React.useContext(Context);
  if (!ctx) throw new Error("useWorkspace outside WorkspaceProvider");
  return ctx;
}
