import * as React from "react";

import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { DurationInput } from "@/components/ui/duration-input";
import { Input } from "@/components/ui/input";
import { IntegerInput } from "@/components/ui/integer-input";
import { Select } from "@/components/ui/combo";
import { cn } from "@/lib/utils";
import type { EndpointItem, ResponseDef, Rule } from "@/lib/v2";
import { bodyToText, textToBody } from "./body";
import { CodeArea, ErrorLine, KeyValueEditor, useFieldError, useFieldErrors } from "./fields";

const SOURCES = [
  { value: "header", label: "Header" },
  { value: "query", label: "Query parameter" },
  { value: "path", label: "Path parameter" },
  { value: "body", label: "Body field" },
];
const OPS = [
  { value: "equals", label: "equals" },
  { value: "not_equals", label: "does not equal" },
  { value: "contains", label: "contains" },
  { value: "exists", label: "exists" },
];

export function describeRule(rule: Rule | null): string {
  if (!rule) return "Default";
  const where = { header: "header", query: "query", path: "path", body: "body" }[rule.source];
  const op = { equals: "=", not_equals: "!=", contains: "contains", exists: "exists" }[rule.op];
  return rule.op === "exists" ? `When ${where} ${rule.name} exists` : `When ${where} ${rule.name} ${op} ${rule.value}`;
}

function statusText(status: number): string {
  return (
    { 200: "OK", 201: "Created", 202: "Accepted", 204: "No content", 400: "Bad request", 401: "Unauthorized", 402: "Payment required", 403: "Forbidden", 404: "Not found", 409: "Conflict", 422: "Unprocessable", 429: "Too many requests", 500: "Server error", 502: "Bad gateway", 503: "Unavailable", 504: "Timeout" }[status] ?? ""
  );
}

export function statusColor(status: number): string {
  return status >= 400 ? "text-del" : "text-get";
}

/** Left: the responses in the order their rules are checked. Right: the selected response. */
export function ResponsesEditor({
  endpoint,
  onChange,
  fromAgent,
  tabKey,
}: {
  endpoint: EndpointItem;
  onChange: (next: EndpointItem) => void;
  fromAgent: boolean;
  tabKey: string;
}) {
  const [selected, setSelected] = React.useState(0);
  const [rule, setRule] = React.useState(false);
  const index = Math.min(selected, endpoint.responses.length - 1);
  const response = endpoint.responses[index]!;
  const at = `responses[${index}]`;

  function patch(update: Partial<ResponseDef>) {
    onChange({ ...endpoint, responses: endpoint.responses.map((r, i) => (i === index ? { ...r, ...update } : r)) });
  }
  function add() {
    const hasDefault = endpoint.responses.some((r) => r.rule === null);
    const next: ResponseDef = {
      name: "",
      status: 200,
      delayMs: 0,
      headers: {},
      body: null,
      rule: hasDefault ? { source: "header", name: "", op: "equals", value: "" } : null,
    };
    onChange({ ...endpoint, responses: [...endpoint.responses, next] });
    setSelected(endpoint.responses.length);
    if (hasDefault) setRule(true);
  }
  function remove() {
    const rest = endpoint.responses.filter((_, i) => i !== index);
    // the default must stay: when the default is deleted, the first remaining response becomes it
    const fixed = rest.some((r) => r.rule === null) || rest.length === 0 ? rest : rest.map((r, i) => (i === 0 ? { ...r, rule: null } : r));
    onChange({ ...endpoint, responses: fixed });
    setSelected(Math.max(0, index - 1));
  }
  function move(delta: -1 | 1) {
    const to = index + delta;
    if (to < 0 || to >= endpoint.responses.length) return;
    const list = [...endpoint.responses];
    [list[index], list[to]] = [list[to]!, list[index]!];
    onChange({ ...endpoint, responses: list });
    setSelected(to);
  }

  const statusError = useFieldError(`${at}.status`);
  const delayError = useFieldError(`${at}.delayMs`);
  const headersError = useFieldError(`${at}.headers`);
  const bodyError = useFieldError(`${at}.body`);
  const ruleErrors = useFieldErrors(`${at}.rule`);
  const listError = useFieldError("responses");

  return (
    <div className="grid min-h-full grid-cols-[220px_minmax(0,1fr)] max-[900px]:grid-cols-1" data-testid="responses-editor">
      <div className="border-r border-line py-2 max-[900px]:border-r-0 max-[900px]:border-b" role="listbox" aria-label="Responses">
        {endpoint.responses.map((r, i) => (
          <button
            key={r.id ?? i}
            type="button"
            role="option"
            aria-selected={i === index}
            onClick={() => setSelected(i)}
            className={cn("grid w-full gap-px px-3.5 py-[7px] text-left hover:bg-hover", i === index && "bg-field shadow-[inset_2px_0_0_var(--mr-accent-line)]")}
          >
            <span className={cn("font-mono text-mono", statusColor(r.status))}>
              {r.status} {statusText(r.status)}
            </span>
            <small className="text-[11.5px] text-muted">{describeRule(r.rule)}</small>
          </button>
        ))}
        <button type="button" onClick={add} className="mt-1 w-full px-3.5 py-[7px] text-left text-muted hover:text-ink">
          + Add response
        </button>
        <ErrorLine id="responses-error" message={listError} />
      </div>

      <div className="grid content-start gap-3 px-4 py-3">
        {fromAgent && (
          <div className="flex flex-wrap items-center gap-2.5 rounded-base border border-line border-l-2 border-l-accent-line px-3 py-2" data-testid="agent-note">
            <span>Added by the agent. Not saved yet.</span>
            <span className="text-muted">Send to try it, then Save.</span>
          </div>
        )}
        <div className="max-w-[760px] rounded-base border border-line px-2.5 py-2">
          <span className="text-muted">Used when</span>{" "}
          <span className="font-mono text-mono" data-testid="used-when">
            {response.rule ? describeRule(response.rule).replace(/^When /, "") : "no other response applies"}
          </span>
          {response.rule && (
            <Button variant="ghost" size="sm" className="ml-2" onClick={() => setRule(true)}>
              Edit rule
            </Button>
          )}
          {ruleErrors.map((m, i) => (
            <p key={i} role="alert" className="text-small text-del">
              {m}
            </p>
          ))}
        </div>

        <div className="grid max-w-[760px] grid-cols-[130px_minmax(0,1fr)] rounded-base border border-line">
          <label htmlFor={`${tabKey}-status`} className="border-b border-r border-line px-2.5 py-[7px] text-muted">
            Status
          </label>
          <div className="border-b border-line px-1.5 py-1">
            <IntegerInput
              id={`${tabKey}-status`}
              value={response.status}
              aria-invalid={statusError ? true : undefined}
              aria-describedby={statusError ? `${tabKey}-status-err` : undefined}
              onChange={(v) => patch({ status: v ?? 0 })}
              className="w-24 border-0 bg-transparent"
            />
            <ErrorLine id={`${tabKey}-status-err`} message={statusError} />
          </div>
          <label htmlFor={`${tabKey}-delay`} className="border-b border-r border-line px-2.5 py-[7px] text-muted">
            Delay
          </label>
          <div className="border-b border-line px-1.5 py-1">
            <DurationInput id={`${tabKey}-delay`} label="Delay" valueMs={response.delayMs} max={60_000} onChange={(ms) => patch({ delayMs: ms })} invalid={!!delayError} className="w-28 border-0 bg-transparent" />
            <ErrorLine id={`${tabKey}-delay-err`} message={delayError} />
          </div>
          <span className="border-r border-line px-2.5 py-[7px] text-muted">Headers</span>
          <div className="px-0 py-0">
            <KeyValueEditor label="Response header" value={response.headers} resetKey={`${tabKey}:${index}`} onChange={(headers) => patch({ headers })} addLabel="+ Add header" keyPlaceholder="Content-Type" valuePlaceholder="application/json" />
            <ErrorLine id={`${tabKey}-headers-err`} message={headersError} />
          </div>
        </div>

        <BodyField tabKey={`${tabKey}:${index}`} body={response.body} onChange={(body) => patch({ body })} error={bodyError} />
        <ExampleRequest tabKey={`${tabKey}:${index}`} response={response} onChange={(exampleRequest) => patch({ exampleRequest })} />
        <p className="text-muted">
          Template values: <code className="font-mono text-mono text-ink">{"{{uuid}}"}</code> <code className="font-mono text-mono text-ink">{"{{now}}"}</code>{" "}
          <code className="font-mono text-mono text-ink">{"{{request.body.*}}"}</code> <code className="font-mono text-mono text-ink">{"{{path.*}}"}</code>{" "}
          <code className="font-mono text-mono text-ink">{"{{record.*}}"}</code>
        </p>
        <div className="flex gap-1.5">
          <Button size="sm" onClick={() => move(-1)} disabled={index === 0}>
            Check earlier
          </Button>
          <Button size="sm" onClick={() => move(1)} disabled={index === endpoint.responses.length - 1}>
            Check later
          </Button>
          <Button size="sm" variant="destructive" onClick={remove} disabled={endpoint.responses.length <= 1}>
            Remove response
          </Button>
        </div>
      </div>
      {rule && response.rule && (
        <RuleDialog
          rule={response.rule}
          onClose={() => setRule(false)}
          onSave={(r) => {
            patch({ rule: r });
            setRule(false);
          }}
        />
      )}
    </div>
  );
}

/** What Send posts to this endpoint: the request body and headers for trying this response. */
function ExampleRequest({ tabKey, response, onChange }: { tabKey: string; response: ResponseDef; onChange: (r: NonNullable<ResponseDef["exampleRequest"]>) => void }) {
  const current = response.exampleRequest ?? { headers: {}, body: null };
  const [text, setText] = React.useState(() => bodyToText(current.body));
  const [seen, setSeen] = React.useState(tabKey);
  if (seen !== tabKey) {
    setSeen(tabKey);
    setText(bodyToText(current.body));
  }
  return (
    <details className="max-w-[760px]" open={current.body !== null || Object.keys(current.headers).length > 0}>
      <summary className="cursor-pointer text-muted">Example request, used by Send</summary>
      <div className="mt-2 grid gap-2">
        <KeyValueEditor label="Request header" value={current.headers} resetKey={tabKey} onChange={(headers) => onChange({ ...current, headers })} addLabel="+ Add header" keyPlaceholder="X-Tier" valuePlaceholder="gold" />
        <CodeArea
          label="Request body"
          value={text}
          minRows={4}
          onChange={(t) => {
            setText(t);
            onChange({ ...current, body: textToBody(t) });
          }}
        />
      </div>
    </details>
  );
}

/** Keeps what was typed while it is not yet valid JSON; the stored body is a JSON value when it parses. */
function BodyField({ tabKey, body, onChange, error }: { tabKey: string; body: ResponseDef["body"]; onChange: (b: ResponseDef["body"]) => void; error?: string }) {
  const [text, setText] = React.useState(() => bodyToText(body));
  const [seen, setSeen] = React.useState(tabKey);
  if (seen !== tabKey) {
    setSeen(tabKey);
    setText(bodyToText(body));
  }
  const parseNote = text.trim().startsWith("{") || text.trim().startsWith("[") ? (typeof textToBody(text) === "string" ? "This is not valid JSON yet, so it is sent as plain text." : null) : null;
  return (
    <div className="grid gap-1">
      <span className="font-semibold">Body</span>
      <CodeArea
        label="Response body"
        value={text}
        invalid={!!error}
        describedBy={error ? "body-err" : undefined}
        onChange={(t) => {
          setText(t);
          onChange(textToBody(t));
        }}
      />
      <ErrorLine id="body-err" message={error} />
      {parseNote && <p className="text-small text-muted">{parseNote}</p>}
    </div>
  );
}

function RuleDialog({ rule, onSave, onClose }: { rule: Rule; onSave: (r: Rule) => void; onClose: () => void }) {
  const [draft, setDraft] = React.useState<Rule>(rule);
  const hint = { header: "X-Tier", query: "mode", path: "id", body: "amount, or customer.id" }[draft.source];
  return (
    <Dialog
      title="Used when"
      onClose={onClose}
      testId="rule-dialog"
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="default" onClick={() => onSave(draft)} disabled={draft.name.trim() === ""}>
            Use this rule
          </Button>
        </>
      }
    >
      <div className="grid gap-1">
        <span className="text-muted">Check</span>
        <Select label="Rule source" value={draft.source} options={SOURCES} onChange={(v) => setDraft({ ...draft, source: v as Rule["source"] })} />
      </div>
      <label className="grid gap-1">
        <span className="text-muted">Name</span>
        <Input value={draft.name} placeholder={hint} onChange={(e) => setDraft({ ...draft, name: e.target.value })} />
      </label>
      <div className="grid gap-1">
        <span className="text-muted">Compare</span>
        <Select label="Rule comparison" value={draft.op} options={OPS} onChange={(v) => setDraft({ ...draft, op: v as Rule["op"] })} />
      </div>
      {draft.op !== "exists" && (
        <label className="grid gap-1">
          <span className="text-muted">Value</span>
          <Input value={draft.value} onChange={(e) => setDraft({ ...draft, value: e.target.value })} />
        </label>
      )}
    </Dialog>
  );
}
