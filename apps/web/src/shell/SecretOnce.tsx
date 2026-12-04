import * as React from "react";

import { Button } from "@/components/ui/button";

/** Shows a generated secret exactly once. Nothing here is stored; closing it discards the value. */
export function SecretOnce({ label, secret, onDone }: { label: string; secret: string; onDone: () => void }) {
  const [copied, setCopied] = React.useState(false);
  return (
    <div className="grid gap-2">
      <p className="text-muted">{label}. Copy it now; it is not shown again.</p>
      <code className="block break-all border border-line bg-bg p-2.5 font-mono text-mono" data-testid="secret-once">
        {secret}
      </code>
      <div className="flex gap-1.5">
        <Button
          onClick={() => {
            void navigator.clipboard?.writeText(secret).then(() => setCopied(true));
          }}
        >
          {copied ? "Copied" : "Copy"}
        </Button>
        <Button variant="default" onClick={onDone}>
          Done
        </Button>
      </div>
    </div>
  );
}
