import { describe, expect, it } from "vitest";
import { isLive, methodShort, mockStatus, slugify } from "@/lib/format";

describe("mock status copy", () => {
  it("answers one question: is it live", () => {
    expect(mockStatus({ status: "ACTIVE", liveRevision: 3, draftRevision: null })).toBe("Live, rev 3");
    expect(mockStatus({ status: "ACTIVE", liveRevision: 3, draftRevision: 4 })).toBe("Live, rev 3");
    expect(mockStatus({ status: "ACTIVE", liveRevision: null, draftRevision: 1 })).toBe("Draft only");
    expect(mockStatus({ status: "ACTIVE", liveRevision: null, draftRevision: null })).toBe("Not published");
    expect(mockStatus({ status: "ARCHIVED", liveRevision: 3, draftRevision: null })).toBe("Archived");
    expect(isLive({ status: "ARCHIVED", liveRevision: 3 })).toBe(false);
  });
  it("derives a valid slug from a name", () => {
    expect(slugify("Payments (Staging) v2!")).toBe("payments-staging-v2");
    expect(slugify("  Café  Mock ")).toBe("cafe-mock");
    expect(slugify("---")).toBe("");
    expect(slugify("a".repeat(80))).toHaveLength(63);
    expect(slugify("x".repeat(62) + " y")).toMatch(/^[a-z0-9-]+$/);
  });
  it("shortens DELETE for the 34px method column", () => {
    expect(methodShort("DELETE")).toBe("DEL");
    expect(methodShort("POST")).toBe("POST");
  });
});
