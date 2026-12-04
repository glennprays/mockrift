import type { Definition, EndpointDef } from "@/lib/api";

export type DiffSection = "endpoints" | "entities" | "webhooks";
export type DiffChange = "added" | "changed" | "removed";
export type DiffItem = { section: DiffSection; key: string; change: DiffChange };

function endpointKey(e: EndpointDef): string {
  const match = e.match && Object.keys(e.match).length > 0 ? " " + JSON.stringify(e.match) : "";
  return `${e.method} ${e.path}${match}`;
}

function withoutId(e: EndpointDef): EndpointDef {
  const copy: EndpointDef = { ...e };
  delete copy.id;
  return copy;
}

function compare<T>(
  section: DiffSection,
  current: T[],
  proposed: T[],
  keyOf: (t: T) => string,
  normalize: (t: T) => unknown,
): DiffItem[] {
  const before = new Map(current.map((t) => [keyOf(t), JSON.stringify(normalize(t))]));
  const after = new Map(proposed.map((t) => [keyOf(t), JSON.stringify(normalize(t))]));
  const items: DiffItem[] = [];
  for (const [key, value] of after) {
    if (!before.has(key)) items.push({ section, key, change: "added" });
    else if (before.get(key) !== value) items.push({ section, key, change: "changed" });
  }
  for (const key of before.keys()) {
    if (!after.has(key)) items.push({ section, key, change: "removed" });
  }
  return items;
}

/** What applying `proposed` over `current` would add, change or remove; unchanged items are omitted. */
export function diffDefinitions(current: Definition, proposed: Definition): DiffItem[] {
  const id = <T,>(t: T) => t;
  return [
    ...compare("endpoints", current.endpoints ?? [], proposed.endpoints ?? [], endpointKey, withoutId),
    ...compare("entities", current.entities ?? [], proposed.entities ?? [], (e) => e.type, id),
    ...compare("webhooks", current.webhooks ?? [], proposed.webhooks ?? [], (w) => w.name, id),
  ];
}
