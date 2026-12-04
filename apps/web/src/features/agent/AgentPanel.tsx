import * as React from "react";
import { Link } from "@tanstack/react-router";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
  createAgentConversation,
  decideAgentAction,
  fetchAgentConversation,
  fetchAiModels,
  fetchSandbox,
  sendAgentMessage,
  type AgentConversationDetail,
  type AgentEffort,
  type AgentMessage,
  type AgentTurn,
  type AiModel,
  type PendingAction,
} from "@/lib/api";
import { errorText } from "@/lib/format";
import { MODELS_KEY, useAiConfig } from "@/features/settings/ai-config";
import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/combo";
import { ActionList } from "./ActionList";

const storageKey = (mockId: string) => `mockrift.agent.${mockId}`;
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

function remembered(mockId: string): string | null {
  try {
    return sessionStorage.getItem(storageKey(mockId));
  } catch {
    return null;
  }
}

function remember(mockId: string, id: string | null) {
  try {
    if (id) sessionStorage.setItem(storageKey(mockId), id);
    else sessionStorage.removeItem(storageKey(mockId));
  } catch {
    /* storage unavailable: the conversation just is not restored after a reload */
  }
}

/** Server state a decided or finished action leaves behind; these screens refetch after an action ran. */
function invalidateAfterAction(queryClient: ReturnType<typeof useQueryClient>, mockId: string) {
  for (const queryKey of [
    ["revisions", mockId],
    ["revision", mockId],
    ["sandbox", mockId],
    ["sandboxes"],
    ["faults"],
    ["active-run", mockId],
    ["instances", mockId],
    ["deliveries", mockId],
    ["traffic"],
  ]) {
    void queryClient.invalidateQueries({ queryKey });
  }
}

/**
 * Agent panel scoped to the open mock. Reading is free; every change asks here first unless Settings allows it.
 * Nothing in a card is shown as done until the server says so.
 */
export function AgentPanel({ mockId }: { mockId?: string }) {
  const mock = useQuery({
    queryKey: ["sandbox", mockId],
    queryFn: ({ signal }) => fetchSandbox(mockId!, signal),
    enabled: mockId != null,
  });
  const ai = useAiConfig();
  const name = mock.data?.name;

  return (
    <aside className="w-agent flex flex-col overflow-hidden border-l border-line bg-side" aria-label="Agent">
      <div className="flex items-center gap-2 border-b border-line px-3 py-2">
        <b className="mr-auto font-semibold">Agent</b>
        {name && <span className="text-muted">{name}</span>}
      </div>
      {name && mockId ? (
        <p className="m-3 mb-0 rounded-base border border-line px-2.5 py-2 text-muted" data-testid="agent-scope">
          <b className="font-medium text-ink">Scope: {name}.</b> Reads its definition, draft changes, traffic, webhooks and state, and nothing from other
          mocks. Asks before it edits the draft, switches or creates a fault, sends a test call, publishes or resets state.
        </p>
      ) : (
        <p className="m-3 mb-0 rounded-base border border-line px-2.5 py-2 text-muted" data-testid="agent-scope">
          <b className="font-medium text-ink">No mock open.</b> Open a mock to give the agent its scope.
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
      ) : name && mockId ? (
        <Conversation key={mockId} mockId={mockId} />
      ) : null}
    </aside>
  );
}

function Conversation({ mockId }: { mockId: string }) {
  const queryClient = useQueryClient();
  const ai = useAiConfig();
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
        const code = (err as { code?: string } | null)?.code ?? "";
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
    }));
    setLastStop({ stopped: turn.stopped, notice: turn.notice ?? null });
    if (!turn.pending.some((a) => a.status === "pending")) setOneByOne(false);
    if (turn.pending.some((a) => a.status === "done") || turn.messages.some((m) => m.role === "action")) {
      invalidateAfterAction(queryClient, mockId);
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
        });
        remember(mockId, id);
        setConversationId(id);
      }
      return sendAgentMessage(mockId, id, message);
    },
    onMutate: () => setError(null),
    onSuccess: (turn) => {
      setText("");
      applyTurn(turn);
    },
    onError: (err) => setError(errorText(err)),
  });

  const decide = useMutation({
    mutationFn: async (v: { ids: string[]; allow: boolean }) => {
      // One call per action, in order: the turn continues on the server once the last one is decided.
      for (const id of v.ids) {
        try {
          applyTurn(await decideAgentAction(id, v.allow));
        } catch (err) {
          if ((err as { code?: string } | null)?.code === "APPROVAL_EXPIRED") {
            setExpired((prev) => new Set(prev).add(id));
            void detail.refetch();
          }
          throw err;
        }
      }
    },
    onMutate: () => setError(null),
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
          <p className="text-muted">Ask about this mock, or ask for a change. You approve every change before it happens.</p>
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
          <p className="rounded-base border border-line px-2.5 py-2" data-testid="agent-notice" data-stopped={lastStop.stopped}>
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

const modelValue = (m: AiModel) => `${m.providerId}|${m.id}`;

function pickModel(options: AiModel[], chosen: string | undefined, providerId?: string | null, model?: string | null): AiModel | undefined {
  return (
    options.find((m) => modelValue(m) === chosen) ??
    options.find((m) => m.providerId === providerId && m.id === model) ??
    options[0]
  );
}
