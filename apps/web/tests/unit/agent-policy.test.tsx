import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { AgentPolicySettings } from "@/features/settings/AgentPolicySettings";
import { jsonResponse, renderWith, stubApi } from "./ai-test-utils";

const tool = (t: string, label: string, kind: "read" | "act", mode: "ask" | "allow" = "ask", canAllow = true) => ({
  tool: t, label, kind, mode, canAllow,
});

describe("What the agent may do", () => {
  it("lists reads as always allowed, acts as ask or allow, and reset as fixed", async () => {
    const api = stubApi({
      "GET /ai/tool-settings": () =>
        jsonResponse({
          items: [
            tool("read_definition", "Read the mock", "read", "allow", false),
            tool("edit_draft", "Edit the draft", "act"),
            tool("set_fault", "Switch a fault", "act", "allow"),
            tool("reset_state", "Reset state", "act", "ask", false),
          ],
        }),
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPolicySettings />);
    const read = await screen.findByTestId("tool-read_definition");
    expect(read).toHaveTextContent("Always allowed");
    expect(within(read).queryByRole("combobox")).toBeNull();
    expect(screen.getByRole("combobox", { name: "Edit the draft" })).toHaveTextContent("Ask every time");
    expect(screen.getByRole("combobox", { name: "Switch a fault" })).toHaveTextContent("Allow");

    const reset = screen.getByTestId("tool-reset_state");
    expect(reset).toHaveTextContent("Always asks");
    expect(within(reset).queryByRole("combobox")).toBeNull();
  });

  it("sends the new mode for the tool that changed", async () => {
    let mode: "ask" | "allow" = "ask";
    const api = stubApi({
      "GET /ai/tool-settings": () => jsonResponse({ items: [tool("publish_draft", "Publish", "act", mode)] }),
      "PUT /ai/tool-settings/publish_draft": (c) => {
        mode = (c.body as { mode: "ask" | "allow" }).mode;
        return jsonResponse(tool("publish_draft", "Publish", "act", mode));
      },
    });
    vi.stubGlobal("fetch", vi.fn(api.impl));
    renderWith(<AgentPolicySettings />);
    const box = await screen.findByRole("combobox", { name: "Publish" });
    fireEvent.keyDown(box, { key: "ArrowDown" });
    fireEvent.click(screen.getByRole("option", { name: "Allow" }));
    await waitFor(() => expect(mode).toBe("allow"));
    await waitFor(() => expect(screen.getByRole("combobox", { name: "Publish" })).toHaveTextContent("Allow"));
    expect(api.calls.find((c) => c.method === "PUT")?.body).toEqual({ mode: "allow" });
  });
});
