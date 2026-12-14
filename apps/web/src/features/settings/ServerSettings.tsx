import { useServerInfo } from "@/shell/ServerInfo";

function Row({ label, children, testId }: { label: string; children: React.ReactNode; testId?: string }) {
  return (
    <div className="grid grid-cols-[190px_minmax(0,1fr)] border-b border-line last:border-b-0" data-testid={testId}>
      <span className="border-r border-line px-3 py-2 text-muted">{label}</span>
      <span className="px-3 py-2">{children}</span>
    </div>
  );
}

function days(hours: number): string {
  return hours >= 48 ? `${Math.round(hours / 24)} days` : `${hours} hours`;
}

/** Read-only: these come from how the server was started, so the page says who can change them. Names of settings are never shown. */
export function ServerSettings() {
  const info = useServerInfo();
  if (info.isPending) return <p className="text-muted">Loading server facts</p>;
  if (info.isError) {
    return (
      <p role="alert" className="text-del">
        Could not load the server facts.
      </p>
    );
  }
  const d = info.data;
  return (
    <div className="max-w-[980px]">
      <p className="mb-2 max-w-[80ch] text-muted">These are set by whoever runs this server. Ask them to change one.</p>
      <div className="border border-line" role="table" aria-label="Server">
        {d.listenerUrls.length > 1 ? (
          <Row label="Mock URLs" testId="server-url">
            <span className="flex flex-col gap-0.5">
              {d.listenerUrls.map((u) => (
                <span key={u} className="font-mono text-mono">
                  {u}/s/&lt;mock&gt;
                </span>
              ))}
            </span>
          </Row>
        ) : (
          <Row label="Mock URL" testId="server-url">
            <span className="font-mono text-mono">{d.listenerBaseUrl}/s/&lt;mock&gt;</span>
          </Row>
        )}
        <Row label="Who can call mocks" testId="server-callers">
          {d.callers}
        </Row>
        <Row label="Webhook hosts" testId="server-hosts">
          {d.webhookHosts.length === 0 ? (
            "None are allowed yet, so no webhook can be delivered."
          ) : (
            <span className="font-mono text-mono">{d.webhookHosts.join(", ")}</span>
          )}
        </Row>
        <Row label="Always blocked" testId="server-blocked">
          {d.blockedRanges.join("; ")}
        </Row>
        <Row label="Traffic kept for" testId="server-retention">
          {days(d.retentionHours)}
        </Row>
      </div>
    </div>
  );
}
