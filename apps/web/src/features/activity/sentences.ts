import type { ActivityEntry } from "@/lib/api";

const GROUP_MS = 10 * 60 * 1000;

const ACTIONS: Record<string, string> = {
  "mock.create": "Created the mock",
  "mock.update": "Renamed the mock or changed its receivers",
  "signing_secret.rotate": "Rotated the webhook signing secret",
  "access_key.on": "Required an access key",
  "access_key.off": "Stopped requiring an access key",
  "session.sign_in": "Signed in",
  "sessions.sign_out_everyone": "Signed everyone out",
  "team_password.change": "Changed the team password",
  "team_password.bootstrap": "Set the team password at first start",
  "token.create": "Created an API token",
  "token.revoke": "Revoked an API token",
  "scenario.expired": "A scenario for everyone ran out",
  "agent.set_scenario_for_everyone": "Agent changed a scenario for everyone",
  "agent.reset_session": "Agent reset a session",
  "agent.send_test_call": "Agent sent a test call",
  "agent.send_test_webhook": "Agent sent a test webhook",
};

const CHANGE: Record<string, string> = { created: "Added", updated: "Saved", deleted: "Deleted" };

function d(e: ActivityEntry): Record<string, unknown> {
  return e.details as Record<string, unknown>;
}

function str(v: unknown): string {
  return v == null ? "" : String(v);
}

/** One sentence for one entry; details name what changed so the log reads as work, not as event codes. */
export function describeEntry(e: ActivityEntry): string {
  const x = d(e);
  switch (e.action) {
    case "item.save":
    case "item.force_save": {
      const verb = e.action === "item.force_save" ? "Saved over someone else's change to" : (CHANGE[str(x.change)] ?? "Saved");
      return `${verb} ${str(x.label) || str(x.kind)}`;
    }
    case "item.restore":
      return `Restored ${str(x.label) || str(x.kind)} from an earlier revision`;
    case "scenario.on":
      return `Turned the scenario ${str(x.scenario)} on for everyone, ${str(x.until)}`;
    case "scenario.off":
      return `Turned the scenario ${str(x.scenario)} off for everyone`;
    case "session.reset":
      return `Reset the session ${str(x.session)} (${str(x.records)} record${x.records === 1 ? "" : "s"})`;
    case "token.create":
    case "token.revoke":
      return `${ACTIONS[e.action]} ${str(x.name)}`.trim();
    case "sessions.sign_out_everyone":
      return x.count != null ? `${ACTIONS[e.action]} (${str(x.count)} sessions)` : ACTIONS[e.action]!;
    default:
      return ACTIONS[e.action] ?? e.action.replace(/[._]/g, " ");
  }
}

export type Line = { key: string; entry: ActivityEntry; text: string; saves: number };

/**
 * Newest first. Saves of the same item by the same actor within 10 minutes of each other collapse into one line,
 * "Saved GET /transfers/{id} (3 saves)", shown at the time of the newest one.
 */
export function groupEntries(entries: ActivityEntry[]): Line[] {
  const lines: Array<Line & { oldest: number }> = [];
  const open = new Map<string, number>(); // group key -> index into lines
  for (const e of entries) {
    const x = d(e);
    const at = new Date(e.occurredAt).getTime();
    if (e.action === "item.save" && x.item != null) {
      const key = `${e.mockId}|${e.actorKind}|${e.actorName}|${str(x.item)}`;
      const index = open.get(key);
      if (index !== undefined && lines[index]!.oldest - at <= GROUP_MS) {
        const line = lines[index]!;
        line.saves += 1;
        line.oldest = at; // the window slides back, so a run of saves each close to the last stays one line
        continue;
      }
      open.set(key, lines.length);
    }
    lines.push({ key: String(e.id), entry: e, text: describeEntry(e), saves: 1, oldest: at });
  }
  return lines.map(({ oldest: _o, ...l }) => (void _o, l.saves > 1 ? { ...l, text: `${l.text} (${l.saves} saves)` } : l));
}
