import { describe, expect, it } from "vitest";
import { describeEntry, groupEntries } from "@/features/activity/sentences";
import type { ActivityEntry } from "@/lib/api";

let n = 0;
function entry(over: Partial<ActivityEntry> & { at: string }): ActivityEntry {
  n += 1;
  const { at, ...rest } = over;
  return { id: n, occurredAt: at, actorKind: "user", actorName: "Dimas", action: "item.save", mockId: "m1", mockSlug: "pay", details: { kind: "endpoint", item: "e1", label: "GET /transfers/{id}", change: "updated", revision: n }, ...rest } as ActivityEntry;
}

describe("activity sentences", () => {
  it("names what a save changed and who did what", () => {
    expect(describeEntry(entry({ at: "2026-01-01T10:00:00Z" }))).toBe("Saved GET /transfers/{id}");
    expect(describeEntry(entry({ at: "x", details: { kind: "endpoint", label: "POST /x", change: "created" } }))).toBe("Added POST /x");
    expect(describeEntry(entry({ at: "x", action: "session.reset", details: { session: "t1", records: 3 } }))).toBe("Reset the session t1 (3 records)");
    expect(describeEntry(entry({ at: "x", action: "scenario.on", details: { scenario: "Provider timeout", until: "until turned off" } }))).toBe(
      "Turned the scenario Provider timeout on for everyone, until turned off",
    );
  });

  it("groups repeated saves of one item by one person within ten minutes and shows the newest time", () => {
    const lines = groupEntries([
      entry({ at: "2026-01-01T10:09:00Z" }),
      entry({ at: "2026-01-01T10:04:00Z" }),
      entry({ at: "2026-01-01T10:00:00Z" }),
    ]);
    expect(lines).toHaveLength(1);
    expect(lines[0]!.text).toBe("Saved GET /transfers/{id} (3 saves)");
    expect(lines[0]!.entry.occurredAt).toBe("2026-01-01T10:09:00Z");
  });

  it("does not group across ten minutes, other people, other items or other mocks", () => {
    const other = { kind: "endpoint", item: "e2", label: "GET /other", change: "updated" };
    const lines = groupEntries([
      entry({ at: "2026-01-01T10:30:00Z" }),
      entry({ at: "2026-01-01T10:29:00Z", actorName: "Sari" }),
      entry({ at: "2026-01-01T10:28:00Z", details: other }),
      entry({ at: "2026-01-01T10:27:00Z", mockId: "m2" }),
      entry({ at: "2026-01-01T10:10:00Z" }),
      entry({ at: "2026-01-01T10:02:00Z" }),
    ]);
    expect(lines.map((l) => l.text)).toEqual([
      "Saved GET /transfers/{id}",
      "Saved GET /transfers/{id}",
      "Saved GET /other",
      "Saved GET /transfers/{id}",
      "Saved GET /transfers/{id} (2 saves)",
    ]);
  });

  it("keeps a run of saves each close to the last as one line, and never groups anything but saves", () => {
    const run = ["10:40", "10:32", "10:24", "10:16", "10:08", "10:00"].map((t) => entry({ at: `2026-01-01T${t}:00Z` }));
    expect(groupEntries(run)).toHaveLength(1);
    expect(groupEntries(run)[0]!.text).toContain("(6 saves)");
    const resets = [entry({ at: "2026-01-01T10:01:00Z", action: "session.reset", details: { session: "a", records: 1 } }), entry({ at: "2026-01-01T10:00:00Z", action: "session.reset", details: { session: "a", records: 1 } })];
    expect(groupEntries(resets)).toHaveLength(2);
  });
});
