import { Select } from "@/components/ui/combo";

export type Duration = "15m" | "1h" | "day" | "forever";

const OPTIONS = [
  { value: "15m", label: "For 15 minutes" },
  { value: "1h", label: "For 1 hour" },
  { value: "day", label: "Until end of day" },
  { value: "forever", label: "Until I turn it off" },
];

/** The ISO timestamp a duration choice ends at, or null for until turned off. */
export function untilFor(d: Duration, now = new Date()): string | null {
  if (d === "forever") return null;
  if (d === "15m") return new Date(now.getTime() + 15 * 60_000).toISOString();
  if (d === "1h") return new Date(now.getTime() + 60 * 60_000).toISOString();
  const end = new Date(now);
  end.setHours(23, 59, 59, 0);
  return end.toISOString();
}

export function DurationMenu({ value, onChange }: { value: Duration; onChange: (d: Duration) => void }) {
  return <Select label="Duration" value={value} options={OPTIONS} onChange={(v) => onChange(v as Duration)} className="w-48" />;
}
