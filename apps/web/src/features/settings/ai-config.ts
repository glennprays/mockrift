import { useQuery } from "@tanstack/react-query";

import { fetchAiConfig, type AiConfig, type AiProvider, type AiProviderType } from "@/lib/api";

export const AI_CONFIG_KEY = ["ai-config"] as const;
export const MODELS_KEY = ["ai-models"] as const;
export const TOOL_SETTINGS_KEY = ["agent-tool-settings"] as const;

export const PROVIDER_TYPE_LABEL: Record<AiProviderType, string> = {
  "openai-compatible": "OpenAI-compatible",
  openai: "OpenAI",
  anthropic: "Anthropic",
  google: "Google",
};

/** Where data goes when this provider is used: the host of a custom endpoint, else the vendor. */
export function providerDestination(provider: AiProvider | undefined): string {
  if (!provider) return "the model provider";
  if (provider.type === "openai-compatible" && provider.baseUrl) {
    try {
      return new URL(provider.baseUrl).host;
    } catch {
      return "the model provider";
    }
  }
  return PROVIDER_TYPE_LABEL[provider.type];
}

/** Connected providers and the defaults new conversations and AI drafts use. Keys are never part of it. */
export function useAiConfig() {
  const query = useQuery({ queryKey: AI_CONFIG_KEY, queryFn: ({ signal }) => fetchAiConfig(signal) });
  const config: AiConfig | undefined = query.data;
  const providers = config?.providers ?? [];
  const provider = providers.find((p) => p.id === config?.defaults.providerId);
  const model = config?.defaults.model ?? null;
  return {
    config,
    providers,
    provider,
    model,
    isLoading: query.isLoading,
    isError: query.isError,
    /** A model can be used: some provider is connected and a default provider and model are chosen. */
    ready: provider?.status === "connected" && model != null && model !== "",
    anyConnected: providers.some((p) => p.status === "connected"),
  };
}
