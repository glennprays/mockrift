import * as React from "react";
import { useQuery } from "@tanstack/react-query";

import { fetchSandbox } from "@/lib/api";
import { errorText, mockStatus } from "@/lib/format";
import { Button } from "@/components/ui/button";
import { RevisionEditor } from "@/features/revision-editor/RevisionEditor";
import { TrafficPane } from "@/features/traffic/TrafficPane";
import { mockUrl, useServerInfo } from "@/shell/ServerInfo";
import { useWorkspace } from "@/shell/workspace";
import { useAuth } from "@/shell/auth";
import { Playground } from "@/features/playground/Playground";
import { Instances } from "@/features/instances/Instances";
import { Deliveries } from "@/features/deliveries/Deliveries";

/**
 * The open mock: crumb with actions, the mock URL with Copy and Try it, the editor, and live Traffic below.
 * Terminology follows the brief: Mocks, State, Traffic, Try it, Reset state.
 */
export function MockPage({ mockId }: { mockId: string }) {
  const workspace = useWorkspace();
  const auth = useAuth();
  const info = useServerInfo();
  const mock = useQuery({ queryKey: ["sandbox", mockId], queryFn: ({ signal }) => fetchSandbox(mockId, signal) });
  const [tryOpen, setTryOpen] = React.useState(false);
  const [copied, setCopied] = React.useState(false);

  const onDirty = React.useCallback((d: boolean) => workspace.setDirty(mockId, d), [workspace, mockId]);

  if (mock.isPending) return <p className="p-3.5 text-muted">Loading mock</p>;
  if (mock.isError) {
    return (
      <p className="p-3.5 text-del" role="alert" data-testid="sandbox-header-error">
        {errorText(mock.error)}
      </p>
    );
  }
  const m = mock.data;
  const url = mockUrl(info.data?.listenerBaseUrl, m.slug);
  const live = m.liveRevision != null && m.status === "ACTIVE";

  return (
    <div className="grid h-full min-h-0 grid-rows-[auto_auto_minmax(0,1fr)_minmax(0,0.9fr)] overflow-hidden">
      <div className="px-3.5 pt-2.5">
        <div className="flex flex-wrap items-center gap-2">
          <span className="text-muted">Mocks /</span>
          <b className="font-semibold" data-testid="sandbox-title">
            {m.name}
          </b>
        </div>
        <div className="mt-2.5 flex rounded-base border border-line bg-field">
          <span className="border-r border-line px-3 py-[9px] font-mono text-ui font-medium text-muted">Base</span>
          <code className="flex-1 truncate px-3 py-[9px] font-mono text-ui" data-testid="mock-url">
            <span className="text-muted">{info.data?.listenerBaseUrl ?? ""}</span>/s/{m.slug}
          </code>
          <Button
            className="rounded-none border-l border-line"
            onClick={() => {
              void navigator.clipboard?.writeText(url).then(() => {
                setCopied(true);
                window.setTimeout(() => setCopied(false), 1500);
              });
            }}
          >
            {copied ? "Copied" : "Copy URL"}
          </Button>
          <Button variant="default" className="rounded-none rounded-r-base" disabled={!live} onClick={() => setTryOpen((v) => !v)} aria-expanded={tryOpen}>
            Try it
          </Button>
        </div>
        <p className="pt-2 text-muted" data-testid="mock-sentence">
          {mockStatus(m)}.{" "}
          {live
            ? "This URL answers calls now."
            : "Publish to make this URL answer."}
        </p>
      </div>
      <div className="min-h-0 overflow-auto">
        {tryOpen && live && (
          <div className="px-3.5 pt-2.5">
            <Playground sandboxId={mockId} />
          </div>
        )}
      </div>
      <div className="min-h-0 overflow-auto px-3.5 pb-3.5">
        <RevisionEditor sandboxId={mockId} onDirtyChange={onDirty} hideJsonPreview offline={auth.offline} />
        {live && (
          <>
            <h2 className="mt-5 mb-2 font-semibold">State</h2>
            <Instances sandboxId={mockId} />
            <h2 className="mt-5 mb-2 font-semibold">Webhooks</h2>
            <Deliveries sandboxId={mockId} />
          </>
        )}
      </div>
      <TrafficPane mockId={mockId} slug={m.slug} />
    </div>
  );
}

