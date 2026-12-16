# spec-widgets — agent setup brief

You are setting up a **widget spec server** for the spec-widgets Android app on this machine: a small HTTP server that serves JSON widget specs, exposed to the phone through OpenTunnel. The phone reads `GET {base}/widgets` and `GET {base}/widgets/{slug}`.

Follow the steps in order and run the verification commands. Report only what you actually observed.

## Bounds

- Work in the current directory. If it is not already a spec-widgets checkout, `git clone https://github.com/LogicIncZo/spec-widgets.git`.
- Do not stop or reconfigure unrelated services. Do not touch other OpenTunnel routes or profiles.
- Reuse an existing OpenTunnel tunnel on the default profile if one is already up; otherwise create one. For an isolated test, export
  `XDG_STATE_HOME=$PWD/.opentunnel/state XDG_DATA_HOME=$PWD/.opentunnel/share XDG_CONFIG_HOME=$PWD/.opentunnel/config`
  before any `opentunnel` command — the tunnel identity then lives in the work directory.
- If port 8787 is busy, pick another free port and use it consistently below.

## Steps

1. **Check tools.** You need `bun`, `curl`, `git`, and `opentunnel`.
   ```bash
   bun --version && curl --version | head -1 && git --version && opentunnel --version
   ```
   If `opentunnel` is missing:
   ```bash
   curl -fsSL https://opentunnel.xyz/install | sh
   ```
   (Installed to `~/.local/bin` or similar — make sure it is on `PATH`.)

2. **Install the OpenCode skill (if `opencode` is installed).** The /build endpoint needs it.
   ```bash
   mkdir -p ~/.config/opencode/skills
   ln -sfn "$PWD/.opencode/skills/spec-widgets" ~/.config/opencode/skills/spec-widgets   # repo-local .opencode/skills works as-is from the repo cwd
   ```

3. **Get the repo and a token.**
   ```bash
   # in the spec-widgets checkout
   bun scripts/widget.ts token        # creates specs/.token on first use and prints it
   ```

4. **Start the server in the background.**
   ```bash
   PORT=8787
   nohup bun scripts/server.ts --port "$PORT" --dir specs > /tmp/spec-widgets-server.log 2>&1 &
   sleep 1
   ```

5. **Verify the HTTP contract locally** (401 without token, 200 with).
   ```bash
   TOKEN=$(cat specs/.token)
   curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:$PORT/widgets               # expect 401
   curl -s -H "X-Widget-Token: $TOKEN" http://127.0.0.1:$PORT/widgets | head -c 300; echo   # expect JSON
   ```

6. **Create a demo widget.**
   ```bash
   cat > /tmp/demo.json <<'JSON'
{
  "title": "Hello from spec-widgets",
  "blocks": [
    { "type": "big", "value": "OK", "label": "widget spec server is live" },
    { "type": "rows", "rows": [ { "k": "server", "v": "opentunnel", "tone": "good" } ] },
    { "type": "note", "text": "edit specs and tap refresh on the phone widget" }
  ]
}
JSON
   bun scripts/widget.ts push demo -f /tmp/demo.json
   curl -s -H "X-Widget-Token: $TOKEN" http://127.0.0.1:$PORT/widgets/demo | head -c 300; echo
   ```

6b. **Widget inputs (optional).** Add an `inputs` array to a spec to let the user configure values on the phone (text, list, choice, toggle). The app sends them as query params (`GET /widgets/<slug>?stop=Guindy`). To compute a spec per request, add `scripts/renderers/<slug>.ts` exporting `render(params)`; the reference server calls it whenever non-auth query params are present and merges `inputs` from the static spec.

7. **Expose it with OpenTunnel.**
   ```bash
   opentunnel status || true
   # if no tunnel exists yet:
   opentunnel up
   opentunnel route add widgets $PORT
   opentunnel status
   ```
   Wait for the certificate if needed (first `up` can take a minute; retry `opentunnel status` a few times).
   The tunnel hostname is `<tunnel-id>.opentunnel.xyz`; the route `widgets` becomes `https://widgets.<tunnel-id>.opentunnel.xyz`.

8. **Verify the public URL.**
   ```bash
   TUNNEL_HOST=...   # tunnel-id.opentunnel.xyz from opentunnel status
   curl -s -o /dev/null -w '%{http_code}\n' https://widgets.$TUNNEL_HOST/widgets                # expect 401
   curl -s -H "X-Widget-Token: $TOKEN" https://widgets.$TUNNEL_HOST/widgets | head -c 300; echo  # expect 200 JSON
   ```

9. **Verify the prompt builder (if OpenCode is available).**
   ```bash
   curl -s -m 180 -X POST http://127.0.0.1:$PORT/build \
     -H "X-Widget-Token: $TOKEN" -H "Content-Type: application/json" \
     -d '{"prompt":"a simple focus timer widget","metadata":{"device_model":"Pixel 8","screen":{"width_dp":412,"height_dp":915}},"save":false}' | head -c 300; echo
   ```
   Expect JSON with `ok:true` and a `spec` object. It may take ~10–30 s; skip if `opencode` is not installed.

## Report back

Finish with exactly these, plainly:

- **Base URL for the phone:** `https://widgets.<tunnel-id>.opentunnel.xyz`
- **Token:** the value of `specs/.token` (or "none — server is open")
- **Demo widget slug:** `demo` + its title
- **Verification:** HTTP codes observed locally and publicly (401 without token, 200 with)
- **Server:** PID and log path (`/tmp/spec-widgets-server.log`), or the systemd/nohup command used
- **Blockers:** exact errors if any step failed; what still works

## Phone side (tell the operator)

Install `spec-widgets-latest.apk` from https://github.com/LogicIncZo/spec-widgets/releases/latest/download/spec-widgets-latest.apk, drag a Spec Widgets widget onto the home screen, enter the base URL and token in Settings (toolbar). For a prompt-built widget: **New widget** → type a prompt → **Generate widget with agent** → review → **Save widget**. To bind the demo: **Load server widgets**, pick `demo`, then **Save & refresh**.
