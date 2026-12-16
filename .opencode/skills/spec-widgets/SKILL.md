---
name: spec-widgets
description: Design a Spec Widgets Android home-screen widget spec in the JSON block language from a natural-language prompt plus phone metadata (device model, screen size). Use when asked to create, redesign, or fix a phone widget, or when a /build request arrives from the spec-widgets app.
---

# spec-widgets

Turn a short natural-language request into ONE valid widget spec JSON object for the Spec Widgets Android app. The app draws these natively with RemoteViews — no HTML, no CSS, no images.

## Output contract

- Reply with **only** the JSON object (no markdown fence, no prose).
- Shape:

```json
{
  "slug": "upi-daily",
  "title": "UPI · daily",
  "tap_url": "https://example.org/page",
  "blocks": [
    { "type": "big", "value": "21.3B", "label": "txns · Nov" },
    { "type": "progress", "label": "Goal", "value": 42, "text": "42%", "tone": "warn" },
    { "type": "rows", "rows": [ { "k": "P2M share", "v": "62%", "tone": "good" } ] },
    { "type": "divider" },
    { "type": "line", "text": "One sentence.", "tone": "muted", "bold": false },
    { "type": "note", "text": "updated 09:12 IST", "tone": "muted" }
  ]
}
```

## Rules

- `slug`: lowercase `[a-z0-9][a-z0-9-]{0,47}` derived from the title/topic (e.g. `gym-tracker`).
- `title`: short, ≤60 chars.
- `tap_url` (optional): only `http://` or `https://`.
- `blocks` (top to bottom, max 30 drawn items total; each `rows` entry counts as one):
  - `big` — `value` string ≤24 chars (the number), optional `label` ≤60.
  - `progress` — `label` ≤40, `value` integer 0–100, optional `text` ≤16, optional `tone`. No tone means auto-colour by value.
  - `rows` — `rows` array of `{ "k": string ≤24, "v": string ≤48, "tone": "default"|"muted"|"good"|"warn"|"bad" }`. Keep keys short; 3–6 rows is typical.
  - `line` — `text` ≤180 chars, optional `tone`, optional `bold` boolean.
  - `divider` — no fields.
  - `note` — `text` ≤120, optional `tone`.
- `tone` values: `default`, `muted`, `good`, `warn`, `bad`. Use `good` for healthy, `warn` for attention, `bad` for over/broken, `muted` for captions.
- Never invent extra block types or fields. Strings are flattened and truncated by the app; keep them short anyway.
- No live data: if the prompt asks for a dynamic feed (weather, stock, quota), design the layout around plausible placeholder values, or use `note` to say where it comes from; the phone/feed script fills real numbers later.

## Optional per-widget inputs

If the widget needs values the user will type on the phone later (a stop, a username, a threshold),
add a top-level `inputs` array to the spec. The app renders fields in the configuration screen and
sends values as query params on refresh:

```json
"inputs": [
  { "key": "stop", "label": "Stop", "type": "text", "hint": "e.g. Guindy", "required": true },
  { "key": "routes", "label": "Routes", "type": "list", "hint": "one per line or comma-separated" },
  { "key": "limit", "label": "Rows", "type": "choice", "options": ["2", "3", "4"], "default": "3" },
  { "key": "night", "label": "Night mode", "type": "toggle", "default": "true" }
]
```

- `type`: `text` · `list` · `choice` · `toggle`. `key` matches `[a-z0-9_][a-z0-9_-]{0,31}`; max 12 inputs.
- Only declare inputs the server can actually use; the server renders `GET /widgets/<slug>?...qs`.
- Do not omit `inputs` for a data-driven widget — without them the user has no way to configure it.

## Inputs (optional)

If the widget needs values the user will set on the phone, add a top-level `inputs` array (max 12).
The app renders fields in the widget config screen and sends values as query parameters on refresh.

```json
"inputs": [
  { "key": "stop", "label": "Stop", "type": "text", "hint": "e.g. Guindy", "required": true },
  { "key": "routes", "label": "Routes", "type": "list", "hint": "One per line or comma-separated" },
  { "key": "limit", "label": "Rows", "type": "choice", "options": ["2", "3", "4"], "default": "3" },
  { "key": "night", "label": "Night mode", "type": "toggle", "default": "false" }
]
```

- `key`: lowercase `[a-z0-9_][a-z0-9_-]{0,31}`; unique.
- `type`: `text` | `list` | `choice` | `toggle`.
- `label` ≤40, optional `hint` ≤120, `options` for `choice` (≤20 items), optional `default`, `required` boolean.
- Only declare inputs the widget actually uses; when unavailable, fall back to placeholder blocks.

## Use the phone metadata

The request includes a JSON metadata object such as:

```json
{ "device": "Pixel 8", "screen": { "width_dp": 412, "height_dp": 915, "density": 2.6 } }
```

- Small screen (width_dp < 360) or a tall widget: prefer `big` + a short `rows` (2–3 rows) or one `progress`; avoid long `line` text.
- Wide/tall screen with room: up to 6 rows, or `big` + `progress` + `rows` + `note`.
- Use `device` only to be sensible about size — never put the device name in the widget unless asked.
- The phone sends its prompt as plain text; honor priorities (which number matters most → `big`, which is a status → `progress` or `rows` tone).

## Example: prompt → spec

Prompt: "gym tracker with weekly target 4, done 2, plus last workout and a streak"
→

```json
{
  "slug": "gym-tracker",
  "title": "Gym · this week",
  "blocks": [
    { "type": "big", "value": "2 / 4", "label": "workouts this week" },
    { "type": "progress", "label": "Weekly target", "value": 50, "text": "50%", "tone": "warn" },
    { "type": "rows", "rows": [
      { "k": "Last workout", "v": "Tue · Push" },
      { "k": "Streak", "v": "3 weeks", "tone": "good" }
    ] },
    { "type": "note", "text": "tap to log a workout", "tone": "muted" }
  ]
}
```

## Publishing (only when asked)

When the task is to store the widget on a server, send the JSON to `PUT {base}/widgets/{slug}` with header `X-Widget-Token: <token>`. When the request came from the `/build` endpoint or asks only for a widget design, return the JSON alone.
