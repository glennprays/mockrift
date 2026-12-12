import * as React from "react";
import { Link } from "@tanstack/react-router";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
  createAgentConversation,
  decideAgentAction,
  fetchAgentConversation,
  fetchAiModels,
  sendAgentMessage,
  type AgentConversationDetail,
  type AgentEffort,
  type AgentMessage,
  type AgentProposal,
  type AgentTurn,
  type AiModel,
  type PendingAction,
} from "@/lib/api";
import { listMocks, type EndpointItem, type ResourceItem, type ScenarioItem } from "@/lib/v2";
import { useWorkspace } from "@/shell/workspace";
import { errorText } from "@/lib/format";
import { MODELS_KEY, useAiConfig } from "@/features/settings/ai-config";
import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/combo";
import { ActionList } from "./ActionList";

/** The conversation of a mock is remembered per mock; the one with no mock is remembered under "new". */
const storageKey = (mockId: string | null) => `mockrift.agent.${mockId ?? "new"}`;
const EFFORTS = [
  { value: "low", label: "Low" },
  { value: "medium", label: "Medium" },
  { value: "high", label: "High" },
];

function mergeMessages(a: AgentMessage[], b: AgentMessage[]): AgentMessage[] {
  const bySeq = new Map<number, AgentMessage>();
  for (const m of [...a, ...b]) bySeq.set(m.seq, m);
  return [...bySeq.values()].sort((x, y) => x.seq - y.seq);
}

function remembered(mockId: string | null): string | null {
  try {
    return sessionStorage.getItem(storageKey(mockId));
  } catch {
    return null;
  }
}

function remember(mockId: string | null, id: string | null) {
  try {
    if (id) sessionStorage.setItem(storageKey(mockId), id);
    else sessionStorage.removeItem(storageKey(mockId));
  } catch {
    /* storage unavailable: the conversation just is not restored after a reload */
  }
}

/** Server state a finished action leaves behind; these screens refetch after an action ran. */
function invalidateAfterAction(queryClient: ReturnType<typeof useQueryClient>) {
  void queryClient.invalidateQueries({ queryKey: ["v2"] });
}

/**
 * Agent panel scoped to the mock of the active tab. Reading is free and changes to the mock open as unsaved tabs;
 * runtime actions ask here first unless Settings allows them. Nothing in a card is shown as done until the server says so.
 */
export function AgentPanel({ mockId }: { mockId?: string }) {
  const mocks = useQuery({ queryKey: ["v2", "mocks"], queryFn: ({ signal }) => listMocks(signal), enabled: mockId != null });
  const ai = useAiConfig();
  const name = mockId ? mocks.data?.items.find((m) => m.id === mockId)?.name : undefined;
  const scoped = mockId != null && name !== undefined;

  return (
    <aside className="w-agent flex flex-col overflow-hidden border-l border-line bg-side" aria-label="Agent">
      <div className="flex items-center gap-2 border-b border-line px-3 py-2">
        <b className="mr-auto font-semibold">Agent</b>
        {name && <span className="text-muted">{name}</span>}
      </div>
      {scoped ? (
        <p className="m-3 mb-0 rounded-base border border-line px-2.5 py-2 text-muted" data-testid="agent-scope">
          <b className="font-medium text-ink">Scope: {name}.</b> Reads its definition, data, traffic and webhooks, and nothing from other mocks. Changes
          to the mock open as unsaved tabs for you to Send and Save. Asks before it turns a scenario on for everyone, resets data, or sends a test call or
          webhook.
        </p>
      ) : (
        <p className="m-3 mb-0 rounded-base border border-line px-2.5 py-2 text-muted" data-testid="agent-scope">
          <b className="font-medium text-ink">No mock open.</b> Describe what you need and the agent drafts a mock as unsaved tabs. It cannot read or change
          any mock yet.
        </p>
      )}
      {ai.isLoading ? null : !ai.anyConnected ? (
        <p className="m-3 text-muted" data-testid="agent-no-model">
          No model is connected. Add a provider in{" "}
          <Link to="/settings" className="text-ink underline">
            Settings
          </Link>{" "}
          to use the agent. Everything else works without it.
        </p>
      ) : mockId != null && !scoped ? null : (
        <Conversation key={scoped ? mockId : "new"} mockId={scoped ? mockId : null} />
      )}
    </aside>
  );
}

/** One proposal becomes unsaved tabs; each item says it was added by the agent and starts dirty. */
function useOpenProposals() {
  const workspace = useWorkspace();
  return React.useCallback(
    (mockId: string | null, proposal: AgentProposal) => {
      for (const p of proposal.items) {
        const itemId = p.id ?? null;
        const note = { kind: "agent" as const, text: "Added by the agent. Not saved yet." };
        if (p.kind === "endpoint") {
          workspace.openEndpoint({ mockId, itemId, item: p.item as unknown as EndpointItem, base: proposal.baseRevision, note, unsaved: true, fresh: true });
        } else if (p.kind === "resource" && mockId !== null) {
          workspace.openResource({ mockId, itemId, item: p.item as unknown as ResourceItem, base: proposal.baseRevision, note, unsaved: true, fresh: true });
        } else if (p.kind === "scenario" && mockId !== null) {
          workspace.openScenario({ mockId, itemId, item: p.item as unknown as ScenarioItem, base: proposal.baseRevision, note, unsaved: true, fresh: true });
        }
      }
    },
    [workspace],
  );
}

/** The API error code of a failed request, if it has one. */
function errorCode(err: unknown): string | undefined {
  return err && typeof err === "object" && "code" in err && typeof err.code === "string" ? err.code : undefined;
}

function Conversation({ mockId }: { mockId: string | null }) {
  const queryClient = useQueryClient();
  const ai = useAiConfig();
  const openProposal = useOpenProposals();
  const opened = React.useRef<Set<string>>(new Set());
  const models = useQuery({ queryKey: MODELS_KEY, queryFn: ({ signal }) => fetchAiModels(signal) });
  const [conversationId, setConversationId] = React.useState<string | null>(() => remembered(mockId));
  const [choice, setChoice] = React.useState<{ model?: string; effort?: AgentEffort | null }>({});
  const [text, setText] = React.useState("");
  const [oneByOne, setOneByOne] = React.useState(false);
  const [expired, setExpired] = React.useState<ReadonlySet<string>>(new Set());
  const [error, setError] = React.useState<string | null>(null);
  const scroller = React.useRef<HTMLDivElement>(null);
  const detailKey = React.useMemo(() => ["agent-conversation", mockId, conversationId] as const, [mockId, conversationId]);

  const detail = useQuery({
    queryKey: detailKey,
    queryFn: async ({ signal }): Promise<AgentConversationDetail | null> => {
      try {
        return await fetchAgentConversation(mockId, conversationId!, signal);
      } catch (err) {
        // A remembered conversation the server no longer has is forgotten rather than shown as an error.
        const code = errorCode(err) ?? "";
        if (code.endsWith("NOT_FOUND") || code === "HTTP_404") {
          remember(mockId, null);
          return null;
        }
        throw err;
      }
    },
    enabled: conversationId != null,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const [lastStop, setLastStop] = React.useState<{ stopped: AgentTurn["stopped"]; notice: string | null } | null>(null);
  const activeId = detail.isSuccess && detail.data === null ? null : conversationId;

  const view = detail.data ?? undefined;
  const conversation = view?.conversation;
  const options = models.data?.items ?? [];
  const selected = pickModel(options, choice.model, ai.config?.defaults.providerId, ai.config?.defaults.model);
  const selectedEffort: AgentEffort | null = selected?.supportsEffort ? (choice.effort ?? ai.config?.defaults.effort ?? null) : null;

  function applyTurn(turn: AgentTurn) {
    queryClient.setQueryData<AgentConversationDetail>(["agent-conversation", mockId, turn.conversation.id], (prev) => ({
      conversation: turn.conversation,
      messages: mergeMessages(prev?.messages ?? [], turn.messages),
      pending: turn.pending,
      proposals: turn.proposals,
    }));
    setLastStop({ stopped: turn.stopped, notice: turn.notice ?? null });
    if (!turn.pending.some((a) => a.status === "pending")) setOneByOne(false);
    if (turn.pending.some((a) => a.status === "done") || turn.messages.some((m) => m.role === "action")) {
      invalidateAfterAction(queryClient);
    }
    // Each proposal opens its tabs once, in this browser: a reload shows the card again but does not reopen them.
    for (const p of turn.proposals) {
      if (!opened.current.has(p.id) && !openedBefore(p.id)) {
        opened.current.add(p.id);
        markOpened(p.id);
        openProposal(mockId, p);
      }
    }
  }

  const send = useMutation({
    mutationFn: async (message: string) => {
      let id = activeId;
      if (id == null) {
        if (!selected) throw new Error("Pick a model first.");
        const created = await createAgentConversation(mockId, {
          providerId: selected.providerId,
          model: selected.id,
          effort: selectedEffort,
        });
        id = created.id;
        queryClient.setQueryData<AgentConversationDetail>(["agent-conversation", mockId, id], {
          conversation: created,
          messages: [],
          pending: [],
          proposals: [],
        });
        remember(mockId, id);
        setConversationId(id);
      }
      return sendAgentMessage(mockId, id, message);
    },
    onMutate: () => {
      setError(null);
      setLastStop(null);
    },
    onSuccess: (turn) => {
      setText("");
      applyTurn(turn);
    },
    onError: (err) => {
      // The message was not kept (the server removes it when the first model call fails), so the text stays for a retry.
      setError(errorText(err));
      if (errorCode(err) === "CONVERSATION_BUSY") void detail.refetch();
    },
  });

  const decide = useMutation({
    mutationFn: async (v: { ids: string[]; allow: boolean }) => {
      // One call per action, in order: the turn continues on the server once the last one is decided.
      for (const id of v.ids) {
        try {
          applyTurn(await decideAgentAction(id, v.allow));
        } catch (err) {
          const code = errorCode(err);
          if (code === "APPROVAL_EXPIRED") setExpired((prev) => new Set(prev).add(id));
          // Someone else decided, or the conversation is busy: show what the server has now.
          if (code === "APPROVAL_EXPIRED" || code === "ALREADY_DECIDED" || code === "CONVERSATION_BUSY") void detail.refetch();
          throw err;
        }
      }
    },
    onMutate: () => {
      setError(null);
      setLastStop(null);
    },
    onError: (err) => setError(errorText(err)),
  });

  const actions: PendingAction[] = (view?.pending ?? []).map((a) =>
    a.status === "pending" && expired.has(a.id) ? { ...a, status: "expired" } : a,
  );
  const waiting = actions.filter((a) => a.status === "pending");
  const busy = send.isPending || decide.isPending;
  const messages = view?.messages ?? [];

  React.useEffect(() => {
    const el = scroller.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, [messages.length, actions.length]);

  function newConversation() {
    remember(mockId, null);
    setConversationId(null);
    setLastStop(null);
    setExpired(new Set());
    setError(null);
  }

  return (
    <>
      <div ref={scroller} className="flex flex-1 flex-col gap-3 overflow-auto p-3" data-testid="agent-conversation" aria-live="polite">
        {messages.length === 0 && actions.length === 0 && (
          <p className="text-muted">
            {mockId === null
              ? "Describe the API you want to mock. The agent drafts it as unsaved tabs; you Send, edit and Save."
              : "Ask about this mock, or ask for a change. Changes open as unsaved tabs; runtime actions wait for you."}
          </p>
        )}
        {messages.map((m) => (
          <div
            key={m.seq}
            data-role={m.role}
            className={
              m.role === "user"
                ? "self-end max-w-[90%] rounded-base bg-field px-2.5 py-1.5 whitespace-pre-wrap"
                : m.role === "action"
                  ? "text-muted whitespace-pre-wrap"
                  : "whitespace-pre-wrap"
            }
          >
            {m.text}
          </div>
        ))}
        {(view?.proposals ?? []).map((p) => (
          <ProposalCard key={p.id} proposal={p} onOpen={() => openProposal(mockId, p)} canOpen={mockId !== null || p.items.some((i) => i.kind === "endpoint")} />
        ))}
        <ActionList
          actions={actions}
          oneByOne={oneByOne}
          busy={busy}
          onOneByOne={() => setOneByOne(true)}
          onDecide={(ids, allow) => {
            if (ids.length > 1) setOneByOne(false);
            decide.mutate({ ids, allow });
          }}
        />
        {send.isPending && <p className="text-muted">Working…</p>}
        {lastStop?.notice && (
          <p
            role={lastStop.stopped === "provider_error" ? "status" : undefined}
            className={lastStop.stopped === "provider_error" ? "rounded-base border border-del px-2.5 py-2" : "rounded-base border border-line px-2.5 py-2"}
            data-testid="agent-notice"
            data-stopped={lastStop.stopped}
          >
            {lastStop.notice}
          </p>
        )}
        {error && (
          <p role="alert" className="text-del">
            {error}
          </p>
        )}
      </div>
      <form
        className="grid gap-2 border-t border-line p-3"
        onSubmit={(e) => {
          e.preventDefault();
          if (text.trim() !== "" && !busy && waiting.length === 0) send.mutate(text.trim());
        }}
      >
        {conversation ? (
          <div className="flex items-center gap-2 text-muted">
            <span className="mr-auto truncate" data-testid="agent-model">
              {conversation.model}
              {conversation.effort ? `, ${conversation.effort} effort` : ""}
            </span>
            <Button size="sm" variant="ghost" disabled={busy} onClick={newConversation}>
              New conversation
            </Button>
          </div>
        ) : (
          <div className="flex gap-2">
            <Select
              className="min-w-0 flex-1"
              label="Model"
              value={selected ? modelValue(selected) : ""}
              disabled={options.length === 0}
              options={options.map((m) => ({ value: modelValue(m), label: `${m.providerName} · ${m.id}` }))}
              onChange={(v) => setChoice({ model: v, effort: null })}
            />
            {selected?.supportsEffort && (
              <Select
                className="w-28"
                label="Effort"
                value={selectedEffort ?? "medium"}
                options={EFFORTS}
                onChange={(v) => setChoice((c) => ({ ...c, effort: v as AgentEffort }))}
              />
            )}
          </div>
        )}
        {models.isError && <p className="text-del">Could not list the models of your providers.</p>}
        <label className="sr-only" htmlFor="agent-message">
          Message to the agent
        </label>
        <textarea
          id="agent-message"
          rows={3}
          maxLength={8000}
          value={text}
          disabled={busy || waiting.length > 0}
          placeholder={waiting.length > 0 ? "Decide on the request above first." : "Ask the agent"}
          onChange={(e) => setText(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter" && !e.shiftKey) {
              e.preventDefault();
              e.currentTarget.form?.requestSubmit();
            }
          }}
          className="flex w-full rounded-base border border-line bg-bg p-2.5 text-ui text-ink focus-visible:outline focus-visible:outline-1 focus-visible:outline-offset-1 focus-visible:outline-ink disabled:opacity-50"
        />
        <Button
          type="submit"
          variant="default"
          disabled={busy || waiting.length > 0 || text.trim() === "" || (activeId == null && !selected)}
        >
          {send.isPending ? "Sending…" : "Send"}
        </Button>
      </form>
    </>
  );
}

const OPENED_KEY = "mockrift.agent.opened";

function openedBefore(id: string): boolean {
  try {
    return (JSON.parse(sessionStorage.getItem(OPENED_KEY) ?? "[]") as string[]).includes(id);
  } catch {
    return false;
  }
}

function markOpened(id: string) {
  try {
    const ids = (JSON.parse(sessionStorage.getItem(OPENED_KEY) ?? "[]") as string[]).slice(-50);
    sessionStorage.setItem(OPENED_KEY, JSON.stringify([...ids, id]));
  } catch {
    /* storage unavailable: a reload may open the tabs a second time */
  }
}

/** What the agent proposed, in words, with the problems the validator found. The tabs hold the real editing. */
function ProposalCard({ proposal, onOpen, canOpen }: { proposal: AgentProposal; onOpen: () => void; canOpen: boolean }) {
  return (
    <section className="grid gap-1.5 rounded-base border border-line border-l-2 border-l-accent-line p-2.5" aria-label="Proposed changes" data-testid="proposal-card">
      <b className="font-medium">The agent proposed {proposal.items.length} item{proposal.items.length === 1 ? "" : "s"}. Nothing is saved.</b>
      <ul className="grid gap-1">
        {proposal.items.map((p, i) => {
          const item = p.item as { name?: string; method?: string; path?: string };
          const label = p.kind === "endpoint" && item.method ? `${item.method} ${item.path ?? ""}` : (item.name ?? p.kind);
          return (
            <li key={i}>
              <span className="text-muted">{p.id ? "Changes" : "New"} {p.kind}:</span> <span className="font-mono text-mono">{label}</span>
              {p.problems.length > 0 && <span className="block text-del">{p.problems.map((x) => x.message).join(" ")}</span>}
            </li>
          );
        })}
      </ul>
      <div>
        <Button size="sm" onClick={onOpen} disabled={!canOpen}>
          Open as tabs
        </Button>
      </div>
    </section>
  );
}

const modelValue = (m: AiModel) => `${m.providerId}|${m.id}`;

function pickModel(options: AiModel[], chosen: string | undefined, providerId?: string | null, model?: string | null): AiModel | undefined {
  return (
    options.find((m) => modelValue(m) === chosen) ??
    options.find((m) => m.providerId === providerId && m.id === model) ??
    options[0]
  );
}
