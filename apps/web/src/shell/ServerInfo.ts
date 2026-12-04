import { useQuery } from "@tanstack/react-query";

import { fetchServerInfo } from "@/lib/api";

/** Public base URL of the mock listener; mock URLs are this value plus /s/{slug}. */
export function useServerInfo() {
  return useQuery({ queryKey: ["server-info"], queryFn: ({ signal }) => fetchServerInfo(signal), staleTime: 60_000 });
}

export function mockUrl(base: string | undefined, slug: string): string {
  return `${base ?? ""}/s/${slug}`;
}
