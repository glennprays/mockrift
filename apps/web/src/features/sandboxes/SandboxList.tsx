import * as React from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { archiveSandbox, createSandbox, fetchSandboxes, type Sandbox } from "@/lib/api";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";

const SLUG_PATTERN = /^[a-z0-9-]+$/;
const PAGE_SIZE = 20;

type StatusFilter = "ACTIVE" | "ARCHIVED";

/** Extracts a displayable message from any thrown error (API shape or native). */
function errorMessage(err: unknown): string {
  const e = err as { message?: unknown } | null;
  if (e && typeof e === "object" && typeof e.message === "string" && e.message.length > 0) {
    return e.message;
  }
  return err instanceof Error ? err.message : "request failed";
}

export function SandboxList() {
  const queryClient = useQueryClient();
  const [statusFilter, setStatusFilter] = React.useState<StatusFilter>("ACTIVE");
  const [page, setPage] = React.useState(0);

  const sandboxes = useQuery({
    queryKey: ["sandboxes", statusFilter, page],
    queryFn: ({ signal }) => fetchSandboxes(statusFilter, page, PAGE_SIZE, signal),
  });

  const [name, setName] = React.useState("");
  const [slug, setSlug] = React.useState("");
  const [formError, setFormError] = React.useState<string | null>(null);

  const create = useMutation({
    mutationFn: () => createSandbox(name.trim(), slug.trim()),
    onSuccess: () => {
      setName("");
      setSlug("");
      setFormError(null);
      return queryClient.invalidateQueries({ queryKey: ["sandboxes"] });
    },
    onError: (err) => setFormError(errorMessage(err)),
  });

  const archive = useMutation({
    mutationFn: (id: string) => archiveSandbox(id),
    onSuccess: () => {
      // The archived row may have been the only one on the current page;
      // reset to the first page and let the filter refetch.
      setPage(0);
      return queryClient.invalidateQueries({ queryKey: ["sandboxes"] });
    },
  });

  const slugState = slug === "" ? "empty" : SLUG_PATTERN.test(slug) ? "ok" : "invalid";

  function submit(e: React.FormEvent) {
    e.preventDefault();
    if (!name.trim() || slugState !== "ok") {
      setFormError("Name is required and slug must match ^[a-z0-9-]+$.");
      return;
    }
    create.mutate();
  }

  function changeFilter(value: StatusFilter) {
    setStatusFilter(value);
    setPage(0);
  }

  const total = sandboxes.data?.total ?? 0;
  const pageCount = Math.max(1, Math.ceil(total / PAGE_SIZE));
  // Derived clamp: when the total shrinks (e.g. archiving the only row on the
  // last page) the rendered page index must not exceed the page count. The
  // state itself is reconciled on the next user action via goToPage.
  const effectivePage = Math.min(page, pageCount - 1);

  return (
    <section className="space-y-6">
      <Card>
        <CardHeader>
          <CardTitle>Create sandbox</CardTitle>
          <CardDescription>
            A sandbox is an isolated mock target; its slug fixes the public mock URL (/s/{"{slug}"}).
          </CardDescription>
        </CardHeader>
        <CardContent>
          <form className="flex flex-wrap items-end gap-3" onSubmit={submit}>
            <div className="space-y-1.5">
              <Label htmlFor="sandbox-name">Name</Label>
              <Input
                id="sandbox-name"
                placeholder="Payments"
                value={name}
                onChange={(e) => setName(e.target.value)}
                className="w-56"
              />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="sandbox-slug">Slug</Label>
              <Input
                id="sandbox-slug"
                placeholder="payments"
                value={slug}
                onChange={(e) => setSlug(e.target.value)}
                aria-invalid={slugState === "invalid"}
                className="w-56 font-mono"
              />
            </div>
            <Button type="submit" disabled={create.isPending}>
              {create.isPending ? "Creating…" : "Create sandbox"}
            </Button>
          </form>
          {formError && (
            <p role="alert" className="mt-3 text-sm text-destructive" data-testid="sandbox-form-error">
              {formError}
            </p>
          )}
        </CardContent>
      </Card>

      <Card>
        <CardHeader className="flex-row items-center justify-between space-y-0">
          <div>
            <CardTitle>Sandboxes</CardTitle>
            <CardDescription>
              {statusFilter === "ACTIVE" ? "Active mock targets." : "Archived mock targets."}
            </CardDescription>
          </div>
          <div className="space-y-1">
            <Label htmlFor="sandbox-status-filter">Status filter</Label>
            <Select
              id="sandbox-status-filter"
              value={statusFilter}
              onChange={(e) => changeFilter(e.target.value as StatusFilter)}
              className="w-36"
              aria-label="Status filter"
            >
              <option value="ACTIVE">Active</option>
              <option value="ARCHIVED">Archived</option>
            </Select>
          </div>
        </CardHeader>
        <CardContent>
          {sandboxes.isPending ? (
            <p className="text-sm text-muted-foreground" data-testid="sandbox-list-loading">
              Loading…
            </p>
          ) : sandboxes.isError ? (
            <p role="alert" className="text-sm text-destructive" data-testid="sandbox-list-error">
              {errorMessage(sandboxes.error)}
            </p>
          ) : sandboxes.data.items.length === 0 && total === 0 ? (
            <p className="text-sm text-muted-foreground" data-testid="sandbox-list-empty">
              No {statusFilter === "ACTIVE" ? "active" : "archived"} sandboxes — create one above.
            </p>
          ) : (
            <Table data-testid="sandbox-list">
              <TableHeader>
                <TableRow>
                  <TableHead>Name</TableHead>
                  <TableHead>Slug</TableHead>
                  <TableHead>Status</TableHead>
                  <TableHead className="text-right">Actions</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {sandboxes.data.items.map((s: Sandbox) => (
                  <TableRow key={s.id}>
                    <TableCell>
                      <Link
                        to="/sandboxes/$sandboxId"
                        params={{ sandboxId: s.id }}
                        className="font-medium underline-offset-4 hover:underline"
                      >
                        {s.name}
                      </Link>
                    </TableCell>
                    <TableCell className="font-mono text-xs">/s/{s.slug}</TableCell>
                    <TableCell>
                      <Badge variant={s.status === "ACTIVE" ? "success" : "secondary"}>{s.status}</Badge>
                    </TableCell>
                    <TableCell className="text-right">
                      {s.status === "ACTIVE" && (
                        <Button
                          variant="outline"
                          size="sm"
                          disabled={archive.isPending}
                          onClick={() => archive.mutate(s.id)}
                        >
                          Archive
                        </Button>
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
          {archive.isError && (
            <p role="alert" className="mt-3 text-sm text-destructive" data-testid="sandbox-list-error">
              {errorMessage(archive.error)}
            </p>
          )}
          {total > 0 && (
            <div className="mt-4 flex items-center justify-between" data-testid="sandbox-list-pagination">
              <span className="text-xs text-muted-foreground">
                Page {effectivePage + 1} of {pageCount} · {total} total
              </span>
              <div className="flex gap-2">
                <Button
                  variant="outline"
                  size="sm"
                  disabled={effectivePage === 0 || sandboxes.isPending}
                  onClick={() => setPage(effectivePage - 1)}
                >
                  Previous page
                </Button>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={effectivePage + 1 >= pageCount || sandboxes.isPending}
                  onClick={() => setPage(effectivePage + 1)}
                >
                  Next page
                </Button>
              </div>
            </div>
          )}
        </CardContent>
      </Card>
    </section>
  );
}
