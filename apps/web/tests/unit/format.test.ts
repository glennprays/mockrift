import { describe, expect, it } from "vitest";
import { methodShort, slugify } from "@/lib/format";

describe("format helpers", () => {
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
