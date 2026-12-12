import * as React from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select } from "@/components/ui/combo";
import { errorText, methodClass, slugify } from "@/lib/format";
import { analyzeImport, applyImport, fetchMock, listMocks, type ImportAnalyzed, type ImportRow, type ImportApplied } from "@/lib/v2";
import { SecretOnce } from "@/shell/SecretOnce";
import { Switch } from "@/shell/Switch";
import { useWorkspace, type ImportTab } from "@/shell/workspace";

const NEW = "new";

/** One tab, three sections: Source, What will be created, Where. Nothing is saved until "Import N items". */
export function ImportTabView({ tab }: { tab: ImportTab }) {
  const workspace = useWorkspace();
  const qc = useQueryClient();
  const [text, setText] = React.useState("");
  const [url, setUrl] = React.useState("");
  const [target, setTarget] = React.useState<string>(tab.mockId ?? NEW);
  const [name, setName] = React.useState("");
  const [analyzed, setAnalyzed] = React.useState<ImportAnalyzed | null>(null);
  const [on, setOn] = React.useState<Record<string, boolean>>({});
  const [replace, setReplace] = React.useState<Record<string, boolean>>({});
  const [done, setDone] = React.useState<ImportApplied | null>(null);
  const fileInput = React.useRef<HTMLInputElement>(null);

  const mocks = useQuery({ queryKey: ["v2", "mocks"], queryFn: ({ signal }) => listMocks(signal) });
  const existing = useQuery({ queryKey: ["v2", "mock", target], queryFn: ({ signal }) => fetchMock(target, signal), enabled: target !== NEW });

  const read = useMutation({
    mutationFn: (input: { text?: string; url?: string; mockId?: string }) => analyzeImport(input),
    onSuccess: (a) => {
      setAnalyzed(a);
      setName(a.suggestedName);
      setOn(Object.fromEntries(a.analysis.rows.map((r) => [r.key, true])));
      setReplace({});
      setDone(null);
    },
  });
  const apply = useMutation({
    mutationFn: () =>
      applyImport({
        analysisId: analyzed!.analysisId,
        ...(target === NEW ? { newMockName: name.trim() } : { mockId: target }),
        include: rows.filter((r) => on[r.key]).map((r) => r.key),
        replace: rows.filter((r) => on[r.key] && r.exists && replace[r.key]).map((r) => r.key),
      }),
    onSuccess: (r) => {
      setDone(r);
      void qc.invalidateQueries({ queryKey: ["v2"] });
      if (r.signingSecret == null) workspace.openMock(r.mock.id);
    },
  });

  const rows: ImportRow[] = analyzed?.analysis.rows ?? [];
  const chosen = rows.filter((r) => on[r.key] && (!r.exists || replace[r.key])).length;
  const source = text.trim() !== "" || url.trim() !== "";

  function readSource(mockId: string) {
    read.mutate(text.trim() !== "" ? { text, mockId: mockId === NEW ? undefined : mockId } : { url: url.trim(), mockId: mockId === NEW ? undefined : mockId });
  }

  async function onFile(file: File | undefined) {
    if (!file) return;
    setUrl("");
    setText(await file.text());
  }

  return (
    <div className="grid min-h-0 content-start gap-5 overflow-auto p-5" data-testid="import-tab">
      <h1 className="text-title font-semibold">Import</h1>

      <section className="grid max-w-[820px] gap-2" aria-labelledby="imp-source">
        <h2 id="imp-source" className="font-semibold">1. Source</h2>
        <p className="text-muted">An OpenAPI 3 document or a Postman collection v2.1. Drop a file, paste its contents, or give a URL.</p>
        <div className="grid justify-items-start gap-1">
          <span className="text-small text-muted">File</span>
          <Button onClick={() => fileInput.current?.click()}>Choose a file</Button>
          <input ref={fileInput} type="file" accept=".json,.yaml,.yml,application/json" aria-label="Document file" hidden onChange={(e) => void onFile(e.target.files?.[0])} />
        </div>
        <label className="grid gap-1">
          <span className="text-small text-muted">Contents</span>
          <textarea
            rows={6}
            value={text}
            onChange={(e) => setText(e.target.value)}
            aria-label="Document contents"
            className="rounded-base border border-line bg-bg px-2.5 py-1.5 font-mono text-mono text-ink placeholder:text-faint"
            placeholder='{"openapi": "3.0.3", ...}'
          />
        </label>
        <label className="grid gap-1">
          <span className="text-small text-muted">Or a URL</span>
          <Input value={url} onChange={(e) => setUrl(e.target.value)} disabled={text.trim() !== ""} aria-label="Document URL" placeholder="https://example.com/openapi.json" />
        </label>
        <div className="flex items-center gap-3">
          <Button variant="default" disabled={!source || read.isPending} onClick={() => readSource(target)}>
            {read.isPending ? "Reading" : "Read document"}
          </Button>
          {analyzed && (
            <span data-testid="import-detected" className="text-muted">
              <b className="font-medium text-ink">{analyzed.analysis.format}</b>, {analyzed.analysis.title}, {analyzed.analysis.operations} operation{analyzed.analysis.operations === 1 ? "" : "s"}
            </span>
          )}
        </div>
        {read.isError && (
          <p className="text-del" role="alert">
            {errorText(read.error)}
          </p>
        )}
      </section>

      {analyzed && (
        <section className="grid max-w-[820px] gap-2" aria-labelledby="imp-what">
          <h2 id="imp-what" className="font-semibold">2. What will be created</h2>
          {rows.length === 0 && <p className="text-muted">The document has nothing Mockrift can create.</p>}
          <div role="list" aria-label="Items to import" className="border border-line">
            {rows.map((r) => (
              <div key={r.key} role="listitem" className="grid grid-cols-[auto_1fr_auto] items-center gap-3 border-t border-line px-3 py-1.5 first:border-t-0">
                <Switch checked={!!on[r.key]} onChange={(v) => setOn((o) => ({ ...o, [r.key]: v }))} label={`Import ${r.label}`} />
                <span className="min-w-0 truncate">
                  {r.kind === "endpoint" ? (
                    <>
                      <span className={"mr-2 font-mono text-mono font-medium " + methodClass(r.label.split(" ")[0] ?? "")}>{r.label.split(" ")[0]}</span>
                      <span className="font-mono text-mono">{r.label.split(" ").slice(1).join(" ")}</span>
                    </>
                  ) : (
                    <span className="font-mono text-mono">{r.label}</span>
                  )}
                  <span className="ml-2 text-muted">{r.detail}</span>
                </span>
                {r.exists && target !== NEW ? (
                  <span className="flex items-center gap-2 text-small text-muted">
                    <span>Already exists</span>
                    <Switch checked={!!replace[r.key]} onChange={(v) => setReplace((o) => ({ ...o, [r.key]: v }))} label={`Replace ${r.label}`} />
                    <span>Replace</span>
                  </span>
                ) : (
                  <span />
                )}
              </div>
            ))}
          </div>
          {analyzed.analysis.unsupported.length > 0 && (
            <div data-testid="import-unsupported">
              <p className="mt-1 font-medium">Not imported</p>
              <ul className="mt-0.5 list-disc pl-5 text-muted">
                {analyzed.analysis.unsupported.map((u, i) => (
                  <li key={i}>
                    <span className="font-mono text-mono text-ink">{u.what}</span>: {u.reason}
                  </li>
                ))}
              </ul>
            </div>
          )}
        </section>
      )}

      {analyzed && (
        <section className="grid max-w-[820px] gap-2" aria-labelledby="imp-where">
          <h2 id="imp-where" className="font-semibold">3. Where</h2>
          <div className="grid max-w-[360px] gap-1">
            <span className="text-small text-muted">Mock</span>
            <Select
              label="Where to import"
              value={target}
              options={[{ value: NEW, label: "A new mock" }, ...(mocks.data?.items ?? []).map((m) => ({ value: m.id, label: m.name }))]}
              onChange={(v) => {
                setTarget(v);
                if (text.trim() !== "" || url.trim() !== "") readSource(v);
              }}
            />
          </div>
          {target === NEW ? (
            <label className="grid max-w-[360px] gap-1">
              <span className="text-small text-muted">Name of the new mock</span>
              <Input value={name} onChange={(e) => setName(e.target.value)} aria-label="Name of the new mock" />
              <span className="text-small text-muted">Address /s/{slugify(name) || "..."}</span>
            </label>
          ) : (
            <p className="text-muted">{existing.data ? `${existing.data.mock.name} is at revision ${existing.data.currentRevision}.` : ""} Items that already exist are left as they are unless Replace is on.</p>
          )}
          <div className="flex items-center gap-3">
            <Button variant="default" disabled={chosen === 0 || (target === NEW && name.trim() === "") || apply.isPending} onClick={() => apply.mutate()}>
              {apply.isPending ? "Importing" : `Import ${chosen} item${chosen === 1 ? "" : "s"}`}
            </Button>
            <span className="text-muted">Saved as one revision.</span>
          </div>
          {apply.isError && (
            <p className="text-del" role="alert">
              {errorText(apply.error)}
            </p>
          )}
          {done && (
            <div className="grid gap-2 border border-line p-3" data-testid="import-done">
              <p>
                Imported {done.created} new and replaced {done.replaced} in <b className="font-medium">{done.mock.name}</b>, revision {done.revision}.
              </p>
              {done.signingSecret && <SecretOnce label="Webhook signing secret" secret={done.signingSecret} onDone={() => workspace.openMock(done.mock.id)} />}
              {!done.signingSecret && <Button onClick={() => workspace.openMock(done.mock.id)}>Open {done.mock.name}</Button>}
            </div>
          )}
        </section>
      )}
    </div>
  );
}
