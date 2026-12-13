# Mockrift Design System — Precision / Controlled Chaos

## Design intent
A credible technical instrument panel: clear, dense yet breathable, visually memorable through traces and time-based interactions. **No AI slop**: avoid decorative purple gradients, oversized floating orbs, needless cards/metrics, excessive glow, generic landing-dashboard cloning and animations without causal meaning.

## Information architecture
`Workspaces/Sandboxes` -> sandbox detail -> `Endpoints` | `Scenarios` | `Playground` | `Inspector` | `AI Studio` | `Settings`. Start from an immediately actionable sandbox workspace, NOT a homepage full of invented KPI cards.

## Signature desktop workspace
- Left navigation 232–256px, collapsible: sandbox, endpoints, scenarios, runs.
- Central flex workspace 60–75%: endpoint editor, scenario builder or execution timeline.
- Right inspector 336–420px, resizable/collapsible: selected event evidence, payload, diagnostics.
- Global topbar 48–56px: workspace switcher, current sandbox/revision, connection state, command search.
- Screen < 900px: left drawer, inspector sheet/stack. No unreadably squeezed three-column layout.

## Typography
- UI: Geist Sans (fallback Inter, system-ui); text 13–14px default, headings 18–28px with deliberate hierarchy.
- Code: JetBrains Mono or system monospace; 12–13px JSON/logs; tabular numerals for times/metrics.
- Minimum accessible content sizes; do not rely on color-only status.

## Base tokens (initial, must test contrast)
```css
:root[data-theme='dark'] {
  --canvas: #101418; --surface: #191f24; --surface-elevated: #252d33;
  --border: #303a40; --text: #f1f3f2; --text-muted: #aeb8be;
  --brand: #d8f879; --brand-fg: #101418;
  --success: #68bd97; --warning: #e8b66d; --danger: #ff756b; --info: #79c8da;
  --radius-sm: 6px; --radius-md: 9px; --radius-lg: 12px;
}
:root[data-theme='light'] {
  --canvas: #f8f9f6; --surface: #ffffff; --surface-elevated: #edf0ed;
  --border: #d8ddde; --text: #182024; --text-muted: #58676e;
  --brand: #b8d952; --brand-fg: #182024;
  --success: #287b56; --warning: #94600c; --danger: #b53731; --info: #286e80;
}
```
Tokens are proposed; run WCAG AA contrast audits for regular text, inputs, badges and state signals. Never use success green interchangeably with brand lime.

## Shape, spacing, motion
4px spacing scale; primary gaps 8/12/16/24; panel radius 8–10px; 1px separation borders; shadows rare. Motion 120–220ms for state changes; respect prefers-reduced-motion. Animations show sequence and cause (request -> transition -> callback), not decoration.

## Component inventory
**Base:** Button, IconButton, Menu, CommandPalette, Dialog, Sheet, Tabs, Combobox, Tooltip, FormField, Toast, Loading, EmptyState, DataTable, ResizablePanel.
**Domain:** HttpMethodTag, StatusPill, EndpointRow, RequestComposer, JSONInspector, SchemaIssues, ScenarioStep, StateTransition, FaultPreset, PlannedTimeline, ActualTrace, WebhookAttempt, EventDetails, AIProposalDiff, RevisionTag, ConnectionIndicator.

## High-value interactions
1. **Scenario editor**: chronological or state-based steps; inspect transition guard, delay, effect and callback; visual validation.
2. **Inspector**: select real event -> show request/response headers (redacted), payload, correlation id, timestamp, duration and linked state change. Planned != observed.
3. **AI diff review**: proposal shows added/changed/deleted endpoints/scenarios, assumptions and warnings; human explicitly accepts or rejects; never silently publish.
4. **Command palette**: jump to sandbox/endpoint/run; keyboard-first, navigable and accessible.
5. **Playground**: run/reset/copy curl with success/error/empty/loading states that reflect actual API calls.

## Empty/error/loading
Create useful 'Create your first sandbox' onboarding rather than blank charts. Every button must act or be disabled with reason. Use skeletons only during real loading, honest no-events state, clear retry on network errors, and visible 'Draft / Published' state.

## Accessibility
WCAG AA contrast target, keyboard navigable menus/monaco controls, visible focus, meaningful aria labels, reduced motion, semantic HTTP/status text labels, sufficient hit areas, responsive 320px layout when possible. Use automated axe/Playwright checks plus manual keyboard review.

## References (inspiration, not cloning)
Linear: navigation density; Scalar: API editing; Inngest/Trigger.dev: execution timelines. Draw original compositional decisions; no copying screenshots or proprietary assets.
