import { useQuery } from "@tanstack/react-query";
import { fetchHealth } from "@/lib/api";

const HEALTH_POLL_INTERVAL_MS = 5000;

export function useHealth() {
  return useQuery({
    queryKey: ["health"],
    queryFn: ({ signal }) => fetchHealth(signal),
    refetchInterval: HEALTH_POLL_INTERVAL_MS,
  });
}
