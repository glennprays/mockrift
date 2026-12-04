import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ImportDialog } from "@/features/revision-editor/ImportDialog";
import { FaultsEditor } from "@/features/revision-editor/FaultsEditor";
import { RunPanel } from "@/features/runs/RunPanel";
import type { FaultProfile } from "@/lib/api";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const userEvent = {
  click: async (el: Element) => {
    fireEvent.click(el);
  },
  type: async (el: Element, text: string) => {
    fireEvent.change(el, { target: { value: text } });
  },
  selectOptions: async (el: Element, value: string) => {
    fireEvent.change(el, { target: { value } });
  },
  upload: async (el: Element, file: File) => {
    fireEvent.change(el, { target: { files: [file] } });
  },
};

/** Opens the custom select with this accessible name and picks the option with this label. */
function pick(name: string, label: string) {
  fireEvent.click(screen.getByRole("combobox", { name }));
  fireEvent.click(screen.getByRole("option", { name: new RegExp(`^${label}`) }));
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

describe("ImportDialog", () => {
  it("sends pasted text with the chosen format", async () => {
    const onImport = vi.fn();
    render(<ImportDialog disabled={false} warnings={[]} onImport={onImport} onClose={() => {}} />);
    await userEvent.click(screen.getByRole("radio", { name: "Paste" }));
    fireEvent.change(screen.getByLabelText("JSON or YAML"), { target: { value: "schemaVersion: '0.3'" } });
    await userEvent.selectOptions(screen.getByLabelText("Format"), "mockrift");
    await userEvent.click(screen.getByRole("button", { name: "Import" }));
    expect(onImport).toHaveBeenCalledWith("schemaVersion: '0.3'", "mockrift");
  });

  it("reads a file source", async () => {
    const onImport = vi.fn();
    render(<ImportDialog disabled={false} warnings={[]} onImport={onImport} onClose={() => {}} />);
    const file = new File(['{"name":"x"}'], "d.json", { type: "application/json" });
    await userEvent.upload(document.getElementById("import-file")!, file);
    await waitFor(() => expect(screen.getByRole("button", { name: "Import" })).toBeEnabled());
    await userEvent.click(screen.getByRole("button", { name: "Import" }));
    expect(onImport).toHaveBeenCalledWith('{"name":"x"}', "auto");
  });

  it("fetches a URL in the browser without credentials", async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response("openapi: 3.0.0", { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    const onImport = vi.fn();
    render(<ImportDialog disabled={false} warnings={[]} onImport={onImport} onClose={() => {}} />);
    await userEvent.click(screen.getByRole("radio", { name: "URL" }));
    await userEvent.type(screen.getByPlaceholderText("https://…"), "https://example.test/api.yaml");
    await userEvent.click(screen.getByRole("button", { name: "Fetch" }));
    await waitFor(() => expect(screen.getByRole("button", { name: "Import" })).toBeEnabled());
    expect(fetchMock).toHaveBeenCalledWith("https://example.test/api.yaml", { credentials: "omit", redirect: "follow" });
    await userEvent.click(screen.getByRole("button", { name: "Import" }));
    expect(onImport).toHaveBeenCalledWith("openapi: 3.0.0", "auto");
  });

  it("shows the CORS hint when the fetch fails", async () => {
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new TypeError("Failed to fetch")));
    render(<ImportDialog disabled={false} warnings={[]} onImport={vi.fn()} onClose={() => {}} />);
    await userEvent.click(screen.getByRole("radio", { name: "URL" }));
    await userEvent.type(screen.getByPlaceholderText("https://…"), "https://nocors.test/x");
    await userEvent.click(screen.getByRole("button", { name: "Fetch" }));
    await waitFor(() => expect(screen.getByTestId("import-message")).toHaveTextContent("blocked by CORS"));
    expect(screen.getByRole("button", { name: "Import" })).toBeDisabled();
  });

  it("rejects non-http URLs without fetching", async () => {
    const fetchMock = vi.fn();
    vi.stubGlobal("fetch", fetchMock);
    render(<ImportDialog disabled={false} warnings={[]} onImport={vi.fn()} onClose={() => {}} />);
    await userEvent.click(screen.getByRole("radio", { name: "URL" }));
    await userEvent.type(screen.getByPlaceholderText("https://…"), "file:///etc/passwd");
    await userEvent.click(screen.getByRole("button", { name: "Fetch" }));
    expect(screen.getByTestId("import-message")).toHaveTextContent("Only http and https");
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("lists import warnings", () => {
    render(<ImportDialog disabled={false} warnings={["paths./a.get.security: not supported, ignored"]} onImport={vi.fn()} onClose={() => {}} />);
    expect(screen.getByText("Import warnings")).toBeInTheDocument();
    expect(screen.getByText(/paths\.\/a\.get\.security/)).toBeInTheDocument();
  });
});

describe("FaultsEditor", () => {
  function Harness({ initial, isCreate = false, onChange }: { initial: FaultProfile; isCreate?: boolean; onChange: (f: FaultProfile | undefined) => void }) {
    const [value, setValue] = React.useState<FaultProfile | undefined>(initial);
    return (
      <FaultsEditor
        index={0}
        faults={value}
        isCreate={isCreate}
        errorFor={{}}
        onChange={(f) => {
          setValue(f);
          onChange(f);
        }}
      />
    );
  }

  it("shows only the fields valid for the kind and keeps saved JSON schema-valid", async () => {
    const onChange = vi.fn();
    render(<Harness initial={{ mode: "sequence", steps: [{ kind: "status", status: 503, retryAfterSeconds: 1 }] }} onChange={onChange} />);
    expect(screen.getByLabelText("Status")).toBeInTheDocument();
    expect(screen.getByLabelText("Retry-After (s)")).toBeInTheDocument();
    expect(screen.queryByLabelText("Weight")).not.toBeInTheDocument();

    pick("Kind", "Extra delay");
    expect(screen.queryByLabelText("Status")).not.toBeInTheDocument();
    expect(screen.getByLabelText("Extra delay")).toHaveValue("1 s");
    expect(onChange).toHaveBeenLastCalledWith({ mode: "sequence", steps: [{ kind: "delay", delayMs: 1000 }] });

    pick("Mode", "Probability");
    expect(onChange).toHaveBeenLastCalledWith({ mode: "probability", steps: [{ kind: "delay", delayMs: 1000, weight: 1 }] });
    expect(screen.getByLabelText("Weight")).toBeInTheDocument();
    expect(screen.queryByLabelText("Repeat")).not.toBeInTheDocument();
  });

  it("offers commit only for timeout and network faults on create endpoints", async () => {
    render(<Harness initial={{ mode: "sequence", steps: [{ kind: "timeout" }] }} isCreate onChange={vi.fn()} />);
    expect(screen.getByLabelText("Commit the request anyway")).toBeChecked();
    pick("Kind", "Error status");
    expect(screen.queryByLabelText("Commit the request anyway")).not.toBeInTheDocument();
  });

  it("removes the profile", async () => {
    const onChange = vi.fn();
    render(<Harness initial={{ mode: "sequence", steps: [{ kind: "none" }] }} onChange={onChange} />);
    await userEvent.click(screen.getByRole("button", { name: "Remove fault rule" }));
    expect(onChange).toHaveBeenLastCalledWith(undefined);
  });
});

import * as React from "react";

function renderRun() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <RunPanel sandboxId="sb-1" />
    </QueryClientProvider>,
  );
}

const RUN = { id: "r1", revision: 2, seed: 777, startedAt: "2026-01-01T00:00:00Z", resetFrom: null };

describe("RunPanel", () => {
  it("shows the seed and resets with a given seed after confirmation", async () => {
    const fetchMock = vi.fn((input: string, init?: RequestInit) => {
      void input;
      return Promise.resolve(jsonResponse(init?.method === "POST" ? { ...RUN, seed: 42 } : RUN));
    });
    vi.stubGlobal("fetch", fetchMock);
    vi.spyOn(window, "confirm").mockReturnValue(true);
    renderRun();
    await waitFor(() => expect(screen.getByTestId("run-info")).toHaveTextContent("seed 777"));
    await userEvent.type(screen.getByLabelText("Seed (optional)"), "42");
    await userEvent.click(screen.getByRole("button", { name: "Reset state" }));
    await waitFor(() =>
      expect(fetchMock).toHaveBeenCalledWith("/api/v1/sandboxes/sb-1/runs/reset", expect.objectContaining({ method: "POST", body: '{"seed":42}' })),
    );
  });

  it("sends nothing when the confirmation is cancelled", async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse(RUN));
    vi.stubGlobal("fetch", fetchMock);
    vi.spyOn(window, "confirm").mockReturnValue(false);
    renderRun();
    await waitFor(() => expect(screen.getByTestId("run-info")).toBeInTheDocument());
    await userEvent.click(screen.getByRole("button", { name: "Reset state" }));
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("disables reset when no revision is being served", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        jsonResponse({ error: { code: "NO_ACTIVE_RUN", message: "no published revision is being served", requestId: "", details: [] } }, 404),
      ),
    );
    renderRun();
    await waitFor(() => expect(screen.getByTestId("run-none")).toBeInTheDocument());
    expect(screen.getByRole("button", { name: "Reset state" })).toBeDisabled();
  });
});
