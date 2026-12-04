import { useQuery } from "@tanstack/react-query";

import { fetchReceivers } from "@/lib/api";

/** Where webhooks may be sent. The server operator sets this; it is shown here so a refused receiver has an answer. */
export function ReceiverSettings() {
  const receivers = useQuery({ queryKey: ["receivers"], queryFn: ({ signal }) => fetchReceivers(signal), staleTime: 60_000 });
  const hosts = receivers.data?.allowedHosts ?? [];
  return (
    <div className="max-w-[80ch]">
      <p className="text-muted">Webhooks are only sent to these hosts. They are set by whoever runs this server, so ask them to add one.</p>
      {receivers.isPending && <p className="mt-2 text-muted">Loading receivers</p>}
      {receivers.isError && (
        <p className="mt-2 text-del" role="alert">
          Could not load receivers.
        </p>
      )}
      {receivers.isSuccess && hosts.length === 0 && <p className="mt-2">No receivers are allowed yet, so no webhook can be delivered.</p>}
      {hosts.length > 0 && (
        <ul className="mt-2 border border-line" aria-label="Allowed receiver hosts">
          {hosts.map((h) => (
            <li key={h} className="border-b border-line px-3 py-1.5 font-mono text-mono last:border-b-0">
              {h}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
