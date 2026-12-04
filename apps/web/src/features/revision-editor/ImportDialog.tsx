import * as React from "react";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";

export type ImportFormat = "auto" | "mockrift" | "openapi";

const MAX_BYTES = 1_048_576;
const CORS_HINT =
  "Could not fetch this URL from the browser (blocked by CORS or unreachable). Download the file and use File import.";

type Source = "file" | "paste" | "url";

/** Inline import panel: file, pasted text or a URL fetched by the browser (the server never fetches URLs). */
export function ImportDialog({
  disabled,
  warnings,
  onImport,
  onClose,
}: {
  disabled: boolean;
  warnings: string[];
  onImport: (content: string, format: ImportFormat) => Promise<void> | void;
  onClose: () => void;
}) {
  const [source, setSource] = React.useState<Source>("file");
  const [format, setFormat] = React.useState<ImportFormat>("auto");
  const [text, setText] = React.useState("");
  const [url, setUrl] = React.useState("");
  const [message, setMessage] = React.useState<string | null>(null);
  const [fetching, setFetching] = React.useState(false);

  async function onFile(e: React.ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    if (!file) {
      return;
    }
    if (file.size > MAX_BYTES) {
      setMessage("File exceeds 1 MiB.");
      return;
    }
    setMessage(null);
    setText(await file.text());
  }

  async function fetchUrl() {
    setMessage(null);
    let parsed: URL;
    try {
      parsed = new URL(url);
    } catch {
      setMessage("Enter a valid http(s) URL.");
      return;
    }
    if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
      setMessage("Only http and https URLs are supported.");
      return;
    }
    setFetching(true);
    try {
      const res = await fetch(parsed.toString(), { credentials: "omit", redirect: "follow" });
      if (!res.ok) {
        setMessage(`The URL answered ${res.status}.`);
        return;
      }
      const length = Number(res.headers.get("Content-Length") ?? "0");
      if (length > MAX_BYTES) {
        setMessage("Document exceeds 1 MiB.");
        return;
      }
      const body = await res.text();
      if (body.length > MAX_BYTES) {
        setMessage("Document exceeds 1 MiB.");
        return;
      }
      setText(body);
      setMessage(`Fetched ${body.length} characters.`);
    } catch {
      setMessage(CORS_HINT);
    } finally {
      setFetching(false);
    }
  }

  return (
    <section className="space-y-3 rounded-md border p-3" data-testid="import-dialog" aria-label="Import">
      <div className="flex items-center justify-between">
        <h3 className="text-sm font-medium">Import into this draft</h3>
        <Button variant="ghost" size="sm" onClick={onClose}>
          Close
        </Button>
      </div>
      <fieldset className="flex gap-4">
        <legend className="sr-only">Source</legend>
        {(["file", "paste", "url"] as const).map((s) => (
          <label key={s} className="flex items-center gap-1 text-sm">
            <input type="radio" name="import-source" value={s} checked={source === s} onChange={() => setSource(s)} />
            {s === "file" ? "File" : s === "paste" ? "Paste" : "URL"}
          </label>
        ))}
      </fieldset>
      <div className="space-y-1">
        <Label htmlFor="import-format">Format</Label>
        <Select
          id="import-format"
          value={format}
          onChange={(e) => setFormat(e.target.value as ImportFormat)}
          className="w-56"
        >
          <option value="auto">Auto-detect</option>
          <option value="mockrift">Mockrift definition</option>
          <option value="openapi">OpenAPI 3</option>
        </Select>
      </div>
      {source === "file" && (
        <div className="space-y-1">
          <Label htmlFor="import-file">File</Label>
          <input
            id="import-file"
            type="file"
            accept=".json,.yaml,.yml,application/json,application/yaml"
            onChange={onFile}
            className="text-sm"
          />
        </div>
      )}
      {source === "paste" && (
        <div className="space-y-1">
          <Label htmlFor="import-text">JSON or YAML</Label>
          <textarea
            id="import-text"
            value={text}
            onChange={(e) => setText(e.target.value)}
            rows={8}
            className="flex w-full rounded-md border bg-transparent p-3 font-mono text-xs"
          />
        </div>
      )}
      {source === "url" && (
        <div className="flex items-end gap-2">
          <div className="flex-1 space-y-1">
            <Label htmlFor="import-url">URL</Label>
            <Input id="import-url" value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://…" />
          </div>
          <Button variant="outline" size="sm" onClick={fetchUrl} disabled={fetching || url.trim() === ""}>
            {fetching ? "Fetching…" : "Fetch"}
          </Button>
        </div>
      )}
      {message && (
        <p className="text-xs text-muted-foreground" role="status" data-testid="import-message">
          {message}
        </p>
      )}
      <Button size="sm" disabled={disabled || text.trim() === ""} onClick={() => onImport(text, format)}>
        Import
      </Button>
      {warnings.length > 0 && (
        <div data-testid="import-warnings">
          <h4 className="text-xs font-medium">Import warnings</h4>
          <ul className="list-disc pl-5 text-xs text-muted-foreground">
            {warnings.map((w, i) => (
              <li key={i}>{w}</li>
            ))}
          </ul>
        </div>
      )}
    </section>
  );
}
