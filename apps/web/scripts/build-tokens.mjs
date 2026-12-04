// Generates tokens/tokens.css and tokens/theme.css from tokens/tokens.json.
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const t = JSON.parse(readFileSync(`${root}/src/styles/tokens/tokens.json`, 'utf8'));
const E = (g) => Object.entries(g).filter(([k]) => !k.startsWith('$'));
const stack = (a) => a.map((f) => (/\s/.test(f) ? `"${f}"` : f)).join(', ');
const ind = (a) => a.map((l) => '  ' + l).join('\n');
const head = '/* Generated from tokens.json by scripts/build-tokens.mjs. Do not edit by hand. */\n';
const dark = E(t.color).map(([k, v]) => `--mr-${k}: ${v.$value};`);
const lite = E(t.color).map(([k, v]) => `--mr-${k}: ${v.$extensions.mode.light};`);
const stat = [
  ...E(t.font).map(([k, v]) => `--mr-font-${k}: ${stack(v.$value)};`),
  ...E(t.text).flatMap(([k, v]) => [`--mr-text-${k}: ${v.$value.fontSize};`, `--mr-text-${k}-lh: ${v.$value.lineHeight};`]),
  ...E(t.radius).map(([k, v]) => `--mr-radius-${k}: ${v.$value};`),
  ...E(t.layout).map(([k, v]) => `--mr-layout-${k}: ${v.$value};`),
];
writeFileSync(`${root}/src/styles/tokens/tokens.css`, `${head}
/* Dark is the default. Set <html data-theme="light"> for light. */
:root {
  color-scheme: dark;
${ind(dark)}
${ind(stat)}
}

:root[data-theme="light"] {
  color-scheme: light;
${ind(lite)}
}
`);
writeFileSync(`${root}/src/styles/tokens/theme.css`, `${head}
/* Tailwind CSS v4 theme for Mockrift.
     @import "tailwindcss";
     @import "./tokens.css";
     @import "./theme.css";
   Tailwind defaults for color, font, text size, radius, shadow and breakpoints are reset:
   only Mockrift values compile. There is no shadow scale on purpose. */

@custom-variant light (&:where([data-theme="light"], [data-theme="light"] *));

@theme {
  --color-*: initial;
  --font-*: initial;
  --text-*: initial;
  --radius-*: initial;
  --shadow-*: initial;
  --breakpoint-*: initial;
  --spacing: 4px;
${ind(E(t.breakpoint).map(([k, v]) => `--breakpoint-${k}: ${v.$value};`))}
${ind(E(t.text).flatMap(([k, v]) => [`--text-${k}: ${v.$value.fontSize};`, `--text-${k}--line-height: ${v.$value.lineHeight};`]))}
${ind(E(t.radius).map(([k, v]) => `--radius-${k}: ${v.$value};`))}
}

@theme inline {
  --default-font-family: var(--mr-font-ui);
  --default-mono-font-family: var(--mr-font-mono);
  --font-ui: var(--mr-font-ui);
  --font-mono: var(--mr-font-mono);
${ind(E(t.color).map(([k]) => `--color-${k}: var(--mr-${k});`))}
}
`);
console.log(`built ${E(t.color).length} colors`);
