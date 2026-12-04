import * as React from "react";

import { getAdminToken, setAdminToken } from "@/lib/api";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";

/** Browser-side admin token for servers started with MOCKRIFT_ADMIN_TOKEN. The stored value is never displayed. */
export function AdminTokenSettings() {
  const [token, setToken] = React.useState("");
  const [stored, setStored] = React.useState(() => getAdminToken() !== "");
  const [status, setStatus] = React.useState<string | null>(null);

  function save() {
    setAdminToken(token);
    setToken("");
    const has = getAdminToken() !== "";
    setStored(has);
    setStatus(has ? "Admin token saved in this browser." : "Admin token cleared.");
  }

  function clear() {
    setAdminToken("");
    setToken("");
    setStored(false);
    setStatus("Admin token cleared.");
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle>Admin token</CardTitle>
        <CardDescription>
          Needed when the server runs with MOCKRIFT_ADMIN_TOKEN. Stored only in this browser and sent as a Bearer
          header on management requests.
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="admin-token">Token</Label>
          <Input
            id="admin-token"
            type="password"
            autoComplete="off"
            value={token}
            placeholder={stored ? "A token is stored; enter a new one to replace it" : "Paste the admin token"}
            onChange={(e) => setToken(e.target.value)}
          />
        </div>
        <div className="flex gap-2">
          <Button type="button" onClick={save} disabled={token.trim() === ""}>
            Save token
          </Button>
          <Button type="button" variant="outline" onClick={clear} disabled={!stored}>
            Clear token
          </Button>
        </div>
        {status && (
          <p role="status" className="text-sm text-muted-foreground">
            {status}
          </p>
        )}
      </CardContent>
    </Card>
  );
}
