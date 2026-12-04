import * as React from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
  clearAiSettings,
  fetchAiModels,
  fetchAiSettings,
  saveAiSettings,
  type AiSettings as AiSettingsView,
  type ApiErrorBody,
} from "@/lib/api";
import { AI_DATA_NOTICE } from "./ai-copy";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";

function describe(err: unknown): string {
  const e = err as Partial<ApiErrorBody["error"]> | null;
  if (e && typeof e.code === "string") {
    return `${e.code}: ${e.message ?? ""}`;
  }
  return "NETWORK_ERROR: could not reach the server";
}

function missingParts(s: AiSettingsView): string[] {
  const missing: string[] = [];
  if (!s.apiKeySet) missing.push("API key");
  if (!s.model) missing.push("model");
  return missing;
}

/** Global AI provider settings (ADR-0010). The API key is write-only. */
export function AiSettings() {
  const queryClient = useQueryClient();
  const settings = useQuery({ queryKey: ["ai-settings"], queryFn: ({ signal }) => fetchAiSettings(signal) });
  const [baseUrl, setBaseUrl] = React.useState("");
  const [apiKey, setApiKey] = React.useState("");
  const [model, setModel] = React.useState("");
  const [models, setModels] = React.useState<string[]>([]);
  const [status, setStatus] = React.useState<string | null>(null);
  const [error, setError] = React.useState<string | null>(null);
  const [loadedFrom, setLoadedFrom] = React.useState<AiSettingsView | null>(null);

  // Render-phase derivation: copy server state into the form once per fetched value.
  if (settings.data && settings.data !== loadedFrom) {
    setLoadedFrom(settings.data);
    setBaseUrl(settings.data.baseUrl ?? "");
    setModel(settings.data.model ?? "");
  }

  const save = useMutation({
    mutationFn: () =>
      saveAiSettings({
        baseUrl,
        model: model.trim() === "" ? null : model,
        consent: true,
        ...(apiKey !== "" ? { apiKey } : {}),
      }),
    onSuccess: async () => {
      setApiKey("");
      setError(null);
      setStatus(null);
      await queryClient.invalidateQueries({ queryKey: ["ai-settings"] });
    },
    onError: (err) => setError(describe(err)),
  });

  const loadModels = useMutation({
    mutationFn: () => fetchAiModels(),
    onSuccess: (res) => {
      setModels(res.models);
      setError(null);
      setStatus(`Connected: ${res.models.length} models`);
    },
    onError: (err) => {
      setStatus(null);
      setError(describe(err));
    },
  });

  const remove = useMutation({
    mutationFn: () => clearAiSettings(),
    onSuccess: async () => {
      setModels([]);
      setStatus(null);
      setError(null);
      setApiKey("");
      setLoadedFrom(null);
      await queryClient.invalidateQueries({ queryKey: ["ai-settings"] });
    },
    onError: (err) => setError(describe(err)),
  });

  const data = settings.data;
  const disabled = false;
  const sameUrl = data?.baseUrl != null && data.baseUrl === baseUrl.trim().replace(/\/+$/, "");
  const readyText = data
    ? data.ready
      ? "Ready"
      : `Not ready: ${missingParts(data).join(", ") || "provider settings"}`
    : "Loading…";

  return (
    <Card>
      <CardHeader>
        <CardTitle>AI provider</CardTitle>
        <CardDescription>
          Any OpenAI-compatible chat endpoint. Optional: manual editing never depends on it.
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="ai-base-url">Base URL</Label>
          <Input
            id="ai-base-url"
            value={baseUrl}
            disabled={disabled}
            placeholder="https://provider.example/v1"
            onChange={(e) => setBaseUrl(e.target.value)}
          />
          <p className="text-small text-muted">OpenAI-compatible endpoint, including /v1</p>
        </div>
        <div className="space-y-1">
          <Label htmlFor="ai-api-key">API key</Label>
          <Input
            id="ai-api-key"
            type="password"
            autoComplete="off"
            value={apiKey}
            disabled={disabled}
            placeholder={data?.apiKeySet ? "Saved — leave blank to keep" : ""}
            onChange={(e) => setApiKey(e.target.value)}
          />
        </div>
        <div className="space-y-1">
          <Label htmlFor="ai-model">Model</Label>
          <Input
            id="ai-model"
            list="ai-models"
            value={model}
            disabled={disabled}
            onChange={(e) => setModel(e.target.value)}
          />
          <datalist id="ai-models" data-testid="ai-models">
            {models.map((m) => (
              <option key={m} value={m} />
            ))}
          </datalist>
        </div>
        <p className="text-muted" data-testid="data-notice">
          Saving confirms the notice under Data sent to the model. {AI_DATA_NOTICE}
        </p>
        <div className="flex flex-wrap gap-2">
          <Button size="sm" disabled={disabled || baseUrl.trim() === "" || save.isPending} onClick={() => save.mutate()}>
            {save.isPending ? "Saving…" : "Save"}
          </Button>
          <Button
            variant="outline"
            size="sm"
            disabled={disabled || !data?.apiKeySet || !sameUrl || loadModels.isPending}
            onClick={() => loadModels.mutate()}
          >
            {loadModels.isPending ? "Loading…" : "Load models"}
          </Button>
          <Button
            variant="outline"
            size="sm"
            disabled={disabled || data?.baseUrl == null || remove.isPending}
            onClick={() => {
              if (window.confirm("Remove the AI provider and its stored API key?")) {
                remove.mutate();
              }
            }}
          >
            Remove provider
          </Button>
        </div>
        <p role="status" className="text-ui text-muted">
          {status ? `${readyText}. ${status}` : readyText}
        </p>
        {error && (
          <p role="alert" className="text-ui text-del">
            {error}
          </p>
        )}
      </CardContent>
    </Card>
  );
}
