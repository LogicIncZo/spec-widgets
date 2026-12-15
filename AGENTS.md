# AGENTS.md — zo-widgets

Android widget host + zo.space spec server. Read `README.md` first; it is the spec.

## Shape

- `specs/<slug>.json` — the widget specs the phone sees. Written only by `scripts/widget.ts`. `specs/.token` is the shared secret (gitignored? **no** — it is not committed, keep it out of commits).
- `scripts/widget.ts` — bun CLI: `token | list | show <slug> | validate <file> | push <slug> [-f file] | rm <slug>`. Push bumps `version` + `updated_at` atomically. Validation is duplicated in the app parser; change both together.
- `app/` — Kotlin, plain Views + RemoteViews, no Compose. `WidgetSpecParser` (pure, unit-tested) → `BlockRenderer` (RemoteViews) → `ZoWidgetProvider` (fetch/cache/refresh) → `ConfigActivity` (base URL, token, slug picker).
- Server: space routes `/api/widgets` and `/api/widgets/:slug` read `specs/` at request time — no rebuild needed after a push.

## Gate

```bash
make verify        # testDebugUnitTest + lintDebug + assembleDebug  (SDK /opt/android-sdk, --offline works)
make apk           # verify + copy to releases/zo-widgets-latest.apk
ZO_WIDGET_TEST_URL=http://localhost:3099 ZO_WIDGET_TEST_TOKEN=$(cat specs/.token) \
  ./gradlew --offline testDebugUnitTest --rerun-tasks   # live client↔route check
```

Never weaken the gate to pass. Lint's `RemoteViewLayout` check is load-bearing.

## Gotchas that cost time

- **No raw `<view>` in RemoteViews** — lint errors on it; a 1dp `TextView` with a background is the divider.
- **The zo.space edge eats `Authorization`** on `cashlessconsumer.zo.space`: Bearer returns 401 publicly while working on `localhost:3099`. The app sends `X-Zo-Widget-Token`; the route also accepts `?key=` and Bearer for curl.
- `RemoteViews.removeAllViews` + `addView` is how blocks land in `R.id.body`. Anything dynamically added cannot itself take children — keep blocks flat (`rows` expands to N row views).
- No bold via reflection: separate `widget_block_line_bold.xml`.
- `updatePeriodMillis` below 30 min is silently clamped by Android.
- Widget instances key their slug by `appWidgetId` in prefs; unconfigured instances fall back to `slug_default`.
