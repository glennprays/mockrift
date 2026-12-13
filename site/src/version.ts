/** The highest vX.Y.Z tag in the repository, or null when there is none (before the first release). */
export function latestTag(cwd: string): string | null {
  const r = Bun.spawnSync(["git", "tag", "-l", "v[0-9]*.[0-9]*.[0-9]*", "--sort=-v:refname"], { cwd, stdout: "pipe", stderr: "ignore" });
  if (r.exitCode !== 0) return null;
  return pickTag(r.stdout.toString());
}

export function pickTag(output: string): string | null {
  const tag = output.split("\n").map((t) => t.trim()).find((t) => /^v\d+\.\d+\.\d+$/.test(t));
  return tag ?? null;
}
