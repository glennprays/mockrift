import * as React from "react";

import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { cn } from "@/lib/utils";
import { comparable, diffLines } from "./diff";
import { Input } from "@/components/ui/input";
import { slugify } from "@/lib/format";
import type { MockSummary } from "@/lib/v2";
import { useServerInfo, mockUrl } from "@/shell/ServerInfo";

/** "Save to": the mocks, or a new mock by name with its derived URL. No form precedes having something to save. */
export function SaveToDialog({ mocks, busy, error, onClose, onPick, onCreate }: {
  mocks: MockSummary[];
  busy: boolean;
  error?: string;
  onClose: () => void;
  onPick: (mock: MockSummary) => void;
  onCreate: (name: string, slug: string) => void;
}) {
  const [name, setName] = React.useState("");
  const [slug, setSlug] = React.useState("");
  const [slugEdited, setSlugEdited] = React.useState(false);
  const info = useServerInfo();
  const derived = slugEdited ? slug : slugify(name);
  return (
    <Dialog
      title="Save to"
      onClose={onClose}
      testId="save-to"
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="default" disabled={busy || name.trim() === "" || derived === ""} onClick={() => onCreate(name.trim(), derived)}>
            Create and save
          </Button>
        </>
      }
    >
      {mocks.length > 0 && (
        <div role="listbox" aria-label="Mocks" className="rounded-base border border-line">
          {mocks.map((m) => (
            <button key={m.id} type="button" role="option" aria-selected={false} disabled={busy} onClick={() => onPick(m)} className="flex w-full items-center justify-between gap-3 border-t border-line px-2.5 py-[7px] text-left first:border-t-0 hover:bg-hover">
              <span>{m.name}</span>
              <span className="text-small text-muted">Live, rev {m.currentRevision}</span>
            </button>
          ))}
        </div>
      )}
      <p className="text-muted">Or a new mock</p>
      <label className="grid gap-1">
        <span className="sr-only">New mock name</span>
        <Input
          value={name}
          placeholder="Name, for example Orders"
          onChange={(e) => setName(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter" && name.trim() !== "" && derived !== "" && !busy) onCreate(name.trim(), derived);
          }}
        />
      </label>
      {name.trim() !== "" && (
        <label className="grid gap-1">
          <span className="text-muted">URL</span>
          <div className="flex min-w-0 items-center rounded-base border border-line bg-bg font-mono text-mono">
            <span className="truncate pl-2.5 text-faint">{mockUrl(info.data?.listenerBaseUrl, "")}</span>
            <input
              aria-label="Address"
              value={derived}
              onChange={(e) => {
                setSlugEdited(true);
                setSlug(slugify(e.target.value));
              }}
              className="min-w-0 flex-1 bg-transparent py-1.5 pr-2.5 text-ink"
            />
          </div>
        </label>
      )}
      {error && (
        <p role="alert" className="text-del">
          {error}
        </p>
      )}
    </Dialog>
  );
}

/** Held save: someone saved the same item since this tab was opened. */
export function ConflictDialog({ by, ago, revision, onViewChanges, onKeepMine, onLoadTheirs, onClose }: {
  by: string;
  ago: string;
  revision: number;
  onViewChanges: () => void;
  onKeepMine: () => void;
  onLoadTheirs: () => void;
  onClose: () => void;
}) {
  return (
    <Dialog
      title={`${by} saved this ${ago}.`}
      onClose={onClose}
      testId="conflict"
      footer={
        <>
          <Button onClick={onViewChanges}>View changes</Button>
          <Button onClick={onLoadTheirs}>Load theirs</Button>
          <Button variant="default" onClick={onKeepMine}>
            Keep mine
          </Button>
        </>
      }
    >
      <p className="text-muted">Your changes are based on an older revision than revision {revision}. Keeping yours is recorded in Activity.</p>
    </Dialog>
  );
}

export type ResetDetail = { resourceName: string; sessions: Array<{ session: string; records: number; pending: number }> };

/** The save changes data that will start again: say whose, then ask. */
export function ResetDialog({ details, onConfirm, onClose, busy }: { details: ResetDetail[]; onConfirm: () => void; onClose: () => void; busy: boolean }) {
  const names = details.map((d) => d.resourceName).join(", ");
  return (
    <Dialog
      title="Save and reset data?"
      onClose={onClose}
      testId="reset-required"
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="default" disabled={busy} onClick={onConfirm}>
            Save and reset
          </Button>
        </>
      }
    >
      <p>
        This changes the states or starting data of {names}. Data in every session starts again from the initial data.
      </p>
      <ul className="grid gap-0.5 text-muted">
        {details.flatMap((d) =>
          d.sessions.map((s) => (
            <li key={d.resourceName + s.session}>
              <span className="font-mono text-mono text-ink">{s.session}</span>: {s.records} record{s.records === 1 ? "" : "s"}
              {s.pending > 0 ? ` and ${s.pending} pending state change${s.pending === 1 ? "" : "s"}` : ""}
            </li>
          )),
        )}
      </ul>
    </Dialog>
  );
}

/** What is live now against what this tab has: the lines you would change are marked. */
export function ChangesDialog({ live, mine, onClose }: { live: unknown; mine: unknown; onClose: () => void }) {
  const lines = diffLines(comparable(live), comparable(mine));
  const same = lines.every((l) => l.kind === "same");
  return (
    <Dialog title="View changes" onClose={onClose} width={760} testId="changes" footer={<Button onClick={onClose}>Close</Button>}>
      <p className="mb-2 text-muted">
        Lines <span className="text-del">in red</span> are live now and go away if you keep yours; lines <span className="text-accent-line">in gold</span> are yours.
      </p>
      {same && <p className="mb-2">Your version has no differences from what is live now.</p>}
      <pre className="m-0 max-h-[50dvh] overflow-auto rounded-base border border-line bg-bg p-2 font-mono text-mono" aria-label="Changes">
        {lines.map((l, i) => (
          <span key={i} className={cn("block whitespace-pre-wrap", l.kind === "add" && "bg-accent/15 text-accent-line", l.kind === "del" && "text-del")}>
            {l.kind === "add" ? "+ " : l.kind === "del" ? "- " : "  "}
            {l.text}
          </span>
        ))}
      </pre>
    </Dialog>
  );
}
