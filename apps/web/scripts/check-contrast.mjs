// WCAG contrast gate for both modes. Usage: node scripts/check-contrast.mjs
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const c = JSON.parse(readFileSync(`${root}/src/styles/tokens/tokens.json`, 'utf8')).color;
const get = (k, m) => (m === 'light' ? c[k].$extensions.mode.light : c[k].$value);
const lum = (h) => { const v = [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16) / 255).map((x) => (x <= 0.03928 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4)); return 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2]; };
const ratio = (a, b) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
const checks = [];
for (const s of ['bg', 'side', 'bar', 'field']) for (const f of ['ink', 'muted', 'get', 'post', 'del', 'accent-line']) checks.push([f, s, 4.5]);
checks.push(['on-accent', 'accent', 4.5], ['ink', 'hover', 4.5]);
let fail = 0;
for (const m of ['dark', 'light']) for (const [f, b, min] of checks) { const r = ratio(get(f, m), get(b, m)); if (r < min) { fail++; console.log(`FAIL ${m} ${f} on ${b}: ${r.toFixed(2)} < ${min}`); } }
console.log(fail ? `${fail} failing pairs` : `all ${checks.length * 2} pairs pass`);
process.exit(fail ? 1 : 0);
