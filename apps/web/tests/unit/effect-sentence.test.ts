import { describe, expect, it } from "vitest";

import { effectSentence, type EndpointItem, type ScenarioItem } from "@/lib/v2";

type Effect = ScenarioItem["effects"][number];
const EP = { id: "e1", responses: [{ id: "r1", name: "Insufficient balance", status: 402 }] } as unknown as EndpointItem;
const effect = (kind: string, params: Effect["params"], pattern: Effect["pattern"] = { type: "always" }): Effect => ({ kind, target: { endpointId: "e1" }, params, pattern });

describe("effectSentence", () => {
  it("states a plain effect as a capitalised sentence", () => {
    expect(effectSentence(effect("delay", { delayMs: 2000 }), [EP])).toBe("Adds 2 s");
    expect(effectSentence(effect("use_response", { responseId: "r1" }), [EP])).toBe("Uses response 402 Insufficient balance");
  });

  it("leads with the pattern for sometimes-applied effects", () => {
    expect(effectSentence(effect("timeout", { delayMs: 30000 }, { type: "every_nth", n: 3 }), [EP])).toBe("Every 3rd call waits 30 s, then 504");
    expect(effectSentence(effect("status", { status: 503 }, { type: "percent", n: 25 }), [EP])).toBe("On 25% of calls it answers 503");
    expect(effectSentence(effect("reset_connection", {}, { type: "next_n", n: 2 }), [EP])).toBe("On the next 2 calls it resets the connection");
  });

  it("does not crash when the response an effect names was deleted", () => {
    expect(effectSentence(effect("use_response", { responseId: "gone" }), [EP])).toBe("Uses response that is gone");
  });
});
