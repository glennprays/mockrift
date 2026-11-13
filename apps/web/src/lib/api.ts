export type Health = {
  status: string;
};

export async function fetchHealth(signal?: AbortSignal): Promise<Health> {
  const res = await fetch("/api/v1/health", { signal });
  if (!res.ok) {
    throw new Error(`health endpoint returned ${res.status}`);
  }
  return (await res.json()) as Health;
}
