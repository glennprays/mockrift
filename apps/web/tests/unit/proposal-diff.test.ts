import { describe, expect, it } from "vitest";
import type { Definition } from "@/lib/api";
import { diffDefinitions } from "@/features/revision-editor/proposal-diff";

const ep = (method: "GET" | "POST" | "DELETE", path: string, extra: object = {}) => ({
  method,
  path,
  response: { status: 200 },
  ...extra,
});

const def = (over: Partial<Definition>): Definition => ({ schemaVersion: "0.3", name: "x", endpoints: [], ...over });

describe("diffDefinitions", () => {
  it("reports added, changed and removed items per section and omits unchanged ones", () => {
    const current = def({
      endpoints: [ep("GET", "/a"), ep("DELETE", "/gone"), ep("GET", "/same")],
      entities: [{ type: "transfer", states: ["A"], initialState: "A" }],
      webhooks: [{ name: "old", url: "http://localhost:9000/old" }],
    });
    const proposed = def({
      endpoints: [ep("GET", "/a", { response: { status: 201 } }), ep("POST", "/new"), ep("GET", "/same")],
      entities: [{ type: "transfer", states: ["A", "B"], initialState: "A" }],
      webhooks: [{ name: "fresh", url: "http://localhost:9000/fresh" }],
    });
    expect(diffDefinitions(current, proposed)).toEqual([
      { section: "endpoints", key: "GET /a", change: "changed" },
      { section: "endpoints", key: "POST /new", change: "added" },
      { section: "endpoints", key: "DELETE /gone", change: "removed" },
      { section: "entities", key: "transfer", change: "changed" },
      { section: "webhooks", key: "fresh", change: "added" },
      { section: "webhooks", key: "old", change: "removed" },
    ]);
  });

  it("ignores endpoint ids and keys endpoints with a match by their match rules", () => {
    const withId = def({ endpoints: [ep("GET", "/a", { id: "e1" })] });
    const without = def({ endpoints: [ep("GET", "/a")] });
    expect(diffDefinitions(withId, without)).toEqual([]);

    const matched = def({ endpoints: [ep("GET", "/a", { match: { query: { q: "1" } } })] });
    expect(diffDefinitions(without, matched)).toEqual([
      { section: "endpoints", key: 'GET /a {"query":{"q":"1"}}', change: "added" },
      { section: "endpoints", key: "GET /a", change: "removed" },
    ]);
  });
});
