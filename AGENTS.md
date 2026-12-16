# spec-widgets — agent notes

Android widget host for JSON specs: on-phone builder plus any HTTP spec server. Read README.md
first. Formerly `zo-widgets` (package renamed to `in.cashlessconsumer.specwidgets`, appId change
means a fresh install; old installs are a separate app).

## Ground truth

- **Local widgets** live on the phone in SharedPreferences under `local_spec_<slug>` (JSON written
  by `Drafts.toJson`). Widget instances bind via `source_<id>` = `local` + `slug_<id>`.
- **Remote widgets** come from any server implementing `GET {base}/widgets` and
  `GET {base}/widgets/{slug}`; last good body is cached per widget instance (`body_<id>`), so a dead
  network still draws.
- `specs/<slug>.json` is the source of truth for the remote CLI flow and for the zo.space routes.
  Never hand-write a spec into `specs/` and leave it unvalidated: use `bun scripts/widget.ts push`
  so version/updated_at are stamped and block limits enforced.
- Reference server: `bun scripts/server.ts --port 8787 --dir specs --token …` (GET list/spec, PUT
  upload, DELETE). Meant to sit behind opentunnel.
- Prompt→widget: `POST /build` runs `opencode run --standalone --auto --format json` from the repo
  (so `.opencode/skills/spec-widgets/SKILL.md` is discovered; also symlinked at
  `~/.config/opencode/skills/spec-widgets` and `/home/workspace/Skills/spec-widgets`). Phone posts
  `{prompt, metadata:{device_model, screen:{width_px,height_px,width_dp,height_dp,density,...}}}`.
  Default model is OpenCode's configured default (currently `kilo/deepseek/deepseek-v4.1-flash-1214`;
  override with `SPEC_WIDGETS_MODEL` or request `model`). Timeout `WIDGET_BUILD_TIMEOUT_MS` (170 s).
- Routes: `zo.space /api/widgets` and `/api/widgets/:slug` (Hono, `node:fs`, `SPECS` points at
  `/home/workspace/Projects/spec-widgets/specs`). Edit them with the space tools, not files.
- `specs/.token` is gitignored. Never echo it into a chat, commit, public page or log.
  `ZO_WIDGET_TOKEN` in Settings → Advanced overrides the file for the zo.space routes.

## Auth quirk to remember

The public zo.space edge eats `Authorization`. The app sends `X-Widget-Token` + Bearer; the
zo.space routes accept `X-Widget-Token`, `X-Zo-Widget-Token`, Bearer (localhost only) and `?key=`.
Bearer alone through the public edge gets 401.

## Compatibility contract

- Block types (`big`, `line`, `progress`, `rows`, `divider`, `note`) must never be renamed or
  repurposed — old APKs are installed on phones and will render garbage.
- New block types are additive: the app skips unknown types (`WidgetSpecParser`).
- Field caps in `scripts/widget.ts`, `scripts/server.ts` and `WidgetSpecParser.kt` are duplicated on
  purpose (server normalizes, client trusts nothing). Change all together.
- `Drafts` (editor ↔ JSON) caps must match `WidgetSpecParser`. Editor round-trip is unit-tested.

## Render constraints

RemoteViews only. Allowed: TextView, ImageView, LinearLayout, ProgressBar-free layouts. Not allowed:
`<View>` (lint `RemoteViewLayout`), Compose, custom views, data binding. Blocks are a flat list;
`rows` expands into N sibling rows.

## Gate

`make verify` (unit tests + lint + assembleDebug) must be green before a commit. The live client test
runs only when `WIDGET_TEST_URL` is set:

```bash
WIDGET_TEST_URL=http://127.0.0.1:8791 WIDGET_TEST_TOKEN=<tok> \
  ./gradlew testDebugUnitTest --rerun-tasks
```

## Release

`make apk` → `releases/spec-widgets-latest.apk` (optionally copy to
`releases/spec-widgets-0.3.0.apk` and sync with `zopub sync spec-widgets releases/`). Bump
`versionCode`/`versionName` in `app/build.gradle.kts` when the renderer or block set changes.
Attach `spec-widgets-latest.apk` (exact name) to the GitHub release — the in-app updater reads
`releases/latest` and needs that asset name to offer an update.


## OpenCode build (prompt → widget)

- Default OpenCode model on this box (2026-12-16): `console-tokenrouter/deepseek/deepseek-v4.1-flash-1214-free`.
  The console provider ships as `aisdk:@ai-sdk/openai` (Responses API), which TokenRouter rejects with
  `prompt_cache_key requires unsupported platform state`; `~/.config/opencode/opencode.json` overrides
  `providers["console-tokenrouter"].package` to `aisdk:@ai-sdk/openai-compatible` (chat completions). Keep
  this override; `opencode-console sync` preserves it.
- Server model override: `SPEC_WIDGETS_MODEL=<provider/model>`; otherwise OpenCode's default applies.

## Persistent instance on this box

- User services: `spec-widgets` (process, `127.0.0.1:8791`, serves `specs/`) and `spec-widgets-tunnel` (`opentunnel serve --profile default`, XDG dirs under `Services/spec-widgets/opentunnel/`).
- Base URL: `https://widgets.o62vzx5ycss7.opentunnel.xyz`; token in `specs/.token`. `POST /build` works over it using OpenCode's default model (`console-tokenrouter/deepseek/deepseek-v4.1-flash-1214-free`).

## UI (Material 3, separate activities)

- `MainActivity` (LAUNCHER): server summary card + **On this phone** / **From server** widget lists; FAB **New widget** → `EditorActivity`; toolbar **Sync** / **Settings**.
- `ConfigureWidgetActivity` (APPWIDGET_CONFIGURE): bind one home-screen instance; pick local/server widget, **New widget**, **Edit / copy selected**, **Load server widgets**, **Save & refresh**.
- `EditorActivity`: prompt→agent (`POST /build`) or manual blocks with Material dropdowns/fields, preview, save/upload/delete.
- `SettingsActivity`: base URL + token, **Test & load widgets** caches the list.
- Theme: `AppTheme` = `Theme.Material3.Dark.NoActionBar`; palette `md_*` in `values/colors.xml`; icons `res/drawable/ic_*.xml`. Deps: `com.google.android.material:material:1.12.0`, `androidx.appcompat:appcompat:1.7.0`.
- `res/xml/widget_info.xml` `android:configure` → `ConfigureWidgetActivity`; `SpecWidgetProvider.prompt()` PendingIntent also targets it.

## Widget inputs (query-param configuration)

- Spec declares top-level `inputs[]`: `{key,label,type:text|list|choice|toggle,hint,options[],default,required}`; parsed in `WidgetSpecParser` (up to 12, key regex `[a-z0-9_][a-z0-9_-]{0,31}`).
- `ConfigureWidgetActivity` loads the selected widget's spec (local json or remote `GET /widgets/<slug>`), renders fields under the picker, and stores values per widget id as `inputs_<widgetId>` JSON (`key -> [values]`). Required inputs are enforced on save.
- `SpecWidgetProvider` builds the query with `WidgetApi.queryFromInputs` (repeated params for lists) and fetches `GET /widgets/<slug>?...`; cached body is cleared on config save.
- Server: static `specs/<slug>.json` holds the `inputs` schema; `scripts/renderers/<slug>.ts` exporting `render(params: Record<string,string[]>)` is invoked when any non-auth query param is present. Reference: `scripts/renderers/bus-stop.ts` (stop text, routes list, limit choice).
