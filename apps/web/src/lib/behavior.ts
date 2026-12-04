import type { Definition, EndpointDef, EntityDef } from "./api";
import { formatDuration } from "./duration";

export type Piece = { text: string; data?: boolean };

const d = (text: string): Piece => ({ text, data: true });
const t = (text: string): Piece => ({ text });

function stateChain(entity: EntityDef): Piece[] {
  const transitions = entity.transitions ?? [];
  const out: Piece[] = [];
  let from = entity.initialState;
  const seen = new Set<string>();
  for (const [i, tr] of transitions.entries()) {
    if (tr.from !== from || seen.has(tr.to)) break;
    seen.add(tr.to);
    out.push(t(i === 0 ? ". It moves to " : ", then to "), d(tr.to), t(" after "), d(formatDuration(tr.afterMs)));
    if (tr.emits) out.push(t(" and sends "), d(tr.emits.eventType), t(` to ${tr.emits.webhook}`));
    from = tr.to;
  }
  return out;
}

/**
 * One deterministic sentence per endpoint, derived only from the definition. If the author cannot agree with the
 * sentence, the definition is wrong. Pieces marked `data` render as mono text.
 */
export function describeEndpoint(ep: EndpointDef, definition: Pick<Definition, "entities">): Piece[] {
  const entity = ep.entity ? (definition.entities ?? []).find((e) => e.type === ep.entity!.type) : undefined;
  const status = ep.response.status;
  const delay = ep.response.delayMs ? [t(" after "), d(formatDuration(ep.response.delayMs))] : [];

  if (ep.entity?.action === "create") {
    if (!entity) return [t("Creates a "), d(ep.entity.type || "…"), t(" (this state is not defined).")];
    return [
      t("Creates a "), d(entity.type), t(" in "), d(entity.initialState), ...delay, t(` and answers ${status}`),
      ...stateChain(entity), t("."),
    ];
  }
  if (ep.entity?.action === "read") {
    return [t("Returns the current state of a "), d(entity?.type ?? ep.entity.type), t(` by ${ep.entity.keyPathParam ? "{" + ep.entity.keyPathParam + "}" : "its key"}, answering ${status}`), ...delay, t(".")];
  }
  const out: Piece[] = [t(`Answers ${status}`), ...delay];
  const rules = ep.match ? Object.values(ep.match).reduce((n, v) => n + Object.keys(v ?? {}).length, 0) : 0;
  if (rules > 0) out.push(t(` when ${rules} match rule${rules === 1 ? "" : "s"} hold`));
  const steps = ep.faults?.steps.filter((s) => s.kind !== "none") ?? [];
  if (steps.length > 0) out.push(t(`, with ${steps.length} fault step${steps.length === 1 ? "" : "s"} in the revision`));
  out.push(t("."));
  return out;
}

export function sentenceText(pieces: Piece[]): string {
  return pieces.map((p) => p.text).join("");
}
