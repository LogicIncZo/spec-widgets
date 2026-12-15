# zo-widgets — agent notes

Android widget host for Zo-authored specs. Read README.md first; this file is the working rules.

## Ground truth

- `specs/<slug>.json` is the only source of truth for what the phone draws. Routes read it at
  request time, so a push is live immediately — no rebuild, no deploy.
- Never hand-write a spec into `specs/` and leave it unvalidated: go through
  `bun scripts/widget.ts push` so version/updated_at are stamped and block limits enforced.
- Routes: `zo.space /api/widgets` and `/api/widgets/:slug` (Hono, `node:fs`, `SPECS` constant points
  at this repo's `specs/`). Edit them with the space tools, not files — they do not exist on disk.
- `specs/.token` is gitignored. Never echo it into a chat, a commit, a public page, or a log.
  `ZO_WIDGET_TOKEN` in Settings → Advanced overrides the file.

## Auth quirk to remember

The public zo.space edge eats `Authorization`. The app sends `X-Zo-Widget-Token`. Bearer works only
against `localhost:3099`. Any new client should send the custom header, not the bearer.

## Compatibility contract

- Block types (`big`, `line`, `progress`, `rows`, `divider`, `note`) must never be renamed or
  repurposed — old APKs are installed on phones and will render garbage.
- New block types are additive: the app skips unknown types, so a new spec on an old APK loses a
  block instead of crashing. That is deliberate; keep the skip path working (`WidgetSpecParser`).
- Field caps in `scripts/widget.ts` and `WidgetSpecParser.kt` are duplicated on purpose (server
  normalizes, client trusts nothing). Change both together.

## Render constraints

RemoteViews only. Allowed: TextView, ImageView, LinearLayout, ProgressBar-free layouts. Not allowed:
`<View>` (lint error `RemoteViewLayout`), Compose, custom views, data binding. Nested dynamic
composition is impossible — `addView` only targets IDs that exist in the base layout, so blocks are a
flat list; a `rows` block expands into N sibling rows.

## Gate

`make verify` (unit tests + lint + assembleDebug) must be green before a commit. The live client test
runs only when `ZO_WIDGET_TEST_URL` is set:

```bash
ZO_WIDGET_TEST_URL=http://localhost:3099 ZO_WIDGET_TEST_TOKEN=$(cat specs/.token) \
  ./gradlew testDebugUnitTest --rerun-tasks
```

## Building pushes from data

Pattern that works: a script (or automation) recomputes the numbers, writes a spec to a temp file,
and calls `widget.ts push <slug>`. Keep the push harmless if the data source fails — build the new
spec, and only push once it validates. Don't leave a widget showing yesterday's numbers without a
`note` saying so; the phone caches the last good spec and marks it stale automatically, but
`updated_at` in a note is what a human reads.

## Release

`make apk` → `releases/zo-widgets-<version>.apk`, then `zopub sync zo-widgets releases/`. Bump
`versionCode`/`versionName` in `app/build.gradle.kts` when the renderer or block set changes.
