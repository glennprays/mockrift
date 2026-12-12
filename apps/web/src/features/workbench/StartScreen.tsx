import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { errorText } from "@/lib/format";
import { createFromTemplate, fetchMock, listTemplates } from "@/lib/v2";
import { SecretOnce } from "@/shell/SecretOnce";
import { useWorkspace } from "@/shell/workspace";
import * as React from "react";

/** With no tabs open: four ways in. A template creates a saved mock and opens its main endpoint. */
export function StartScreen() {
  const workspace = useWorkspace();
  const qc = useQueryClient();
  const templates = useQuery({ queryKey: ["v2", "templates"], queryFn: ({ signal }) => listTemplates(signal), staleTime: Infinity });
  const [secret, setSecret] = React.useState<{ mockName: string; secret: string; open: () => void } | null>(null);
  const start = useMutation({
    mutationFn: (id: string) => createFromTemplate(id),
    onSuccess: async (r) => {
      void qc.invalidateQueries({ queryKey: ["v2"] });
      const view = await fetchMock(r.mock.id);
      const main = view.endpoints.find((e) => e.id === r.mainEndpointId) ?? view.endpoints[0];
      const open = () => {
        if (main) workspace.openEndpoint({ mockId: r.mock.id, itemId: main.id ?? null, item: main, base: view.currentRevision });
        else workspace.openMock(r.mock.id);
      };
      setSecret({ mockName: r.mock.name, secret: r.signingSecret, open });
    },
  });

  return (
    <div className="grid max-w-[640px] content-start gap-4 p-6" data-testid="no-tabs">
      <h1 className="text-title font-semibold">No tabs open</h1>
      <p className="text-muted">Open something from the tree, or start here.</p>
      <div className="flex flex-wrap gap-1.5">
        <Button variant="default" onClick={() => workspace.newEndpoint()}>
          New endpoint
        </Button>
        <Button onClick={() => workspace.openImport()}>Import</Button>
        <Button onClick={() => workspace.focusAgent()}>Describe it to the agent</Button>
      </div>
      <section aria-labelledby="start-templates" className="grid gap-1.5">
        <h2 id="start-templates" className="font-semibold">Start from a template</h2>
        <div role="list" className="border border-line">
          {(templates.data?.items ?? []).map((t) => (
            <div key={t.id} role="listitem" className="grid grid-cols-[1fr_auto] items-center gap-3 border-t border-line px-3 py-2 first:border-t-0">
              <span>
                <b className="font-medium">{t.title}</b>
                <span className="block text-muted">{t.summary}</span>
              </span>
              <Button disabled={start.isPending} onClick={() => start.mutate(t.id)} aria-label={`Start from ${t.title}`}>
                Start
              </Button>
            </div>
          ))}
        </div>
        {templates.isError && <p className="text-del" role="alert">Could not load the templates.</p>}
        {start.isError && <p className="text-del" role="alert">{errorText(start.error)}</p>}
      </section>
      {secret && (
        <div className="grid gap-2 border border-line p-3" data-testid="template-created">
          <p>
            <b className="font-medium">{secret.mockName}</b> is saved and live.
          </p>
          <SecretOnce
            label="Webhook signing secret"
            secret={secret.secret}
            onDone={() => {
              secret.open();
              setSecret(null);
            }}
          />
        </div>
      )}
    </div>
  );
}
