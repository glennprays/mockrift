/** Marks a tab the agent proposed: nothing is live until the person presses Save. */
export function AgentNote({ children }: { children?: React.ReactNode }) {
  return (
    <div className="flex flex-wrap items-center gap-2.5 rounded-base border border-line border-l-2 border-l-accent-line px-3 py-2" data-testid="agent-note">
      <span>Added by the agent. Not saved yet.</span>
      <span className="text-muted">{children ?? "Review it, edit it, then Save."}</span>
    </div>
  );
}
