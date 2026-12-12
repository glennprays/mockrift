import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";

import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Select } from "@/components/ui/combo";
import { clock, when } from "@/lib/format";
import { cn } from "@/lib/utils";
import {
  fetchMock,
  fetchOverview,
  getDelivery,
  getRevision,
  listDeliveries,
  listRevisions,
  listSessions,
  resetSession,
  restoreRevision,
  rotateSigningSecret,
  SaveError,
  setAccessKey,
  updateMockSettings,
  type Json,
  type MockDelivery,
} from "@/lib/v2";
import { url } from "@/lib/api";
import { mockUrl, useServerInfo } from "@/shell/ServerInfo";
import { Switch } from "@/shell/Switch";
import { SecretOnce } from "@/shell/SecretOnce";
import { type MockTab as Tab } from "@/shell/workspace";
import { ResetDialog, type ResetDetail } from "./SaveFlow";
import { diffLines } from "./diff";

type Section = NonNullable<Tab["section"]>;
const SECTIONS: Array<{ value: Section; label: string }> = [
  { value: "overview", label: "Overview" },
  { value: "webhooks", label: "Webhooks" },
  { value: "sessions", label: "Sessions" },
  { value: "history", label: "History" },
];

/** Mock overview: Overview, Webhooks, Sessions and History. */
export function MockTabView({ tab }: { tab: Tab }) {
  const [section, setSection] = React.useState<Section>(tab.section ?? "overview");
  const [seenSection, setSeenSection] = React.useState(tab.section);
  // opening the mock from the tree's Webhooks row asks for that section; adjust state while rendering, not in an effect
  if (tab.section !== seenSection) {
    setSeenSection(tab.section);
    if (tab.section) setSection(tab.section);
  }
  const overview = useQuery({ queryKey: ["v2", "overview", tab.mockId], queryFn: ({ signal }) => fetchOverview(tab.mockId, signal) });
  return (
    <div className="flex min-h-0 flex-1 flex-col" data-testid="mock-tab">
      <div className="flex flex-wrap items-center gap-2 px-4 pt-2.5">
        <b className="text-title font-semibold">{overview.data?.name ?? ""}</b>
      </div>
      <div className="mt-2.5 flex gap-[18px] border-b border-line px-4" role="tablist" aria-label="Mock sections">
        {SECTIONS.map((s) => (
          <button key={s.value} type="button" role="tab" aria-selected={section === s.value} onClick={() => setSection(s.value)} className={cn("-mb-px border-b-2 pb-2", section === s.value ? "border-accent-line text-ink" : "border-transparent text-muted")}>
            {s.label}
          </button>
        ))}
      </div>
      <div className="min-h-0 flex-1 overflow-auto">
        {overview.isPending && <p className="px-4 py-3 text-muted">Loading</p>}
        {overview.isError && (
          <p role="alert" className="px-4 py-3 text-del">
            Could not load this mock.
          </p>
        )}
        {overview.data && section === "overview" && <OverviewPane tab={tab} />}
        {overview.data && section === "webhooks" && <WebhooksPane tab={tab} />}
        {overview.data && section === "sessions" && <SessionsPane tab={tab} />}
        {overview.data && section === "history" && <HistoryPane tab={tab} />}
      </div>
    </div>
  );
}

function CopyButton({ text, label = "Copy" }: { text: string; label?: string }) {
  const [done, setDone] = React.useState(false);
  return (
    <Button
      size="sm"
      onClick={() => {
        void navigator.clipboard?.writeText(text);
        setDone(true);
        setTimeout(() => setDone(false), 1500);
      }}
    >
      {done ? "Copied" : label}
    </Button>
  );
}

const HEADERS: Array<[string, string]> = [
  ["Mockrift-Session", "Keeps this call's data apart from other sessions. Reset one session without touching the rest."],
  ["Mockrift-Scenario", "Picks scenarios for this call only. Separate several with commas; later ones win."],
  ["Mockrift-Callback-Url", "On the call that creates a record: where its webhooks are sent instead of the receivers."],
  ["Idempotency-Key", "Repeat a call safely: the same key and body gets the first answer back."],
  ["Mockrift-Key", "The access key, when this mock requires one."],
];

const exportUrl = (slug: string, format: "postman" | "openapi") => `${url("/api/v1/mocks/by-slug/{slug}/export", { slug })}?format=${format}`;

function OverviewPane({ tab }: { tab: Tab }) {
  const queryClient = useQueryClient();
  const info = useServerInfo();
  const overview = useQuery({ queryKey: ["v2", "overview", tab.mockId], queryFn: ({ signal }) => fetchOverview(tab.mockId, signal) });
  const view = useQuery({ queryKey: ["v2", "mock", tab.mockId], queryFn: ({ signal }) => fetchMock(tab.mockId, signal) });
  const o = overview.data!;
  const base = mockUrl(info.data?.listenerBaseUrl, o.slug);
  const [name, setName] = React.useState(o.name);
  const [error, setError] = React.useState<string | undefined>();
  const [key, setKey] = React.useState<string | null>(null);
  const first = view.data?.endpoints[0];
  const curl = `curl -X ${first?.method ?? "GET"} ${base}${(first?.path ?? "/path").replace(/\{[^}]+\}/g, "1")} \\\n  -H "Mockrift-Session: my-test"${o.requireAccessKey ? ' \\\n  -H "Mockrift-Key: <access key>"' : ""}`;
  async function rename() {
    setError(undefined);
    try {
      await updateMockSettings(tab.mockId, view.data!.currentRevision, { name });
      await queryClient.invalidateQueries({ queryKey: ["v2"] });
    } catch (e) {
      setError(e instanceof SaveError ? e.message : "Could not reach the server.");
    }
  }
  async function toggleKey(on: boolean, rotate = false) {
    setError(undefined);
    try {
      const out = await setAccessKey(tab.mockId, on, rotate);
      setKey(out.accessKey ?? null);
      await queryClient.invalidateQueries({ queryKey: ["v2"] });
    } catch (e) {
      setError(e instanceof SaveError ? e.message : "Could not reach the server.");
    }
  }
  return (
    <div className="grid max-w-[900px] gap-4 px-4 py-3" data-testid="overview-pane">
      <div className="grid gap-1">
        <span className="font-semibold">URL</span>
        <div className="flex items-center gap-2">
          <code className="min-w-0 flex-1 truncate rounded-base border border-line bg-bg px-2.5 py-1.5 font-mono text-mono">{base}</code>
          <CopyButton text={base} label="Copy URL" />
        </div>
        <p className="text-muted" data-testid="live-line">
          Live, revision {o.revision}
          {o.savedBy ? `, saved by ${o.savedBy}` : ""}
          {o.savedAt ? ` ${when(o.savedAt)}` : ""}.
        </p>
      </div>
      <div className="grid gap-1">
        <span className="font-semibold">Headers your app and tests can send</span>
        <div className="rounded-base border border-line">
          {HEADERS.map(([h, d]) => (
            <div key={h} className="grid grid-cols-[210px_minmax(0,1fr)] border-t border-line first:border-t-0">
              <code className="border-r border-line px-2.5 py-[7px] font-mono text-mono">{h}</code>
              <span className="px-2.5 py-[7px] text-muted">{d}</span>
            </div>
          ))}
        </div>
      </div>
      <div className="grid gap-1">
        <span className="font-semibold">Try it</span>
        <pre className="m-0 overflow-auto rounded-base border border-line bg-bg px-3 py-2 font-mono text-mono">{curl}</pre>
        <div>
          <CopyButton text={curl} label="Copy cURL" />
        </div>
      </div>
      <div className="grid gap-1">
        <span className="font-semibold">Export</span>
        <p className="text-muted">Paths, methods and response examples only: no ids, secrets or stored data.</p>
        <div className="flex gap-1.5">
          <a className="rounded-base border border-line px-2.5 py-1.5 text-ink hover:bg-hover" href={exportUrl(o.slug, "postman")} download data-testid="export-postman">
            Postman collection
          </a>
          <a className="rounded-base border border-line px-2.5 py-1.5 text-ink hover:bg-hover" href={exportUrl(o.slug, "openapi")} download data-testid="export-openapi">
            OpenAPI 3
          </a>
        </div>
      </div>
      <div className="grid gap-1.5">
        <span className="font-semibold">Name</span>
        <div className="flex items-center gap-2">
          <Input aria-label="Mock name" value={name} onChange={(e) => setName(e.target.value)} className="max-w-[320px]" />
          <Button onClick={() => void rename()} disabled={name.trim() === "" || name === o.name}>
            Rename
          </Button>
        </div>
      </div>
      <div className="grid gap-1.5">
        <span className="font-semibold">Access key</span>
        <label className="flex items-center gap-2">
          <Switch checked={o.requireAccessKey} onChange={(on) => void toggleKey(on)} label="Require access key" />
          <span>{o.requireAccessKey ? "Calls need the key" : "Off. Anyone who can reach this server can call the mock."}</span>
          {o.requireAccessKey && (
            <Button size="sm" onClick={() => void toggleKey(true, true)}>
              New key
            </Button>
          )}
        </label>
        {key && <SecretOnce label="Access key" secret={key} onDone={() => setKey(null)} />}
      </div>
      {error && (
        <p role="alert" className="text-del">
          {error}
        </p>
      )}
    </div>
  );
}

function WebhooksPane({ tab }: { tab: Tab }) {
  const queryClient = useQueryClient();
  const overview = useQuery({ queryKey: ["v2", "overview", tab.mockId], queryFn: ({ signal }) => fetchOverview(tab.mockId, signal) });
  const view = useQuery({ queryKey: ["v2", "mock", tab.mockId], queryFn: ({ signal }) => fetchMock(tab.mockId, signal) });
  const deliveries = useQuery({ queryKey: ["v2", "deliveries", tab.mockId], queryFn: ({ signal }) => listDeliveries(tab.mockId, signal), refetchInterval: 3000 });
  const [url, setUrl] = React.useState("");
  const [error, setError] = React.useState<string | undefined>();
  const [secret, setSecret] = React.useState<string | null>(null);
  const [open, setOpen] = React.useState<string | null>(null);
  const receivers = overview.data!.receivers;
  async function save(next: string[]) {
    setError(undefined);
    try {
      await updateMockSettings(tab.mockId, view.data!.currentRevision, { receivers: next });
      setUrl("");
      await queryClient.invalidateQueries({ queryKey: ["v2"] });
    } catch (e) {
      if (e instanceof SaveError && e.fields.length > 0) setError(e.fields[0]!.message);
      else setError(e instanceof SaveError ? e.message : "Could not reach the server.");
    }
  }
  async function rotate() {
    try {
      setSecret((await rotateSigningSecret(tab.mockId)).signingSecret);
    } catch (e) {
      setError(e instanceof SaveError ? e.message : "Could not reach the server.");
    }
  }
  return (
    <div className="grid max-w-[900px] gap-4 px-4 py-3" data-testid="webhooks-pane">
      <div className="grid gap-1.5">
        <span className="font-semibold">Receivers</span>
        {receivers.length === 0 && <p className="text-muted">No receivers. Webhooks of records without their own callback URL are not sent anywhere.</p>}
        {receivers.map((r) => (
          <div key={r.url} className="flex flex-wrap items-center gap-2 rounded-base border border-line px-2.5 py-1.5">
            <code className="min-w-0 flex-1 truncate font-mono text-mono">{r.url}</code>
            <span className={r.allowed ? "text-get" : "text-del"}>{r.allowed ? "Host allowed" : (r.problem ?? "Host not allowed")}</span>
            <button type="button" aria-label={`Remove ${r.url}`} className="px-1 text-faint hover:text-ink" onClick={() => void save(receivers.filter((x) => x.url !== r.url).map((x) => x.url))}>
              ×
            </button>
          </div>
        ))}
        <form
          className="flex items-center gap-1.5"
          onSubmit={(e) => {
            e.preventDefault();
            if (url.trim()) void save([...receivers.map((r) => r.url), url.trim()]);
          }}
        >
          <Input aria-label="Receiver URL" value={url} placeholder="https://receiver.example/hook" onChange={(e) => setUrl(e.target.value)} className="max-w-[460px] font-mono text-mono" />
          <Button type="submit" disabled={url.trim() === ""}>
            Add receiver
          </Button>
        </form>
        {error && (
          <p role="alert" className="text-del">
            {error}
          </p>
        )}
      </div>
      <div className="grid gap-1.5">
        <span className="font-semibold">Signing secret</span>
        <p className="text-muted">Every webhook carries Mockrift-Signature: v1=HMAC-SHA256 of the timestamp, a dot and the body. The secret is shown once.</p>
        <div>
          <Button onClick={() => void rotate()}>Rotate secret</Button>
        </div>
        {secret && <SecretOnce label="Signing secret" secret={secret} onDone={() => setSecret(null)} />}
      </div>
      <div className="grid gap-1.5">
        <span className="font-semibold">Recent deliveries</span>
        {deliveries.data?.items.length === 0 && <p className="text-muted">No webhooks yet.</p>}
        <div className="rounded-base border border-line" role="table" aria-label="Deliveries">
          {deliveries.data?.items.map((d) => (
            <DeliveryRow key={d.eventId + d.url} d={d} open={open === d.eventId + d.url} onToggle={() => setOpen(open === d.eventId + d.url ? null : d.eventId + d.url)} mockId={tab.mockId} />
          ))}
        </div>
      </div>
    </div>
  );
}

function statusText(d: MockDelivery): string {
  if (d.status === "DONE") return "Delivered";
  if (d.status === "PENDING") return d.attempts > 0 ? "Waiting to retry" : "Waiting";
  if (d.status === "LEASED") return "Sending";
  if (d.lastError === "BLOCKED") return `Not delivered: ${d.host ?? "the host"} is outside the hosts this server allows.`;
  if (d.lastError === "SUPPRESSED") return "Not delivered: a scenario dropped it";
  return "Failed";
}

function DeliveryRow({ d, open, onToggle, mockId }: { d: MockDelivery; open: boolean; onToggle: () => void; mockId: string }) {
  const detail = useQuery({ queryKey: ["v2", "delivery", mockId, d.eventId], queryFn: ({ signal }) => getDelivery(mockId, d.eventId, signal), enabled: open });
  return (
    <div role="row" className="border-t border-line first:border-t-0">
      <button type="button" onClick={onToggle} aria-expanded={open} className="grid w-full grid-cols-[96px_minmax(0,1fr)_minmax(0,1.2fr)_70px] items-center gap-3 px-2.5 py-1.5 text-left hover:bg-hover">
        <span className="font-mono text-small text-muted">{clock(d.occurredAt)}</span>
        <span className="truncate font-mono text-mono">{d.eventType}</span>
        <span className={cn("truncate", d.status === "DONE" ? "text-get" : d.status === "DEAD" ? "text-del" : "text-muted")}>{statusText(d)}</span>
        <span className="text-right text-muted">{d.attempts}/{d.maxAttempts}</span>
      </button>
      {open && (
        <div className="grid gap-1 border-t border-line bg-side px-3 py-2">
          <span className="text-muted">To {d.url}, session {d.session}</span>
          {detail.data?.attempts.map((a) => (
            <div key={a.attemptId} className="font-mono text-[12px]">
              {clock(a.startedAt)} {a.outcome} {a.responseCode ?? ""} {a.durationMs ?? ""} ms
              <div className="text-muted">Mockrift-Attempt-Id: {a.attemptId}</div>
              <div className="text-muted">Mockrift-Timestamp: {a.timestamp}</div>
              {a.signature && <div className="text-muted">Mockrift-Signature: {a.signature}</div>}
            </div>
          ))}
          {detail.data && <pre className="m-0 max-h-48 overflow-auto font-mono text-[12px]">{JSON.stringify(detail.data.payload, null, 2)}</pre>}
        </div>
      )}
    </div>
  );
}

function SessionsPane({ tab }: { tab: Tab }) {
  const queryClient = useQueryClient();
  const sessions = useQuery({ queryKey: ["v2", "sessions", tab.mockId], queryFn: ({ signal }) => listSessions(tab.mockId, signal), refetchInterval: 4000 });
  const [confirm, setConfirm] = React.useState<{ session: string; records: number } | null>(null);
  const [error, setError] = React.useState<string | undefined>();
  async function reset(session: string, yes = false) {
    setError(undefined);
    try {
      await resetSession(tab.mockId, session, yes);
      setConfirm(null);
      await queryClient.invalidateQueries({ queryKey: ["v2"] });
    } catch (e) {
      if (e instanceof SaveError && e.code === "CONFIRM_REQUIRED") {
        setConfirm({ session, records: Number((e.details[0] as { records?: number })?.records ?? 0) });
      } else {
        setError(e instanceof SaveError ? e.message : "Could not reach the server.");
      }
    }
  }
  return (
    <div className="grid max-w-[900px] gap-2 px-4 py-3" data-testid="sessions-pane">
      <p className="text-muted">Data is kept per session. Send Mockrift-Session with a call to use your own; unused sessions are removed after 24 hours.</p>
      <div className="rounded-base border border-line" role="table" aria-label="Sessions">
        <div role="row" className="grid grid-cols-[minmax(0,1.4fr)_90px_90px_minmax(0,1fr)_80px] gap-3 border-b border-line bg-bar px-2.5 py-2 text-[12px] text-muted">
          <span>Session</span>
          <span>Records</span>
          <span>Pending</span>
          <span>Last used</span>
          <span />
        </div>
        {sessions.data?.items.map((s) => (
          <div key={s.key} role="row" className="grid grid-cols-[minmax(0,1.4fr)_90px_90px_minmax(0,1fr)_80px] items-center gap-3 border-b border-line px-2.5 py-1.5 last:border-b-0">
            <span className="truncate font-mono text-mono">{s.key === "shared" ? "shared data" : s.key}</span>
            <span>{s.records}</span>
            <span>{s.pending}</span>
            <span className="text-muted">{s.lastUsedAt ? when(s.lastUsedAt) : "not used yet"}</span>
            <Button size="sm" onClick={() => void reset(s.key)}>
              Reset
            </Button>
          </div>
        ))}
      </div>
      {error && (
        <p role="alert" className="text-del">
          {error}
        </p>
      )}
      {confirm && (
        <Dialog
          title="Reset shared data?"
          onClose={() => setConfirm(null)}
          testId="reset-shared"
          footer={
            <>
              <Button onClick={() => setConfirm(null)}>Cancel</Button>
              <Button variant="default" onClick={() => void reset(confirm.session, true)}>
                Reset
              </Button>
            </>
          }
        >
          <p>{confirm.records} record{confirm.records === 1 ? "" : "s"} and pending state changes are removed. Sessions are not affected.</p>
        </Dialog>
      )}
    </div>
  );
}

function HistoryPane({ tab }: { tab: Tab }) {
  const queryClient = useQueryClient();
  const revisions = useQuery({ queryKey: ["v2", "revisions", tab.mockId], queryFn: ({ signal }) => listRevisions(tab.mockId, signal) });
  const [picked, setPicked] = React.useState<number | null>(null);
  const [error, setError] = React.useState<string | undefined>();
  const [reset, setReset] = React.useState<{ number: number; items: Array<{ kind: "endpoint" | "resource" | "scenario"; id: string }> | null; details: ResetDetail[] } | null>(null);
  async function restore(number: number, items: Array<{ kind: "endpoint" | "resource" | "scenario"; id: string }> | null, confirmReset = false) {
    setError(undefined);
    try {
      await restoreRevision(tab.mockId, number, items, confirmReset);
      setReset(null);
      await queryClient.invalidateQueries({ queryKey: ["v2"] });
    } catch (e) {
      if (e instanceof SaveError && e.code === "RESET_REQUIRED") setReset({ number, items, details: e.details as unknown as ResetDetail[] });
      else setError(e instanceof SaveError ? e.message : "Could not reach the server.");
    }
  }
  return (
    <div className="grid max-w-[1000px] gap-2 px-4 py-3" data-testid="history-pane">
      <p className="text-muted">Restoring creates a new revision. Restoring a state change asks before clearing data.</p>
      <div className="rounded-base border border-line" role="table" aria-label="Revisions">
        {revisions.data?.items.map((r) => {
          const changes = r.itemsChanged as unknown as Array<{ kind: "endpoint" | "resource" | "scenario"; id: string; label: string; change: string }>;
          return (
            <div key={r.number} role="row" className="border-t border-line first:border-t-0">
              <div className="grid grid-cols-[64px_minmax(0,1fr)_minmax(0,1fr)_auto] items-center gap-3 px-2.5 py-1.5">
                <span className="font-mono text-mono">rev {r.number}</span>
                <span className="truncate">{r.by}, {when(r.at)}</span>
                <span className="truncate text-muted">{changes.length === 0 ? r.kind : changes.map((c) => `${c.change} ${c.label}`).join(", ")}</span>
                <span className="flex gap-1.5">
                  <Button size="sm" onClick={() => setPicked(picked === r.number ? null : r.number)} aria-expanded={picked === r.number}>
                    View changes
                  </Button>
                  <Button size="sm" onClick={() => void restore(r.number, null)} disabled={r.number === revisions.data!.items[0]!.number}>
                    Restore mock
                  </Button>
                </span>
              </div>
              {picked === r.number && <RevisionDiff tab={tab} number={r.number} changes={changes} onRestoreItem={(it) => void restore(r.number, [it])} />}
            </div>
          );
        })}
      </div>
      {error && (
        <p role="alert" className="text-del">
          {error}
        </p>
      )}
      {reset && <ResetDialog details={reset.details} busy={false} onClose={() => setReset(null)} onConfirm={() => void restore(reset.number, reset.items, true)} />}
    </div>
  );
}

function RevisionDiff({ tab, number, changes, onRestoreItem }: { tab: Tab; number: number; changes: Array<{ kind: "endpoint" | "resource" | "scenario"; id: string; label: string; change: string }>; onRestoreItem: (i: { kind: "endpoint" | "resource" | "scenario"; id: string }) => void }) {
  const [sel, setSel] = React.useState(0);
  const then = useQuery({ queryKey: ["v2", "revision", tab.mockId, number], queryFn: ({ signal }) => getRevision(tab.mockId, number, signal) });
  const before = useQuery({ queryKey: ["v2", "revision", tab.mockId, number - 1], queryFn: ({ signal }) => getRevision(tab.mockId, number - 1, signal), enabled: number > 1 });
  const change = changes[sel];
  if (!change) return <p className="border-t border-line px-3 py-2 text-muted">This revision changed no items.</p>;
  const find = (snap: typeof then.data) => (snap ? ((snap as unknown as Record<string, Array<Record<string, Json>>>)[change.kind + "s"] ?? []).find((i) => i.id === change.id) : undefined);
  const lines = diffLines(JSON.stringify(strip(find(before.data)), null, 2), JSON.stringify(strip(find(then.data)), null, 2));
  return (
    <div className="grid gap-1.5 border-t border-line bg-side px-3 py-2">
      <div className="flex flex-wrap items-center gap-2">
        <Select label="Changed item" value={String(sel)} options={changes.map((c, i) => ({ value: String(i), label: `${c.change} ${c.label}` }))} onChange={(v) => setSel(Number(v))} className="w-72" />
        <Button size="sm" onClick={() => onRestoreItem({ kind: change.kind, id: change.id })}>
          Restore this item
        </Button>
      </div>
      <pre className="m-0 max-h-72 overflow-auto font-mono text-[12px]" aria-label="Changes">
        {lines.map((l, i) => (
          <span key={i} className={cn("block whitespace-pre-wrap", l.kind === "add" && "bg-accent/15", l.kind === "del" && "text-del")}>
            {l.kind === "add" ? "+ " : l.kind === "del" ? "- " : "  "}
            {l.text}
          </span>
        ))}
      </pre>
    </div>
  );
}

function strip(item: Record<string, Json> | undefined): Json {
  if (!item) return null;
  const { touchedRevision: _t, updatedBy: _u, updatedAt: _a, ...rest } = item;
  void _t;
  void _u;
  void _a;
  return rest;
}
