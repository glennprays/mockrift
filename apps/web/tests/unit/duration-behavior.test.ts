import { describe, expect, it } from "vitest";
import { formatDuration, parseDuration } from "@/lib/duration";
import { describeEndpoint, sentenceText } from "@/lib/behavior";
import type { Definition, EndpointDef } from "@/lib/api";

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

const def: Pick<Definition, "entities"> = {
  entities: [
    {
      type: "transfer",
      states: ["PROCESSING", "SUCCESS"],
      initialState: "PROCESSING",
      transitions: [{ from: "PROCESSING", to: "SUCCESS", afterMs: 10_000, emits: { webhook: "merchant", eventType: "transfer.completed" } }],
    },
  ],
};

describe("endpoint sentence", () => {
  it("describes a create endpoint with its state change and webhook", () => {
    const ep: EndpointDef = { method: "POST", path: "/transfers", entity: { type: "transfer", action: "create" }, response: { status: 201, delayMs: 120 } };
    expect(sentenceText(describeEndpoint(ep, def))).toBe(
      "Creates a transfer in PROCESSING after 120 ms and answers 201. It moves to SUCCESS after 10 s and sends transfer.completed to merchant.",
    );
  });
  it("describes a read endpoint, a plain endpoint with match rules and faults", () => {
    const read: EndpointDef = { method: "GET", path: "/transfers/{id}", entity: { type: "transfer", action: "read", keyPathParam: "id" }, response: { status: 200 } };
    expect(sentenceText(describeEndpoint(read, def))).toBe("Returns the current state of a transfer by {id}, answering 200.");
    const plain: EndpointDef = {
      method: "GET", path: "/a", response: { status: 503 },
      match: { headers: { Authorization: "Bearer x" }, query: { a: "1" } },
      faults: { mode: "sequence", steps: [{ kind: "timeout" }, { kind: "none" }] },
    };
    expect(sentenceText(describeEndpoint(plain, def))).toBe("Answers 503 when 2 match rules hold, with 1 fault step in the revision.");
  });
  it("is deterministic and says so when the state is undefined", () => {
    const ep: EndpointDef = { method: "POST", path: "/x", entity: { type: "ghost", action: "create" }, response: { status: 201 } };
    expect(sentenceText(describeEndpoint(ep, def))).toBe(sentenceText(describeEndpoint(ep, def)));
    expect(sentenceText(describeEndpoint(ep, def))).toContain("not defined");
  });
  it("marks data pieces for mono rendering", () => {
    const ep: EndpointDef = { method: "POST", path: "/t", entity: { type: "transfer", action: "create" }, response: { status: 201 } };
    expect(describeEndpoint(ep, def).filter((p) => p.data).map((p) => p.text)).toContain("PROCESSING");
  });
});
