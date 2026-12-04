import { describe, expect, it } from "vitest";
import { dropDraft, recoverDraft, stashDraft } from "@/lib/local-draft";
import type { Definition } from "@/lib/api";

const def: Definition = { schemaVersion: "0.3", name: "edited", endpoints: [] };

describe("local draft preservation", () => {
  it("round-trips a definition per mock and revision and drops it on save", () => {
    stashDraft("m1", 2, def, "abc");
    expect(recoverDraft("m1", 2)?.definition.name).toBe("edited");
    expect(recoverDraft("m1", 3)).toBeNull();
    expect(recoverDraft("m2", 2)).toBeNull();
    dropDraft("m1", 2);
    expect(recoverDraft("m1", 2)).toBeNull();
  });

  it("returns null for corrupt storage instead of throwing", () => {
    sessionStorage.setItem("mockrift.localDraft:m1:1", "{not json");
    expect(recoverDraft("m1", 1)).toBeNull();
  });
});
