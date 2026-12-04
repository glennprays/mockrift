import * as React from "react";
import { useQueryClient } from "@tanstack/react-query";

import {
  createDraft,
  createSandbox,
  fetchRevision,
  importIntoDraft,
  type Sandbox,
} from "@/lib/api";
import { errorText, slugify } from "@/lib/format";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { SecretOnce } from "@/shell/SecretOnce";

/**
 * Creates a mock from a name (the slug is derived and shown before saving). In import mode an OpenAPI or
 * Mockrift document is turned into the first draft in the same step. The generated signing secret is shown once.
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
  const [name, setName] = React.useState("");
  const [content, setContent] = React.useState("");
  const [busy, setBusy] = React.useState(false);
  const [error, setError] = React.useState<string | null>(null);
  const [created, setCreated] = React.useState<{ mock: Sandbox; secret: string; warnings: string[] } | null>(null);
  const slug = slugify(name);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    let mock: Sandbox | null = null;
    try {
      const res = await createSandbox(name.trim(), slug);
      mock = res;
      let warnings: string[] = [];
      if (mode === "import") {
        const draft = await createDraft(res.id);
        const rev = await fetchRevision(res.id, draft.revision);
        const imported = await importIntoDraft(res.id, draft.revision, rev._etag ?? "", content, "auto");
        warnings = imported.warnings;
      }
      await queryClient.invalidateQueries({ queryKey: ["sandboxes"] });
      setCreated({ mock: res, secret: res.signingSecret, warnings });
    } catch (err) {
      const code = (err as { code?: string }).code;
      if (code === "DUPLICATE_SLUG") {
        setError(`A mock with the address "${slug}" already exists. Try "${slug}-2" or another name.`);
      } else if (mock) {
        // The mock exists; the import is what failed. Say so and let the user continue with an empty draft.
        await queryClient.invalidateQueries({ queryKey: ["sandboxes"] });
        setError(`The mock "${mock.name}" was created, but the import failed: ${errorText(err)}`);
      } else {
        setError(errorText(err));
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="fixed inset-0 z-20 grid place-items-center bg-bg/80 p-4" role="dialog" aria-modal="true" aria-label={mode === "new" ? "New mock" : "Import a mock"}>
      <div className="grid w-full max-w-[460px] gap-3 border border-line bg-side p-4">
        {created ? (
          <>
            <h2 className="font-semibold">{created.mock.name} is created</h2>
            {created.warnings.length > 0 && (
              <ul className="list-disc pl-5 text-muted" aria-label="Skipped during import">
                {created.warnings.map((w) => (
                  <li key={w}>{w}</li>
                ))}
              </ul>
            )}
            <SecretOnce
              label={`Signing secret for ${created.mock.name}`}
              secret={created.secret}
              onDone={() => onCreated(created.mock)}
            />
          </>
        ) : (
          <form onSubmit={submit} className="grid gap-3">
            <h2 className="font-semibold">{mode === "new" ? "New mock" : "Import a mock"}</h2>
            <label className="grid gap-1 text-muted">
              Name
              <Input value={name} onChange={(e) => setName(e.target.value)} maxLength={200} required autoFocus />
            </label>
            <p className="text-muted">
              Address: <span className="font-mono text-mono text-ink">/s/{slug || "…"}</span>
            </p>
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
              <Button type="submit" variant="default" disabled={busy || slug === "" || (mode === "import" && content.trim() === "")}>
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
