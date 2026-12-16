# spec-widgets

Docs & agent setup: https://logicinczo.github.io/spec-widgets/ · [setup guide](https://logicinczo.github.io/spec-widgets/setup.html) · [agent brief](https://logicinczo.github.io/spec-widgets/AGENTS.md)

Android home-screen widget host for a small **JSON widget-spec language**. Same idea as Claude's
widgets: a block language drawn natively on the phone — with no dependency on Zo.

Three ways a widget gets its spec:

1. **Prompt → widget on the phone.** Describe the widget in the editor; the app sends `POST {base}/build`
   with the prompt plus phone metadata (device model, Android version, screen size/density). The reference
   server runs OpenCode with the bundled `spec-widgets` skill and returns a spec (and stores it).
2. **Built by hand on the phone.** The app has a block editor (big, line, progress, rows, divider, note).
   Saved specs live on the phone under `local_spec_<slug>` in prefs. No server, no account.
3. **Fetched from any server.** Point Settings at a base URL (a self-hosted box behind
   [opentunnel](https://opentunnel.xyz), a static host, or `https://cashlessconsumer.zo.space/api`).
   The app reads `GET {base}/widgets` and `GET {base}/widgets/{slug}`.

```
local editor ──► phone prefs ──────────────► RemoteViews
specs/<slug>.json ──► GET {base}/widgets/<slug> ──► phone widget (RemoteViews)
        ▲                         (any HTTPS host / opentunnel)
        └──── bun scripts/widget.ts push <slug>   (optional CLI)
```

## Install

1. Build or download `releases/spec-widgets-latest.apk`.
   Latest release: https://github.com/LogicIncZo/spec-widgets/releases/latest/download/spec-widgets-latest.apk
   The app checks GitHub Releases on launch (throttled to every 6 h) and from the toolbar overflow
   menu (**Check for updates**). When a newer `versionName` is published, a card shows the release
   and **Download & install** fetches the `spec-widgets-latest.apk` asset and opens the system
   installer (allow "Install unknown apps" for Spec Widgets once).
2. Install (package `in.cashlessconsumer.specwidgets`, minSdk 26 / Android 8+, no Play Store, no
   Firebase, no third-party SDKs).
3. Long-press the home screen → Widgets → **Spec Widgets** → drag one out. The configure screen
   lets you pick a widget for that instance, create one on the phone (**New widget**), load server
   widgets, and **Save & refresh**.
4. The launcher screen (**Spec Widgets**) lists widgets on the phone and cached server widgets;
   the FAB **New widget** opens the editor, and the toolbar menu has **Sync** and **Settings**.
   - **Server settings:** enter the base URL (e.g. `https://widgets.your-tunnel.opentunnel.xyz`)
     and optional token, **Save**, then **Test & load widgets** caches the server list.
   - **On the phone:** build or edit widgets offline; tapping a remote widget copies it to the
     phone before opening the editor.
5. The UI is Material 3 (dark) and split into separate activities: `MainActivity`,
   `ConfigureWidgetActivity`, `EditorActivity`, `SettingsActivity`.

## API contract (any server)

| request | response |
| --- | --- |
| `GET {base}/widgets` | `{"widgets":[{"slug":"hello","title":"Hello"}]}` |
| `GET {base}/widgets/{slug}` | one spec JSON (below) |
| `PUT {base}/widgets/{slug}` | optional; *Upload to server* in the editor sends the spec here |
| `POST {base}/build` | `{prompt, metadata?, slug?, model?, save?}` → `{ok, slug, version, model, spec}` via OpenCode + the `spec-widgets` skill |

- Slug: `[a-z0-9][a-z0-9-]{0,47}`.
- Token is optional. When set, the app sends it as `X-Widget-Token` **and**
  `Authorization: Bearer <token>`.
- `base` may include a path prefix (e.g. `https://cashlessconsumer.zo.space/api`).

### Self-hosting with opentunnel

A reference server is included:

```bash
mkdir -p ~/.config/opencode/skills                                   # install the skill for OpenCode
ln -sfn "$PWD/.opencode/skills/spec-widgets" ~/.config/opencode/skills/spec-widgets
bun scripts/server.ts --port 8787 --dir specs --token "$(openssl rand -base64 24)"
# expose it on your tunnel (same shape as the Services/opentunnel README)
opentunnel --profile <profile> route add widgets 8787   # check `opentunnel route --help`
```

The phone's base URL is then `https://widgets.<tunnel-host>` (the route name you picked, if your
opentunnel profile names routes by subdomain). `server.ts` serves the JSON contract above, accepts
tokens in `X-Widget-Token` / `X-Zo-Widget-Token` / `Authorization: Bearer` / `?key=`, and bumps
`version` + stamps `updated_at` (IST) on every `PUT`.

Data-feed scripts still push via the CLI when you want cron-built widgets:

```bash
bun scripts/widget.ts list                  # what the app will see
cat spec.json | bun scripts/widget.ts push glm-quota
bun scripts/widget.ts push hello -f spec.json
bun scripts/widget.ts show hello            # pretty-print the stored spec
bun scripts/widget.ts validate spec.json    # check without pushing
bun scripts/widget.ts rm hello              # unpublish (404s on the phone)
bun scripts/widget.ts token                 # print, creating on first use
```

## Spec format

```json
{
  "title": "UPI · daily",
  "tap_url": "https://example.org/payments-hub",
  "blocks": [
    { "type": "big", "value": "21.3B", "label": "txns · Nov 2026" },
    { "type": "progress", "label": "MDR on UPI", "value": 42, "text": "42%", "tone": "warn" },
    { "type": "rows", "rows": [
        { "k": "P2M share", "v": "62%", "tone": "good" },
        { "k": "value", "v": "₹28.4 lakh cr" } ] },
    { "type": "divider" },
    { "type": "line", "text": "RBI keeps zero MDR on UPI P2M.", "tone": "muted" },
    { "type": "note", "text": "updated 09:12 IST" }
  ]
}
```

| block | fields | renders |
| --- | --- | --- |
| `big` | `value` (≤24), `label` (≤60) | large number + caption |
| `line` | `text` (≤180), `tone`, `bold` | paragraph, up to 3 lines |
| `progress` | `label`, `value` 0–100, `text`, `tone` | label + bar + right-aligned text |
| `rows` | `rows[]` of `{k, v, tone}` | key/value pairs, one per row |
| `divider` | — | hairline |
| `note` | `text` (≤120), `tone` | small caption |

- In the phone editor, rows are written one per line: `key = value`, optionally `| warn`.
- Prompt builds: `spec-widgets/SKILL.md` defines the block contract and tells the model to use
  the phone metadata (device model, `screen.width_dp` etc.) when choosing layout density.
  `SPEC_WIDGETS_MODEL` (or `model` in the request) overrides OpenCode's default model; when unset
  the server uses whatever `~/.config/opencode/opencode.json` sets as `model`.
- `tone`: `default` · `muted` · `good` · `warn` · `bad`. A `progress` bar without a tone colours
  itself by value (≤50 good, ≤80 warn, above bad).
- `tap_url`: `http`/`https` only; tapping the card opens it in the browser.
- Limits: ≤30 drawn blocks/lines, ≤48 char slug, strings flattened and truncated.
- Unknown block types are dropped by the app rather than crashing it — a newer spec on an older APK
  degrades instead of dying.

## Widget inputs

A spec may declare inputs; the phone's configure screen renders one field per input and sends
the saved values as query parameters on every refresh (`GET /widgets/<slug>?stop=Guindy&routes=21G&routes=27B`).

```json
{
  "inputs": [
    { "key": "stop", "label": "Stop", "type": "text", "hint": "name, stop id or lat,lon", "required": true },
    { "key": "routes", "label": "Routes", "type": "list", "hint": "one per line or comma-separated" },
    { "key": "limit", "label": "Rows", "type": "choice", "options": ["2", "3", "4"], "default": "3" },
    { "key": "night", "label": "Night mode", "type": "toggle", "default": "false" }
  ]
}
```

| type | phone field | query values |
| --- | --- | --- |
| `text` | single-line field | `key=value` |
| `list` | multi-line field / comma-separated | repeated `key=v1&key=v2` |
| `choice` | Material dropdown | `key=value` |
| `toggle` | Material switch | `key=true` or `key=false` |

`key` must match `^[a-z0-9_][a-z0-9_-]{0,31}$`; up to 12 inputs per spec. Values are stored per
home-screen widget instance (`inputs_<widgetId>`), so two bus widgets can watch different stops.

Server side, a dynamic widget is `scripts/renderers/<slug>.ts` exporting
`render(params: Record<string, string[]>)` → spec fields (`title`, `tap_url`, `blocks`).
When the request has any query param (other than `key`), `GET /widgets/<slug>` runs the renderer;
the static `specs/<slug>.json` supplies the `inputs` schema and a fallback when no params are sent.
See `scripts/renderers/bus-stop.ts` for the reference implementation.

## Per-widget inputs (configuration, not prompt)

A static spec can declare top-level `inputs[]`; the app renders those fields in the widget's
configuration screen (per home-screen instance) and sends each value as a query parameter on
refresh: `GET {base}/widgets/{slug}?stop=Guindy&routes=21G&routes=27B&limit=3`.

```json
"inputs": [
  { "key": "stop", "label": "Stop", "type": "text", "hint": "Name, stop ID or lat,lon", "required": true },
  { "key": "routes", "label": "Routes", "type": "list", "hint": "One per line or comma-separated" },
  { "key": "limit", "label": "Rows", "type": "choice", "options": ["2", "3", "4"], "default": "3" }
]
```

- `type`: `text` · `list` (multiline; each line/comma becomes a repeated query param) · `choice` · `toggle`.
- Optional: `hint`, `options`, `default`, `required`. Keys `[a-z0-9_][a-z0-9_-]{0,31}`, up to 12 inputs.
- **Server side:** a static `specs/<slug>.json` carries the `inputs` schema (and a placeholder
  preview). If `scripts/renderers/<slug>.ts` exists and any non-auth query param is present, the
  reference server calls its `render(params: Record<string, string[]>)` and serves the result,
  merging the base spec's `inputs` (and any fields the renderer omits). For `bus-stop` this is
  `scripts/renderers/bus-stop.ts`, which wraps `scripts/builds/bus-stop.ts` `build()`.
- Values are stored per widget id on the phone (`inputs_<widgetId>`), cached body is cleared on
  save, and refresh fires immediately.

## Widget inputs (per-instance configuration)

A spec can declare user-configurable inputs. The app renders fields for them in **Choose widget**,
stores the values per home-screen widget, and sends them as query params on every refresh:

```json
{
  "inputs": [
    { "key": "stop", "label": "Stop", "type": "text", "hint": "Stop name or lat,lon", "required": true },
    { "key": "routes", "label": "Routes", "type": "list" },
    { "key": "limit", "label": "Rows", "type": "choice", "options": ["2", "3", "4"], "default": "3" }
  ]
}
```

- Types: `text` · `list` (comma/newline separated → repeated query params) · `choice` · `toggle`.
- Refresh calls `GET /widgets/<slug>?stop=Guindy&routes=21G&routes=27B&limit=3`.
- A server may compute the spec per request: `scripts/renderers/<slug>.ts` exporting
  `render(params: Record<string, string[]>)` is called whenever non-auth query params are present.
  Static `specs/<slug>.json` supplies the `inputs` schema; see `scripts/renderers/bus-stop.ts`.

## Data-fed builders

`scripts/builds/*.ts` read a live source, emit a spec, and push it through `scripts/widget.ts`
(which validates, bumps `version` and stamps `updated_at`).

- **Bus stop (live MTC)** — `bun scripts/builds/bus-stop.ts --stop "Guindy"` pulls
  `api.reclaim.city/transit/v1/departures` (system `mtc`) and renders the next live buses.
  Stop can be a name, stop id, or `lat,lon`; `--routes 21G,27B` filters to route prefixes;
  `--limit 4` sets the number of rows. Defaults can live in `specs/bus-stop.config.json`
  (`{"stop":"Guindy","system":"mtc","routes":[],"limit":4}`). `--dry` prints instead of pushing.
  Live arrivals need a refreshed spec, so run it on a loop (e.g. every 2 min) and tap ⟳ on the
  widget; Android's own update floor is 30 min.

## Existing zo.space setup (still works)

Base URL `https://cashlessconsumer.zo.space/api` and the token from
`bun scripts/widget.ts token` (sent as `X-Widget-Token`; the routes accept it alongside
`X-Zo-Widget-Token`). The public edge consumes `Authorization`, so the custom header is the reliable
path there.

## What it does not do

- **No server push.** The launcher refreshes on `updatePeriodMillis = 30 min`; Android's floor for
  that is 30 minutes. Real push needs FCM (Firebase), intentionally absent.
- **No images or SVG.** Text, bars and hairlines only.
- **No interactivity beyond tap-toolbar-refresh.**
- Remote widgets are cached per widget instance; a failed refresh keeps the last good spec and marks
  it stale. Local widgets don't need a network at all.

## Updates

- `Updater.kt` calls `GET https://api.github.com/repos/LogicIncZo/spec-widgets/releases/latest`,
  compares `tag_name` (e.g. `v0.5.0`) with the installed package `versionName`, and picks the
  `spec-widgets-latest.apk` asset (falling back to the first `.apk`). APK is downloaded to
  `cacheDir/updates/` and handed to the system installer via FileProvider
  (authority `${applicationId}.updates`, `res/xml/file_paths.xml`).
- Automated install is not possible for a sideloaded app on stock Android; the user taps through
  the system install dialog. The `REQUEST_INSTALL_PACKAGES` permission is declared for this.

## Verify

```bash
make verify      # unit tests + lint + debug APK
make apk         # verify, then copy to releases/spec-widgets-latest.apk
WIDGET_TEST_URL=http://127.0.0.1:8791 WIDGET_TEST_TOKEN=<tok> \
  ./gradlew testDebugUnitTest --rerun-tasks     # includes the live client test
```

Server smoke test:

```bash
bun scripts/server.ts --port 8791 --dir /tmp/sw-test --token tok &
curl -s -H "X-Widget-Token: tok" http://127.0.0.1:8791/widgets | jq
```

## Layout

```
specs/             one JSON per remote widget (.token lives here, gitignored)
scripts/widget.ts  CLI: token / list / show / validate / push / rm
scripts/server.ts  reference HTTP server for any box (GET list/spec, PUT upload)
scripts/builds/    data-fed spec generators (e.g. glm-quota)
app/               Android module (Kotlin, RemoteViews, no Compose, no AndroidX UI)
releases/          built APKs (gitignored)
docs/              GitHub Pages site (index, setup, agents, AGENTS.md, llms.txt)
```

The `zo.space /api/widgets` routes still point at this repo's `specs/` directory.
