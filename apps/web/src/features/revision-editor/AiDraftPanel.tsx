import * as React from "react";
import { Link } from "@tanstack/react-router";
import { useMutation, useQuery } from "@tanstack/react-query";

import {
  askAi,
  enrichAiDraft,
  fetchAiSettings,
  generateAiDraft,
  type AiChatReply,
  type AiProposal,
  type ApiErrorBody,
  type Definition,
} from "@/lib/api";
import { hostOf } from "@/features/settings/ai-host";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { diffDefinitions, type DiffChange, type DiffSection } from "./proposal-diff";

const CHANGE_LABEL: Record<DiffChange, string> = {
  added: "Added",
  changed: "Changed",
  removed: "Removed",
};
const SECTION_LABEL: Record<DiffSection, string> = {
  endpoints: "Endpoints",
  entities: "Entities",
  webhooks: "Webhooks",
};
const MAX_PROMPT = 8000;

function describe(err: unknown): string {
  const e = err as Partial<ApiErrorBody["error"]> | null;
  if (e && typeof e.code === "string") {
    return `${e.code}: ${e.message ?? ""}`;
  }
  return "NETWORK_ERROR: could not reach the server";
}

/** Prompt -> proposal -> reviewed diff -> explicit apply. Nothing is saved until the user applies it. */
export function AiDraftPanel({
  current,
  disabled,
  initialMode = "generate",
  onApply,
  onClose,
}: {
  current: Definition;
  initialMode?: "generate" | "enrich" | "chat";
  disabled: boolean;
  onApply: (definition: Definition) => void;
  onClose: () => void;
}) {
  const settings = useQuery({
    queryKey: ["ai-settings"],
    queryFn: ({ signal }) => fetchAiSettings(signal),
  });
  const [mode, setMode] = React.useState<"generate" | "enrich" | "chat">(initialMode);
  const [prompt, setPrompt] = React.useState("");
  const [proposal, setProposal] = React.useState<AiProposal | null>(null);
  const [answer, setAnswer] = React.useState<AiChatReply | null>(null);
  const [error, setError] = React.useState<string | null>(null);

  const generate = useMutation({
    mutationFn: async (): Promise<{ proposal: AiProposal } | { reply: AiChatReply }> => {
      if (mode === "chat") return { reply: await askAi(prompt, current) };
      return {
        proposal: await (mode === "enrich"
          ? enrichAiDraft(current, prompt)
          : generateAiDraft(prompt)),
      };
    },
    onMutate: () => {
      setError(null);
      setProposal(null);
      setAnswer(null);
    },
    onSuccess: (res) => {
      if ("reply" in res) setAnswer(res.reply);
      else setProposal(res.proposal);
    },
    onError: (err) => setError(describe(err)),
  });

  const data = settings.data;
  const enriching = mode === "enrich";
  const chatting = mode === "chat";
  const nothingToEnrich = enriching && current.endpoints.length === 0;
  const diff = proposal ? diffDefinitions(current, proposal.definition as Definition) : [];

  return (
    <section
      className="space-y-3 rounded-md border p-3"
      data-testid="ai-draft-panel"
      aria-label="Generate with AI"
    >
      <div className="flex items-center justify-between">
        <h3 className="text-sm font-medium">Generate a draft with AI</h3>
        <Button variant="ghost" size="sm" onClick={onClose}>
          Close
        </Button>
      </div>
      {!data?.ready ? (
        <p className="text-sm text-muted-foreground">
          {settings.isLoading ? "Loading…" : "Configure an AI provider first."}{" "}
          {!settings.isLoading && (
            <Link to="/settings" className="underline">
              Open Settings
            </Link>
          )}
        </p>
      ) : (
        <>
          <fieldset className="flex gap-4">
            <legend className="sr-only">Mode</legend>
            {(["generate", "enrich", "chat"] as const).map((m) => (
              <label key={m} className="flex items-center gap-1 text-sm">
                <input
                  type="radio"
                  name="ai-mode"
                  value={m}
                  checked={mode === m}
                  onChange={() => {
                    setMode(m);
                    setProposal(null);
                    setAnswer(null);
                    setError(null);
                  }}
                />
                {m === "generate"
                  ? "Describe a new API"
                  : m === "enrich"
                    ? "Enrich the current draft"
                    : "Ask a question"}
              </label>
            ))}
          </fieldset>
          <div className="space-y-1">
            <Label htmlFor="ai-prompt">
              {enriching
                ? "Optional guidance"
                : chatting
                  ? "Ask about this API or Mockrift"
                  : "Describe the API to mock"}
            </Label>
            <textarea
              id="ai-prompt"
              value={prompt}
              maxLength={MAX_PROMPT}
              onChange={(e) => setPrompt(e.target.value)}
              rows={5}
              className="flex w-full rounded-md border bg-transparent p-3 text-sm"
            />
          </div>
          <p className="text-xs text-muted-foreground">
            {enriching || chatting ? "The whole draft definition is sent to" : "Sent to"}{" "}
            {hostOf(data.baseUrl ?? "")} using {data.model}.
          </p>
          {nothingToEnrich && (
            <p className="text-xs text-muted-foreground">The draft has no endpoints to enrich.</p>
          )}
          <Button
            size="sm"
            disabled={
              disabled ||
              generate.isPending ||
              nothingToEnrich ||
              (!enriching && prompt.trim() === "")
            }
            onClick={() => generate.mutate()}
          >
            {generate.isPending
              ? enriching
                ? "Enriching…"
                : chatting
                  ? "Asking…"
                  : "Generating…"
              : enriching
                ? "Enrich"
                : chatting
                  ? "Ask"
                  : "Generate"}
          </Button>
        </>
      )}
      {error && (
        <p role="alert" className="text-sm text-destructive">
          {error}
        </p>
      )}
      {chatting && answer && (
        <p className="whitespace-pre-wrap text-sm" data-testid="ai-chat-answer">
          {answer.answer}
        </p>
      )}
      {!chatting && proposal && (
        <div className="space-y-3" data-testid="ai-proposal">
          {diff.length === 0 ? (
            <p className="text-sm text-muted-foreground">No differences from the current draft.</p>
          ) : (
            (["endpoints", "entities", "webhooks"] as const).map((section) => {
              const items = diff.filter((d) => d.section === section);
              if (items.length === 0) return null;
              return (
                <div key={section}>
                  <h4 className="text-xs font-medium">{SECTION_LABEL[section]}</h4>
                  <ul className="list-disc pl-5 text-sm">
                    {items.map((d) => (
                      <li key={`${d.change}:${d.key}`}>
                        <span className="font-medium">{CHANGE_LABEL[d.change]}</span>{" "}
                        <code>{d.key}</code>
                      </li>
                    ))}
                  </ul>
                </div>
              );
            })
          )}
          {proposal.assumptions.length > 0 && (
            <div>
              <h4 className="text-xs font-medium">Assumptions</h4>
              <ul className="list-disc pl-5 text-sm text-muted-foreground">
                {proposal.assumptions.map((a, i) => (
                  <li key={i}>{a}</li>
                ))}
              </ul>
            </div>
          )}
          {proposal.warnings.length > 0 && (
            <div>
              <h4 className="text-xs font-medium">Warnings</h4>
              <ul className="list-disc pl-5 text-sm text-muted-foreground">
                {proposal.warnings.map((w, i) => (
                  <li key={i}>{w}</li>
                ))}
              </ul>
            </div>
          )}
          {!proposal.valid && (
            <div>
              <h4 className="text-xs font-medium">Validation errors</h4>
              <ul className="list-disc pl-5 text-sm text-destructive">
                {proposal.errors.map((e, i) => (
                  <li key={i}>
                    {e.pointer ?? ""} {e.code} {e.message}
                  </li>
                ))}
              </ul>
            </div>
          )}
          <details>
            <summary className="cursor-pointer text-xs">Raw JSON</summary>
            <pre className="max-h-64 overflow-auto text-xs">
              {JSON.stringify(proposal.definition, null, 2)}
            </pre>
          </details>
          <div className="flex gap-2">
            <Button
              size="sm"
              disabled={disabled}
              onClick={() => onApply(proposal.definition as Definition)}
            >
              {proposal.valid
                ? "Apply to draft"
                : `Apply anyway (${proposal.errors.length} validation errors)`}
            </Button>
            <Button variant="outline" size="sm" onClick={() => setProposal(null)}>
              Discard
            </Button>
          </div>
        </div>
      )}
    </section>
  );
}
