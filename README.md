# Zo Widgets

An Android home-screen widget whose content is a JSON spec authored on the Zo box. Zo renders nothing — it *writes a spec*, and the widget redraws from it on the next refresh. Same shape as Claude's widget feature: a fixed set of UI blocks, arranged as data.

The phone holds no logic beyond fetching and laying out six block types. Everything that decides *what* a widget says — UPI volumes, GLM quota, a brief headline, a court date — runs here.

## How it works

```
Zo box                                   Phone
Projects/zo-widgets/specs/<slug>.json
        │                                ┌──────────────────┐
        │  scripts/widget.ts push        │ Zo Widgets app   │
        └──► zo.space /api/widgets/:slug ─► fetch every 30m │
             (token in X-Zo-Widget-Token) │ render RemoteViews│
                                          └──────────────────┘
```

- `bun scripts/widget.ts push <slug> -f spec.json` bumps `version`, stamps `updated_at`, writes the file atomically.
- `GET /api/widgets/:slug` serves that file live, with an ETag so an unchanged spec costs a 304.
- The app caches the last good spec; offline it draws the cache and marks it stale.

## Install

APK: `https://zo.pub/cashlessconsumer/zo-widgets/zo-widgets-0.1.0.apk` (also in `releases/`).

1. Sideload the APK, open **Zo Widgets** once — it asks for the server URL (default `https://cashlessconsumer.zo.space`) and the widget token.
2. Token: `bun scripts/widget.ts token` prints it (creates `specs/.token` on first run).
3. Long-press the home screen → Widgets → **Zo Widgets** → drag out. Pick a widget in the config screen.

Each widget instance is configured independently: one home screen can show three different widgets.

## Pushing a widget

```bash
cd /home/workspace/Projects/zo-widgets

bun scripts/widget.ts token                # print the shared token
bun scripts/widget.ts list                 # what the app currently sees
bun scripts/widget.ts show dpi-daily       # pretty-print one spec
bun scripts/widget.ts validate spec.json   # check without pushing
bun scripts/widget.ts push dpi-daily -f spec.json
cat spec.json | bun scripts/widget.ts push dpi-daily
bun scripts/widget.ts rm dpi-daily
```

A widget that never changes is a static file. A widget that stays current is a script that regenerates the spec and pushes it — the push is the only interface you need.

## Spec format

```json
{
  "slug": "dpi-daily",
  "title": "DPI Watch",
  "tap_url": "https://cashlessconsumer.zo.space/dpi-watch",
  "blocks": [
    { "type": "big", "value": "21.3B", "label": "UPI txns · Nov" },
    { "type": "line", "text": "Volume up 4.1% MoM", "tone": "good" },
    { "type": "progress", "label": "MDR coverage", "value": 62, "text": "62%" },
    { "type": "rows", "rows": [
      { "k": "IMPS", "v": "0.9B", "tone": "muted" },
      { "k": "AePS", "v": "0.2B" }
    ]},
    { "type": "divider" },
    { "type": "note", "text": "Feb 2026 · NPCI" }
  ]
}
```

| Block | Fields | Notes |
| --- | --- | --- |
| `big` | `value`, `label?` | one headline number, 26sp bold |
| `line` | `text`, `tone?`, `bold?` | up to 3 lines, ellipsised |
| `progress` | `label`, `value` (0–100), `text?`, `tone?` | bar colour follows tone, else 50/80 thresholds |
| `rows` | `rows[]` of `{k, v, tone?}` | key/value pairs, one per line |
| `divider` | — | hairline rule |
| `note` | `text`, `tone?` | 9sp caption for "updated 09:12" |

`tone` is one of `default`, `muted`, `good`, `warn`, `bad`. Unknown block types are dropped rather than failing the whole widget, so the spec can gain new types before the app does. Limits: 30 blocks, 24 chars per number, 200 per line — enforced by both `validate` and the app's parser.

## Server surface

- `GET /api/widgets` — `{widgets: [{slug, title, version, updated_at, blocks, bytes}], count}`
- `GET /api/widgets/:slug` — the spec plus `served_at`; sends `ETag`, answers `If-None-Match` with 304.

Auth is a shared token, checked in that order from `X-Zo-Widget-Token` header, `?key=`, then `Authorization: Bearer`. The header is the one the app uses: the zo.space edge consumes `Authorization` on the public hostname, so Bearer arrives anonymously from outside.

Token resolution: `ZO_WIDGET_TOKEN` env if set, else `specs/.token`. Neither present → 503.

## Refresh

`updatePeriodMillis` is 30 minutes — the Android floor for app-widget polling. Tap the ⟳ in the header to refresh on demand; tap the body to open `tap_url`. The whole widget is one tap target plus the refresh glyph.

Push notifications were deliberately left out: FCM would need a Firebase project, a Google-services key, and a token registration path in exchange for saving 30 minutes of latency.

## Build

```bash
make verify   # unit tests + lint + assembleDebug  (SDK at /opt/android-sdk)
make apk      # verify, then copy to releases/
```

Offline builds work: `./gradlew --offline assembleDebug`.

Live end-to-end check (client code against a running space):

```bash
ZO_WIDGET_TEST_URL=http://localhost:3099 \
ZO_WIDGET_TEST_TOKEN=$(cat specs/.token) \
./gradlew --offline testDebugUnitTest --rerun-tasks
```

## Known limits

- Grayscale-agnostic: the palette is GitHub-dark. Per-widget `accent` is parsed by the app but not yet used in the header.
- No per-block tap targets; RemoteViews composition over dynamically added children is unreliable across launchers.
- The debug build is not signed for Play. Sideload only.
