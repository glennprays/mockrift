import * as React from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
  createAiProvider,
  deleteAiProvider,
  fetchAiModels,
  setAiDefaults,
  updateAiProvider,
  type AgentEffort,
  type AiDefaults,
  type AiProvider,
  type AiProviderType,
} from "@/lib/api";
import { errorText } from "@/lib/format";
import { Button } from "@/components/ui/button";
import { Select } from "@/components/ui/combo";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { AI_CONFIG_KEY, MODELS_KEY, PROVIDER_TYPE_LABEL, useAiConfig } from "./ai-config";

const TYPES = Object.keys(PROVIDER_TYPE_LABEL) as AiProviderType[];
const EFFORTS: { value: string; label: string }[] = [
  { value: "", label: "Provider default" },
  { value: "low", label: "Low" },
  { value: "medium", label: "Medium" },
  { value: "high", label: "High" },
];

function useRefreshAi() {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: AI_CONFIG_KEY }),
      queryClient.invalidateQueries({ queryKey: MODELS_KEY }),
    ]);
}

/** One connected provider: the key is never shown, only its last four characters. */
function ProviderRow({ provider, onError }: { provider: AiProvider; onError: (message: string | null) => void }) {
  const refresh = useRefreshAi();
  const [mode, setMode] = React.useState<"view" | "replace" | "remove">("view");
  const [apiKey, setApiKey] = React.useState("");
  const [baseUrl, setBaseUrl] = React.useState(provider.baseUrl ?? "");
  const custom = provider.type === "openai-compatible";

  const replace = useMutation({
    mutationFn: () =>
      updateAiProvider(provider.id, {
        ...(apiKey !== "" ? { apiKey } : {}),
        ...(custom && baseUrl.trim() !== (provider.baseUrl ?? "") ? { baseUrl: baseUrl.trim() } : {}),
      }),
    onSuccess: async () => {
      setApiKey("");
      setMode("view");
      onError(null);
      await refresh();
    },
    onError: (err) => onError(errorText(err)),
  });
  const remove = useMutation({
    mutationFn: () => deleteAiProvider(provider.id),
    onSuccess: async () => {
      onError(null);
      await refresh();
    },
    onError: (err) => onError(errorText(err)),
  });

  const connected = provider.status === "connected";
  const changed = apiKey !== "" || (custom && baseUrl.trim() !== (provider.baseUrl ?? ""));
  return (
    <li className="border-b border-line px-3 py-2 last:border-b-0" data-testid={`provider-${provider.id}`}>
      <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
        <b className="font-medium">{provider.name}</b>
        <span className="text-muted">{PROVIDER_TYPE_LABEL[provider.type]}</span>
        {provider.baseUrl && <span className="font-mono text-mono text-muted">{provider.baseUrl}</span>}
        <span className="font-mono text-mono text-muted">Key ending {provider.keyLast4}</span>
        <span className={connected ? "text-get" : "text-del"}>
          {connected ? "Connected" : `Not working${provider.statusMessage ? `: ${provider.statusMessage}` : ""}`}
        </span>
        <span className="ml-auto flex gap-1.5">
          {mode === "view" && (
            <>
              <Button size="sm" aria-label={`Replace key for ${provider.name}`} onClick={() => setMode("replace")}>
                Replace key
              </Button>
              <Button size="sm" variant="destructive" aria-label={`Remove ${provider.name}`} onClick={() => setMode("remove")}>
                Remove
              </Button>
            </>
          )}
        </span>
      </div>
      {mode === "replace" && (
        <form
          className="mt-2 grid max-w-[560px] gap-2"
          onSubmit={(e) => {
            e.preventDefault();
            if (changed) replace.mutate();
          }}
        >
          {custom && (
            <div className="space-y-1">
              <Label htmlFor={`base-${provider.id}`}>Base URL</Label>
              <Input id={`base-${provider.id}`} value={baseUrl} onChange={(e) => setBaseUrl(e.target.value)} />
            </div>
          )}
          <div className="space-y-1">
            <Label htmlFor={`key-${provider.id}`}>New API key</Label>
            <Input
              id={`key-${provider.id}`}
              type="password"
              autoComplete="off"
              value={apiKey}
              onChange={(e) => setApiKey(e.target.value)}
            />
          </div>
          <div className="flex gap-1.5">
            <Button type="submit" variant="default" size="sm" disabled={!changed || replace.isPending}>
              {replace.isPending ? "Checking…" : "Save"}
            </Button>
            <Button
              size="sm"
              onClick={() => {
                setMode("view");
                setApiKey("");
                setBaseUrl(provider.baseUrl ?? "");
                onError(null);
              }}
            >
              Cancel
            </Button>
          </div>
        </form>
      )}
      {mode === "remove" && (
        <div className="mt-2 flex flex-wrap items-center gap-2">
          <span>Remove {provider.name} and its stored key?</span>
          <Button size="sm" variant="destructive" disabled={remove.isPending} onClick={() => remove.mutate()}>
            {remove.isPending ? "Removing…" : "Remove it"}
          </Button>
          <Button size="sm" onClick={() => setMode("view")}>
            Keep
          </Button>
        </div>
      )}
    </li>
  );
}

function AddProvider({ disabled, onError }: { disabled: boolean; onError: (message: string | null) => void }) {
  const refresh = useRefreshAi();
  const [open, setOpen] = React.useState(false);
  const [type, setType] = React.useState<AiProviderType>("openai");
  const [name, setName] = React.useState("");
  const [baseUrl, setBaseUrl] = React.useState("");
  const [apiKey, setApiKey] = React.useState("");
  const custom = type === "openai-compatible";

  const add = useMutation({
    mutationFn: () =>
      createAiProvider({
        type,
        name: name.trim() || PROVIDER_TYPE_LABEL[type],
        apiKey,
        ...(custom ? { baseUrl: baseUrl.trim() } : {}),
      }),
    onSuccess: async () => {
      setApiKey("");
      setName("");
      setBaseUrl("");
      setOpen(false);
      onError(null);
      await refresh();
    },
    onError: (err) => onError(errorText(err)),
  });

  if (!open) {
    return (
      <Button size="sm" disabled={disabled} onClick={() => setOpen(true)}>
        Add provider
      </Button>
    );
  }
  return (
    <form
      className="grid max-w-[560px] gap-2"
      aria-label="Add provider"
      onSubmit={(e) => {
        e.preventDefault();
        add.mutate();
      }}
    >
      <div className="space-y-1">
        <Label htmlFor="provider-type">Provider</Label>
        <Select
          id="provider-type"
          label="Provider"
          value={type}
          options={TYPES.map((t) => ({ value: t, label: PROVIDER_TYPE_LABEL[t] }))}
          onChange={(v) => setType(v as AiProviderType)}
        />
      </div>
      <div className="space-y-1">
        <Label htmlFor="provider-name">Name</Label>
        <Input
          id="provider-name"
          value={name}
          maxLength={64}
          placeholder={PROVIDER_TYPE_LABEL[type]}
          onChange={(e) => setName(e.target.value)}
        />
      </div>
      {custom && (
        <div className="space-y-1">
          <Label htmlFor="provider-base-url">Base URL</Label>
          <Input
            id="provider-base-url"
            value={baseUrl}
            placeholder="https://models.example/v1"
            onChange={(e) => setBaseUrl(e.target.value)}
          />
          <p className="text-small text-muted">Any chat endpoint that speaks the OpenAI protocol, including /v1.</p>
        </div>
      )}
      <div className="space-y-1">
        <Label htmlFor="provider-key">API key</Label>
        <Input
          id="provider-key"
          type="password"
          autoComplete="off"
          value={apiKey}
          onChange={(e) => setApiKey(e.target.value)}
        />
        <p className="text-small text-muted">Checked with one request before it is stored. It is never shown again.</p>
      </div>
      <div className="flex gap-1.5">
        <Button
          type="submit"
          variant="default"
          size="sm"
          disabled={apiKey === "" || (custom && baseUrl.trim() === "") || add.isPending}
        >
          {add.isPending ? "Checking…" : "Connect"}
        </Button>
        <Button
          size="sm"
          onClick={() => {
            setOpen(false);
            setApiKey("");
            onError(null);
          }}
        >
          Cancel
        </Button>
      </div>
    </form>
  );
}

function DefaultsEditor({ providers, defaults }: { providers: AiProvider[]; defaults: AiDefaults }) {
  const refresh = useRefreshAi();
  const models = useQuery({ queryKey: MODELS_KEY, queryFn: ({ signal }) => fetchAiModels(signal) });
  const [error, setError] = React.useState<string | null>(null);
  const save = useMutation({
    mutationFn: (next: AiDefaults) => setAiDefaults(next),
    onSuccess: async () => {
      setError(null);
      await refresh();
    },
    onError: (err) => setError(errorText(err)),
  });

  const usable = providers.filter((p) => p.status === "connected");
  const providerId = defaults.providerId ?? "";
  const ofProvider = (models.data?.items ?? []).filter((m) => m.providerId === providerId);
  const chosen = ofProvider.find((m) => m.id === defaults.model);

  const change = (patch: Partial<AiDefaults>) =>
    save.mutate({
      providerId: defaults.providerId ?? null,
      model: defaults.model ?? null,
      effort: defaults.effort ?? null,
      ...patch,
    });

  return (
    <div className="mt-4 grid max-w-[560px] gap-2" role="group" aria-label="Defaults for new conversations">
      <p className="text-muted">Used by new conversations and by AI drafts. A conversation can pick another model.</p>
      <div className="space-y-1">
        <Label htmlFor="default-provider">Default provider</Label>
        <Select
          id="default-provider"
          label="Default provider"
          value={providerId}
          options={[{ value: "", label: "None", disabled: true }, ...usable.map((p) => ({ value: p.id, label: p.name }))]}
          onChange={(id) => {
            const first = (models.data?.items ?? []).find((m) => m.providerId === id);
            change({ providerId: id, model: first?.id ?? null, effort: null });
          }}
        />
      </div>
      <div className="space-y-1">
        <Label htmlFor="default-model">Default model</Label>
        <Select
          id="default-model"
          label="Default model"
          value={defaults.model ?? ""}
          disabled={providerId === "" || models.isLoading}
          options={[
            { value: "", label: "None", disabled: true },
            ...ofProvider.map((m) => ({ value: m.id, label: m.id })),
          ]}
          onChange={(model) => {
            const next = ofProvider.find((m) => m.id === model);
            change({ model, effort: next?.supportsEffort ? (defaults.effort ?? null) : null });
          }}
        />
      </div>
      {chosen?.supportsEffort && (
        <div className="space-y-1">
          <Label htmlFor="default-effort">Default effort</Label>
          <Select
            id="default-effort"
            label="Default effort"
            value={defaults.effort ?? ""}
            options={EFFORTS}
            onChange={(v) => change({ effort: v === "" ? null : (v as AgentEffort) })}
          />
        </div>
      )}
      {models.isError && <p className="text-del">Could not list the models of your providers.</p>}
      {error && (
        <p role="alert" className="text-del">
          {error}
        </p>
      )}
    </div>
  );
}

/** Model providers: one row each (add, replace key, remove) and the defaults new conversations start with. */
export function ModelsSettings() {
  const ai = useAiConfig();
  const [error, setError] = React.useState<string | null>(null);

  if (ai.isLoading) return <p className="text-muted">Loading models</p>;
  if (ai.isError || !ai.config) {
    return (
      <p role="alert" className="text-del">
        Could not load the model providers.
      </p>
    );
  }
  const encryption = ai.config.encryptionAvailable;
  return (
    <div className="max-w-[980px]">
      {!encryption && (
        <p role="alert" className="mb-2 text-del" data-testid="encryption-unavailable">
          This server has no key storage set up, so provider keys cannot be saved. Ask whoever runs the server to set it up.
        </p>
      )}
      {ai.providers.length === 0 ? (
        <p className="mb-3 text-muted" data-testid="no-providers">
          No model provider is connected yet. The agent and AI drafts stay off until you connect one. Everything else works without it.
        </p>
      ) : (
        <ul className="mb-3 border border-line" aria-label="Model providers">
          {ai.providers.map((p) => (
            <ProviderRow key={p.id} provider={p} onError={setError} />
          ))}
        </ul>
      )}
      <AddProvider disabled={!encryption} onError={setError} />
      {error && (
        <p role="alert" className="mt-2 text-del">
          {error}
        </p>
      )}
      {ai.providers.length > 0 && ai.config && <DefaultsEditor providers={ai.providers} defaults={ai.config.defaults} />}
    </div>
  );
}
