# Mockrift Design

The workbench is a tool people keep open next to their editor. It should read like one: quiet, dense, exact. This file
describes the system the code implements. Tokens live in `apps/web/src/styles/tokens/tokens.json`; `tokens.css` and
`theme.css` are generated from it by `apps/web/scripts/build-tokens.mjs`. The website in `site/` reads the same file.

## Color
Dark is the default. Light is a full theme, not an inversion; every color carries its light value.

| Token | Dark | Light | Use |
|---|---|---|---|
| `bg` | `#1c1c1c` | `#ffffff` | Editor and page ground |
| `side` | `#212121` | `#f7f7f7` | Tree, agent panel, inactive tabs |
| `bar` | `#262626` | `#f1f1f1` | Top bar, rail, status bar, table header |
| `field` | `#2b2b2b` | `#ececec` | Buttons, URL row, selected row |
| `hover` | `#303030` | `#e4e4e4` | Hover on rows and buttons |
| `line` | `#353535` | `#dcdcdc` | Every divider and border, 1px |
| `ink` | `#e6e6e6` | `#1c1c1c` | Primary text |
| `muted` | `#9b9b9b` | `#5e5e5e` | Secondary text |
| `faint` | `#6b6b6b` | `#9a9a9a` | Line numbers, chevrons; never body text |
| `accent` | `#e8b84a` | `#e8b84a` | The one accent, as a fill |
| `accent-line` | `#e8b84a` | `#8a6100` | Accent as a line or text |
| `get` | `#6bc48f` | `#1f7a46` | GET and 2xx, text only |
| `post` | `#d9b25f` | `#8a6100` | POST, PUT, PATCH, text only |
| `del` | `#e0796f` | `#b3372c` | DELETE, 4xx, 5xx, failures, text only |

Text on an accent fill uses `on-accent` (`#1c1500`). `bun run check:contrast` checks every text color against every
surface in both themes at 4.5:1 and runs in CI.

## Type
- IBM Plex Sans for the interface, IBM Plex Mono for anything you could paste into a terminal: paths, payloads, ids,
  times, status codes. Both are self-hosted (`apps/web/src/assets/fonts`, SIL OFL).
- Sizes: 11px small labels, 13px everything by default, 12.5px mono, 16px page title. The page title is the largest
  text in the app. Marketing pages on the site may go larger; the app does not.

## Shape and depth
- Radius 3px on buttons, inputs, boxed tables and cards; 0 on panels, tabs and rows. Nothing is rounder.
- No shadows. Separation comes from 1px `line` borders and the step between `bg`, `side` and `bar`.
- Layout: top bar 40, rail 56, tree 272, agent 330, tools 40, status 26, tabs 34. Below 1180px the agent overlays the
  editor; below 760px everything stacks and the rail becomes a horizontal bar.

## Brand: Rift Slash
The mark is a charcoal tile with two light slabs cut by one amber stroke at -30 degrees. The wordmark is `mock` and
`rift` joined by the same short slanted amber stroke. Sources: `img/mark.svg`, `img/logo-dark.svg`,
`img/logo-light.svg`; app icons in `apps/web/public/`. Amber appears once per view as a fill. Do not recolor the mark,
add gradients, or put it on a busy background.

## Motion
Motion shows cause and order (a call, then a state change, then a webhook), never decoration. Transitions stay under
200ms. `prefers-reduced-motion: reduce` turns all animation and transition off; anything that auto-plays must settle
to a static final state instead.

## Rules
- Every control acts or is disabled with a reason. No dead buttons, no placeholder metrics shown as real.
- Empty, loading and error states are honest: real loading only, a plain "nothing yet", a retry on network errors.
- Keyboard first: visible `:focus-visible` outline (1px `ink`), every menu and dialog reachable without a mouse.
- No purple gradients, glow, floating orbs, oversized cards or KPI dashboards. Status is never color alone; the code
  or word is always shown.
- Example data on the website is labelled as example data.
