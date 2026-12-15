# zo-widgets

Android home-screen widget that renders **widget specs pushed from this Zo box**. Same idea as Claude's
widgets: a small block language, arranged server-side, drawn natively on the phone.

The phone holds no layout logic and no data. Each widget is a JSON spec in `specs/`. Zo rewrites the
spec, the launcher refreshes, the card redraws.

```
specs/<slug>.json  ──►  GET /api/widgets/<slug>  ──►  phone widget (RemoteViews)
        ▲                        (zo.space)                  │
        └──── bun scripts/widget.ts push <slug>              └─ 30 min periodic + tap ⟳
```

## Install

1. Download `releases/zo-widgets-0.1.0.apk` (also at <https://zo.pub/cashlessconsumer/zo-widgets>).
2. Allow install from unknown sources, install. Package `in.cashlessconsumer.zowidgets`, minSdk 26
   (Android 8+) — no Play Store, no Firebase, no third-party SDKs.
3. Long-press the home screen → Widgets → **Zo Widgets** → drag one out.
4. The config screen asks for:
   - **Zo server** — `https://cashlessconsumer.zo.space`
   - **Widget token** — the value from `bun scripts/widget.ts token` (run it in the workspace)
   - **Widget** — pick a slug from the list it fetches.
5. Save. Opening the app from the launcher afterwards edits the same settings and the default slug
   used by any widget added later from the picker.

## Push a widget from Zo

```bash
cd /home/workspace/Projects/zo-widgets

bun scripts/widget.ts list                  # what the app will see
cat spec.json | bun scripts/widget.ts push glm-quota
bun scripts/widget.ts push hello -f spec.json
bun scripts/widget.ts show hello            # pretty-print the stored spec
bun scripts/widget.ts validate spec.json    # check without pushing
bun scripts/widget.ts rm hello              # unpublish (404s on the phone)
bun scripts/widget.ts token                 # print, creating on first use
```

`push` normalizes the spec, increments `version`, stamps `updated_at`, and writes atomically.
Seeded today: `hello` (every block type, a live wire to the API) and `glm-quota` (pushed from
`zai-usage`).
The phone picks it up on its next refresh, or immediately when you tap ⟳ on the card.

## Spec format

```json
{
  "title": "UPI · daily",
  "tap_url": "https://cashlessconsumer.zo.space/payments-hub",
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
| `line` | `text` (≤200), `tone`, `bold` | paragraph, up to 3 lines |
| `progress` | `label`, `value` 0–100, `text`, `tone` | label + bar + right-aligned text |
| `rows` | `rows[]` of `{k, v, tone}` | key/value pairs, one per row |
| `divider` | — | hairline |
| `note` | `text` (≤160), `tone` | small caption |

- `tone`: `default` · `muted` · `good` · `warn` · `bad`. A `progress` bar without a tone colours
  itself by value (≤50 good, ≤80 warn, above bad).
- `tap_url`: `http`/`https` only; tapping the card opens it in the browser.
- Limits enforced by the CLI: ≤30 blocks, ≤48 char slug, strings flattened and truncated.
- Unknown block types are dropped by the app rather than crashing it — so a newer spec on an older
  APK degrades instead of dying. Adding a block type still needs an app update.

## Widgets that build themselves

`scripts/builds/glm-quota.ts` is the worked example: it reads `zai-usage quota --json` and pushes a
spec. `bun scripts/builds/glm-quota.ts --dry` prints the spec without pushing. Any data source can
follow the same shape — build, validate, push.

## What it does not do

- **No server push.** The launcher refreshes on `updatePeriodMillis = 30 min`; Android's floor for
  that is 30 minutes, and WorkManager would only get it to 15. Real push needs FCM, which means
  Firebase in the app — not worth it for a personal widget.
- **No images or SVG.** Text, bars and hairlines only. A picture would need a bitmap block and a
  fetch-cache on the phone.
- **No interactivity beyond tap-toolbar-refresh.** RemoteViews allows one PendingIntent per view.

## Verify

```bash
make verify      # unit tests + lint + debug APK
make apk         # verify, then copy to releases/
ZO_WIDGET_TEST_URL=http://localhost:3099 ZO_WIDGET_TEST_TOKEN=$(cat specs/.token) \
  ./gradlew testDebugUnitTest --rerun-tasks   # includes the live client test
```

Server side:

```bash
T=$(bun scripts/widget.ts token)
curl -s -H "X-Zo-Widget-Token: $T" http://localhost:3099/api/widgets | jq
curl -s -H "X-Zo-Widget-Token: $T" https://cashlessconsumer.zo.space/api/widgets/hello | jq .title
```

## Auth

One shared bearer per workspace. Resolution order: `ZO_WIDGET_TOKEN` env (Settings → Advanced),
then `specs/.token` (gitignored, created by `widget.ts token`, mode 600).

The `Authorization: Bearer` header is **consumed by the zo.space edge on the public host** — a request
that works against `localhost:3099` gets a 401 through `cashlessconsumer.zo.space`. The app therefore
sends `X-Zo-Widget-Token`; the routes also accept `Authorization: Bearer` (localhost, scripts) and
`?key=` (browser checks). Don't rely on the Bearer path through the public edge.

## Layout

```
specs/           one JSON per widget — the source of truth (.token lives here, gitignored)
scripts/widget.ts  the CLI: token / list / show / validate / push / rm
app/             Android module (Kotlin, RemoteViews, no Compose, no AndroidX UI)
releases/        built APKs (gitignored), synced to zo.pub
```

Routes live on zo.space, not in this repo: `/api/widgets` (index), `/api/widgets/:slug` (spec, with
ETag → 304).
