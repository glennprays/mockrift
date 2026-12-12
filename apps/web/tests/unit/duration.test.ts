import { describe, expect, it } from "vitest";
import { formatDuration, parseDuration } from "@/lib/duration";

describe("durations", () => {
  it("parses seconds, minutes, milliseconds and a bare number as seconds", () => {
    expect(parseDuration("10 s")).toBe(10_000);
    expect(parseDuration("10s")).toBe(10_000);
    expect(parseDuration("2 min")).toBe(120_000);
    expect(parseDuration("1.5 s")).toBe(1500);
    expect(parseDuration("1,5 s")).toBe(1500);
    expect(parseDuration("250 ms")).toBe(250);
    expect(parseDuration("7")).toBe(7000);
    expect(parseDuration("0")).toBe(0);
  });
  it("rejects anything that is not a duration", () => {
    for (const bad of ["", "ten", "-5 s", "1 hour", "5 s 3", "1e3", "NaN"]) expect(parseDuration(bad)).toBeNull();
  });
  it("formats the shortest exact text and round-trips", () => {
    expect(formatDuration(0)).toBe("0 s");
    expect(formatDuration(120)).toBe("120 ms");
    expect(formatDuration(10_000)).toBe("10 s");
    expect(formatDuration(90_000)).toBe("90 s");
    expect(formatDuration(120_000)).toBe("2 min");
    for (const ms of [0, 1, 120, 999, 1000, 1500, 59_000, 60_000, 3_600_000]) {
      expect(parseDuration(formatDuration(ms))).toBe(ms);
    }
  });
});
