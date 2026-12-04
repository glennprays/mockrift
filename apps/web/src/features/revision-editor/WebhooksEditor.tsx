import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import type { WebhookDef } from "@/lib/api";

function newWebhook(existing: WebhookDef[]): WebhookDef {
  const taken = new Set(existing.map((w) => w.name));
  let name = "merchant";
  for (let n = 2; taken.has(name); n++) {
    name = `hook${n}`;
  }
  return { name, url: "http://localhost:9000/webhooks" };
}

export function WebhooksEditor({
  webhooks,
  errors,
  onChange,
}: {
  webhooks: WebhookDef[];
  errors: Array<{ pointer?: string | null; code: string; message: string }>;
  onChange: (next: WebhookDef[], renamed?: { from: string; to: string }) => void;
}) {
  const patch = (i: number, p: Partial<WebhookDef>) => {
    const next = webhooks.map((w, j) => (j === i ? { ...w, ...p } : w));
    onChange(next, p.name !== undefined && p.name !== webhooks[i]!.name ? { from: webhooks[i]!.name, to: p.name } : undefined);
  };
  return (
    <Card data-testid="webhooks-editor">
      <CardHeader>
        <CardTitle className="text-sm">Webhooks</CardTitle>
        <CardDescription className="text-xs">
          Callbacks sent when a transition commits. Duplicates re-send the same event after the first success.
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-3">
        {webhooks.length === 0 && <p className="text-sm text-muted-foreground">No webhooks.</p>}
        {webhooks.map((w, i) => {
          const own = errors.filter((e) => (e.pointer ?? "").startsWith(`/webhooks/${i}`));
          return (
            <section key={i} className="space-y-2 rounded-md border p-3" data-testid={`webhook-${i}`}>
              <div className="flex flex-wrap items-end gap-2">
                <div className="space-y-1">
                  <Label htmlFor={`webhook-${i}-name`}>Name</Label>
                  <Input id={`webhook-${i}-name`} value={w.name} onChange={(e) => patch(i, { name: e.target.value })} className="w-40 font-mono" />
                </div>
                <div className="flex-1 space-y-1">
                  <Label htmlFor={`webhook-${i}-url`}>URL</Label>
                  <Input id={`webhook-${i}-url`} value={w.url} onChange={(e) => patch(i, { url: e.target.value })} className="font-mono" />
                </div>
                <div className="space-y-1">
                  <Label htmlFor={`webhook-${i}-attempts`}>Max attempts</Label>
                  <Input
                    id={`webhook-${i}-attempts`}
                    type="number"
                    min={1}
                    max={10}
                    value={w.retry?.maxAttempts ?? ""}
                    placeholder="5"
                    onChange={(e) => {
                      const retry = { ...(w.retry ?? {}) };
                      if (e.target.value === "") delete retry.maxAttempts;
                      else retry.maxAttempts = Number(e.target.value);
                      patch(i, { retry: Object.keys(retry).length > 0 ? retry : undefined });
                    }}
                    className="w-28"
                  />
                </div>
                <div className="space-y-1">
                  <Label htmlFor={`webhook-${i}-dups`}>Duplicates</Label>
                  <Input
                    id={`webhook-${i}-dups`}
                    type="number"
                    min={0}
                    max={5}
                    value={w.duplicates ?? 0}
                    onChange={(e) => patch(i, { duplicates: Number(e.target.value) === 0 ? undefined : Number(e.target.value) })}
                    className="w-24"
                  />
                </div>
                <Button
                  variant="ghost"
                  size="sm"
                  aria-label={`Remove webhook ${i + 1}`}
                  onClick={() => onChange(webhooks.filter((_, j) => j !== i), { from: w.name, to: "" })}
                >
                  Remove webhook
                </Button>
              </div>
              {own.map((e, k) => (
                <p key={k} className="text-xs text-destructive" role="alert">
                  {e.code}: {e.message}
                </p>
              ))}
            </section>
          );
        })}
        <Button variant="secondary" size="sm" onClick={() => onChange([...webhooks, newWebhook(webhooks)])}>
          Add webhook
        </Button>
      </CardContent>
    </Card>
  );
}
