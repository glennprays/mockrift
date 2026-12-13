/** Turns apps/web/src/styles/tokens/tokens.json into CSS custom properties: dark on :root, light under data-theme. */
type Color = { $value: string; $extensions?: { mode?: { light?: string } } };
export type Tokens = {
  color: Record<string, Color | string>;
  font: Record<string, { $value: string[] } | string>;
  radius: Record<string, { $value: string } | string>;
};

const family = (list: string[]) => list.map((f) => (/\s/.test(f) ? `"${f}"` : f)).join(", ");

export function tokensCss(tokens: Tokens): string {
  const dark: string[] = [];
  const light: string[] = [];
  for (const [name, value] of Object.entries(tokens.color)) {
    if (name.startsWith("$") || typeof value === "string") continue;
    dark.push(`  --mr-${name}: ${value.$value};`);
    light.push(`  --mr-${name}: ${value.$extensions?.mode?.light ?? value.$value};`);
  }
  for (const [name, value] of Object.entries(tokens.font)) {
    if (name.startsWith("$") || typeof value === "string") continue;
    dark.push(`  --mr-font-${name}: ${family(value.$value)};`);
  }
  for (const [name, value] of Object.entries(tokens.radius)) {
    if (name.startsWith("$") || typeof value === "string") continue;
    dark.push(`  --mr-radius-${name}: ${value.$value};`);
  }
  return [
    "/* Generated from apps/web/src/styles/tokens/tokens.json by site/build.ts. */",
    ":root {\n  color-scheme: dark;\n" + dark.join("\n") + "\n}",
    ':root[data-theme="light"] {\n  color-scheme: light;\n' + light.join("\n") + "\n}",
    "",
  ].join("\n");
}
