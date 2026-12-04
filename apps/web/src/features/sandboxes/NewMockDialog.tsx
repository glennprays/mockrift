import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";

import {
  checkSlug,
  createMockFromImport,
  createMockFromTemplate,
  fetchTemplates,
  type Sandbox,
  type StartedMock,
} from "@/lib/api";
import { errorText, slugify } from "@/lib/format";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { SecretOnce } from "@/shell/SecretOnce";
import { useServerInfo } from "@/shell/ServerInfo";

/**
 * Starts a mock from a template or an imported document. The address is derived from the name and shown before
 * saving; a taken address is reported with a free suggestion. The mock, its first draft and its signing secret are
 * created in one request. The secret is shown once.
 */
export function NewMockDialog({
  mode,
  onClose,
  onCreated,
}: {
  mode: "new" | "import";
  onClose: () => void;
  onCreated: (mock: Sandbox) => void;
}) {
  const queryClient = useQueryClient();
  const info = useServerInfo();
  const templates = useQuery({ queryKey: ["templates"], queryFn: ({ signal }) => fetchTemplates(signal), enabled: mode === "new" });
  const [templateId, setTemplateId] = React.useState<string>("payment-transfer");
  const [name, setName] = React.useState("");
  const [receiver, setReceiver] = React.useState("");
  const [content, setContent] = React.useState("");
  const [busy, setBusy] = React.useState(false);
  const [error, setError] = React.useState<string | null>(null);
  const [created, setCreated] = React.useState<StartedMock | null>(null);

  const slug = slugify(name);
  const check = useQuery({
    queryKey: ["slug-check", slug],
    queryFn: ({ signal }) => checkSlug(name, signal),
    enabled: slug !== "",
    staleTime: 0,
  });
  const taken = check.data != null && check.data.slug === slug && !check.data.available;
  const template = templates.data?.items.find((t) => t.id === templateId);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const made =
        mode === "new"
          ? await createMockFromTemplate(templateId, name.trim(), template?.needsReceiver ? receiver.trim() : undefined)
          : await createMockFromImport(name.trim(), content);
      // The list is refreshed only when the secret is dismissed: a refresh now can unmount the screen that hosts this
      // dialog (the empty start page) and the one-time secret would never be seen.
      setCreated(made);
    } catch (err) {
      setError(errorText(err));
      void queryClient.invalidateQueries({ queryKey: ["slug-check"] });
    } finally {
      setBusy(false);
    }
  }

  const title = mode === "new" ? "New mock" : "Import a mock";

  return (
    <div className="fixed inset-0 z-20 grid place-items-center overflow-auto bg-bg/80 p-4" role="dialog" aria-modal="true" aria-label={title}>
      <div className="grid w-full max-w-[520px] gap-3 border border-line bg-side p-4">
        {created ? (
          <>
            <h2 className="font-semibold">{created.mock.name} is created</h2>
            {created.warnings.length > 0 && (
              <div>
                <p className="text-muted">Skipped during import:</p>
                <ul className="list-disc pl-5 text-muted" aria-label="Skipped during import">
                  {created.warnings.map((w) => (
                    <li key={w}>{w}</li>
                  ))}
                </ul>
              </div>
            )}
            {created.problems.length > 0 && (
              <ul className="list-disc pl-5 text-del" role="alert" aria-label="Problems in the draft">
                {created.problems.map((p, i) => (
                  <li key={i}>
                    <span className="font-mono text-mono">{p.pointer || "(mock)"}</span> {p.message}
                  </li>
                ))}
              </ul>
            )}
            <SecretOnce label={`Signing secret for ${created.mock.name}`} secret={created.mock.signingSecret} onDone={() => {
                void queryClient.invalidateQueries({ queryKey: ["sandboxes"] });
                onCreated(created.mock);
              }}
            />
          </>
        ) : (
          <form onSubmit={submit} className="grid gap-3">
            <h2 className="font-semibold">{title}</h2>
            {mode === "new" && (
              <fieldset className="grid gap-1">
                <legend className="mb-1 text-muted">Start from</legend>
                {templates.isPending && <p className="text-muted">Loading templates</p>}
                {templates.isError && (
                  <p role="alert" className="text-del">
                    Could not load templates.
                  </p>
                )}
                {templates.data?.items.map((t) => (
                  <label key={t.id} className={"flex cursor-pointer gap-2 border px-2.5 py-2 " + (templateId === t.id ? "border-ink bg-field" : "border-line")}>
                    <input type="radio" name="template" value={t.id} checked={templateId === t.id} onChange={() => setTemplateId(t.id)} className="mt-1" />
                    <span>
                      <span className="block font-medium">{t.title}</span>
                      <span className="block text-muted">{t.summary}</span>
                    </span>
                  </label>
                ))}
              </fieldset>
            )}
            <label className="grid gap-1 text-muted">
              Name
              <Input value={name} onChange={(e) => setName(e.target.value)} maxLength={200} required autoFocus aria-describedby="slug-preview" />
            </label>
            <p id="slug-preview" className="text-muted" data-testid="slug-preview">
              Address: <span className="font-mono text-mono text-ink">{info.data?.listenerBaseUrl ?? ""}/s/{slug || "…"}</span>
              {taken && (
                <span className="ml-2 text-del" role="alert">
                  Taken. Try <button type="button" className="font-mono text-mono underline" onClick={() => setName(check.data!.suggestion)}>{check.data!.suggestion}</button>.
                </span>
              )}
            </p>
            {mode === "new" && template?.needsReceiver && (
              <label className="grid gap-1 text-muted">
                Webhook receiver URL
                <Input value={receiver} onChange={(e) => setReceiver(e.target.value)} placeholder="https://your-app.example/hooks" inputMode="url" />
                <span className="text-small">
                  Needed before you can publish. The host must be on the server's allowed list; you can create the draft without it.
                </span>
              </label>
            )}
            {mode === "import" && (
              <label className="grid gap-1 text-muted">
                OpenAPI or Mockrift document (JSON or YAML)
                <textarea
                  value={content}
                  onChange={(e) => setContent(e.target.value)}
                  rows={10}
                  required
                  className="w-full rounded-base border border-line bg-bg p-2.5 font-mono text-mono text-ink"
                />
              </label>
            )}
            {error && (
              <p role="alert" className="text-del">
                {error}
              </p>
            )}
            <div className="flex gap-1.5">
              <Button type="submit" variant="default" disabled={busy || slug === "" || taken || (mode === "import" && content.trim() === "")}>
                {busy ? "Creating" : mode === "new" ? "Create" : "Import"}
              </Button>
              <Button onClick={onClose}>Cancel</Button>
            </div>
          </form>
        )}
      </div>
    </div>
  );
}
