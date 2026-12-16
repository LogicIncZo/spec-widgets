#!/usr/bin/env bun
/**
 * Minimal self-hosted widget spec server — the generic counterpart to zo.space's /api/widgets.
 *
 *   bun scripts/server.ts [--port 8787] [--dir specs] [--token <tok>]
 *
 * Endpoints:
 *   GET    /widgets         → { widgets: [{ slug, title, version, updated_at, blocks, bytes }] }
 *   GET    /widgets/<slug>  → spec JSON (with ETag → 304)
 *   PUT    /widgets/<slug>  → store a spec from the phone; bumps version + stamps updated_at
 *   DELETE /widgets/<slug>  → remove a spec
 *   POST   /build           → { prompt, metadata?, slug?, model?, save? } → runs OpenCode with the
 *                             spec-widgets skill and returns { ok, slug, version, model, spec }
 *
 * Auth (optional): set a token via --token, WIDGET_TOKEN, or <dir>/.token. Accepted as
 * `X-Widget-Token`, `Authorization: Bearer …`, `X-Zo-Widget-Token`, or `?key=`. With no
 * token configured the server is open — fine on a LAN, put a token on the public internet.
 *
 * /build needs the `opencode` CLI on PATH (and the spec-widgets skill next to this repo, in
 * .opencode/skills/ — or installed globally under ~/.config/opencode/skills/). It inherits
 * OpenCode's default model; override with SPEC_WIDGETS_MODEL or a per-request `model`.
 *
 * Expose it with opentunnel (or any tunnel/reverse proxy):
 *   opentunnel --profile <profile> route add widgets 8787
 *   → https://widgets.<your-tunnel>.opentunnel.xyz is the URL to type into the phone app.
 */

import { existsSync, mkdirSync, readdirSync, readFileSync, renameSync, statSync, unlinkSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { homedir } from "node:os";
import { timingSafeEqual } from "node:crypto";

const args = process.argv.slice(2);
function flag(name: string, fallback: string): string {
  const i = args.indexOf(`--${name}`);
  return i >= 0 && args[i + 1] ? args[i + 1] : fallback;
}
const PORT = Number(flag("port", process.env.PORT ?? "8787"));
const ROOT = join(import.meta.dir, "..");
const DIR = flag("dir", join(import.meta.dir, "..", "specs"));
const OPENCODE_MODEL = process.env.SPEC_WIDGETS_MODEL?.trim() || "";
const BUILD_TIMEOUT_MS = Number(process.env.WIDGET_BUILD_TIMEOUT_MS ?? "170000");
const SLUG = /^[a-z0-9][a-z0-9-]{0,47}$/;
const MAX_BLOCKS = 30;
const MAX_METADATA_BYTES = 8192;

function defaultOpencodeModel(): string {
  try {
    const cfg = JSON.parse(readFileSync(join(homedir(), ".config", "opencode", "opencode.json"), "utf8")) as { model?: unknown };
    return typeof cfg.model === "string" ? cfg.model.trim() : "";
  } catch {
    return "";
  }
}
const DEFAULT_MODEL_LABEL = defaultOpencodeModel();
const TYPES = new Set(["big", "line", "progress", "rows", "divider", "note"]);

mkdirSync(DIR, { recursive: true });

function expectedToken(): string | null {
  const fromFlag = args.includes("--token") ? flag("token", "") : "";
  if (fromFlag.trim()) return fromFlag.trim();
  if (process.env.WIDGET_TOKEN?.trim()) return process.env.WIDGET_TOKEN.trim();
  const file = join(DIR, ".token");
  if (existsSync(file)) {
    const t = readFileSync(file, "utf8").trim();
    if (t) return t;
  }
  return null;
}

function same(a: string, b: string): boolean {
  const ab = Buffer.from(a);
  const bb = Buffer.from(b);
  return ab.length === bb.length && timingSafeEqual(ab, bb);
}

function authorized(req: Request): boolean {
  const token = expectedToken();
  if (!token) return true;
  const header = (name: string) => (req.headers.get(name) ?? "").trim();
  const custom = header("x-widget-token") || header("x-zo-widget-token");
  if (custom && same(custom, token)) return true;
  const auth = header("authorization");
  if (auth.startsWith("Bearer ") && same(auth.slice(7).trim(), token)) return true;
  const key = new URL(req.url).searchParams.get("key")?.trim() ?? "";
  return Boolean(key && same(key, token));
}

function json(data: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store", ...headers },
  });
}

function summary(file: string) {
  const slug = file.replace(/\.json$/, "");
  try {
    const raw = readFileSync(join(DIR, file), "utf8");
    const spec = JSON.parse(raw) as Record<string, unknown>;
    return {
      slug,
      title: typeof spec.title === "string" ? spec.title : slug,
      version: Number(spec.version ?? 1),
      updated_at: typeof spec.updated_at === "string" ? spec.updated_at : null,
      blocks: Array.isArray(spec.blocks) ? spec.blocks.length : 0,
      bytes: statSync(join(DIR, file)).size,
    };
  } catch {
    return { slug, title: slug, version: 0, updated_at: null, blocks: 0, bytes: 0 };
  }
}

function stamp(): string {
  const d = new Date(Date.now() + 5.5 * 3600_000);
  return d.toISOString().replace(/\.\d{3}Z$/, "+05:30");
}

function slugify(raw: string): string {
  const s = raw.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 48).replace(/-+$/, "");
  return s || "widget";
}

function validateSpec(input: unknown): { ok: true; spec: Record<string, unknown> } | { ok: false; error: string } {
  if (!input || typeof input !== "object" || Array.isArray(input)) return { ok: false, error: "spec must be a JSON object" };
  const o = input as Record<string, unknown>;
  if (!Array.isArray(o.blocks)) return { ok: false, error: "spec.blocks must be an array" };
  if (o.blocks.length > MAX_BLOCKS) return { ok: false, error: `too many blocks (max ${MAX_BLOCKS})` };
  for (const raw of o.blocks) {
    if (!raw || typeof raw !== "object") return { ok: false, error: "block is not an object" };
    const type = String((raw as Record<string, unknown>).type ?? "").trim().toLowerCase();
    if (!TYPES.has(type)) return { ok: false, error: `unknown block type "${type}"` };
  }
  return { ok: true, spec: o };
}

function extractJsonObject(text: string): unknown | null {
  let t = text.trim();
  const fence = t.match(/```(?:json)?\s*([\s\S]*?)```/i);
  if (fence) t = fence[1].trim();
  const start = t.indexOf("{");
  const end = t.lastIndexOf("}");
  if (start < 0 || end <= start) return null;
  try {
    return JSON.parse(t.slice(start, end + 1));
  } catch {
    return null;
  }
}

function writeSpec(slug: string, input: Record<string, unknown>): Record<string, unknown> {
  const file = join(DIR, `${slug}.json`);
  const previous = existsSync(file)
    ? (() => {
        try { return JSON.parse(readFileSync(file, "utf8")) as Record<string, unknown>; } catch { return {} as Record<string, unknown>; }
      })()
    : ({} as Record<string, unknown>);
  const stored = {
    ...input,
    slug,
    version: Number(previous.version ?? 0) + 1,
    updated_at: stamp(),
  };
  const tmp = join(DIR, `.${slug}.json.tmp`);
  writeFileSync(tmp, JSON.stringify(stored, null, 2) + "\n");
  renameSync(tmp, file);
  return stored;
}

async function runOpencode(prompt: string, model: string | undefined): Promise<{ ok: true; text: string } | { ok: false; error: string }> {
  const cmd = ["opencode", "run", "--standalone", "--auto", "--format", "json"];
  if (model) cmd.push("--model", model);
  cmd.push(prompt);

  let proc: ReturnType<typeof Bun.spawn>;
  try {
    proc = Bun.spawn({ cmd, cwd: ROOT, stdout: "pipe", stderr: "pipe" });
  } catch (e) {
    return { ok: false, error: `could not start opencode: ${(e as Error).message}` };
  }
  let timedOut = false;
  const timer = setTimeout(() => {
    timedOut = true;
    try { proc.kill(); } catch {}
  }, BUILD_TIMEOUT_MS);
  try {
    const [out, err] = await Promise.all([
      new Response(proc.stdout as ReadableStream).text(),
      new Response(proc.stderr as ReadableStream).text(),
    ]);
    const code = await proc.exited;
    clearTimeout(timer);
    if (timedOut) return { ok: false, error: "opencode timed out" };
    const texts: string[] = [];
    for (const line of out.split("\n")) {
      const trimmed = line.trim();
      if (!trimmed.startsWith("{")) continue;
      try {
        const evt = JSON.parse(trimmed) as { type?: string; part?: { type?: string; text?: string } };
        if (evt.type === "text" && evt.part?.type === "text" && typeof evt.part.text === "string") texts.push(evt.part.text);
      } catch {}
    }
    const text = texts.join("\n").trim();
    if (code !== 0 && !text) return { ok: false, error: `opencode exited ${code}: ${err.trim().slice(-300)}` };
    if (!text) return { ok: false, error: `opencode produced no text: ${err.trim().slice(-300)}` };
    return { ok: true, text };
  } catch (e) {
    clearTimeout(timer);
    try { proc.kill(); } catch {}
    return { ok: false, error: (e as Error).message };
  }
}

async function handleBuild(req: Request): Promise<Response> {
  let body: Record<string, unknown>;
  try {
    const parsed = await req.json();
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return json({ error: "body must be a JSON object" }, 400);
    body = parsed as Record<string, unknown>;
  } catch {
    return json({ error: "body is not JSON" }, 400);
  }

  const prompt = typeof body.prompt === "string" ? body.prompt.trim() : "";
  if (!prompt) return json({ error: "prompt required" }, 400);
  if (prompt.length > 2000) return json({ error: "prompt too long (max 2000 chars)" }, 400);

  const metadata = body.metadata && typeof body.metadata === "object" && !Array.isArray(body.metadata)
    ? (body.metadata as Record<string, unknown>)
    : {};
  const metadataJson = JSON.stringify(metadata);
  if (metadataJson.length > MAX_METADATA_BYTES) return json({ error: "metadata too large" }, 400);

  const wantedSlug = typeof body.slug === "string" && SLUG.test(body.slug.trim()) ? body.slug.trim() : "";
  const model = typeof body.model === "string" && body.model.trim()
    ? body.model.trim()
    : OPENCODE_MODEL || undefined;
  const existing = wantedSlug && existsSync(join(DIR, `${wantedSlug}.json`))
    ? (() => { try { return JSON.parse(readFileSync(join(DIR, `${wantedSlug}.json`), "utf8")) as Record<string, unknown>; } catch { return null; } })()
    : null;

  const fullPrompt = [
    "Use the spec-widgets skill to build ONE home-screen widget spec for the phone that sent this request.",
    "",
    "Phone prompt:",
    prompt,
    "",
    "Phone metadata (JSON):",
    metadataJson,
    existing ? `Existing spec being updated (JSON):\n${JSON.stringify(existing)}` : "",
    wantedSlug ? `Requested slug: ${wantedSlug}` : "",
    "",
    "Reply with ONLY the spec JSON object — no markdown fence, no commentary.",
  ].filter(Boolean).join("\n");

  const ran = await runOpencode(fullPrompt, model);
  if (!ran.ok) return json({ error: ran.error }, 502);

  const rawJson = extractJsonObject(ran.text);
  if (rawJson === null) return json({ error: "agent did not return JSON", raw: ran.text.slice(0, 400) }, 502);
  const checked = validateSpec(rawJson);
  if (!checked.ok) return json({ error: `agent spec invalid: ${checked.error}`, raw: ran.text.slice(0, 400) }, 502);

  const rawSlug = typeof checked.spec.slug === "string" ? checked.spec.slug.trim() : "";
  const slug = wantedSlug || (SLUG.test(rawSlug) ? rawSlug : slugify(String(checked.spec.title ?? prompt)));
  if (body.save === false) {
    return json({ ok: true, slug, version: 0, model: model || DEFAULT_MODEL_LABEL || null, spec: { ...checked.spec, slug } });
  }
  const stored = writeSpec(slug, checked.spec);
  return json({ ok: true, slug, version: stored.version, updated_at: stored.updated_at, model: model || DEFAULT_MODEL_LABEL || null, spec: stored });
}

Bun.serve({
  port: PORT,
  hostname: "0.0.0.0",
  async fetch(req: Request): Promise<Response> {
    const url = new URL(req.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";

    if (path === "/") {
      return new Response(
        "Spec Widgets server\nGET /widgets · GET /widgets/<slug> · PUT /widgets/<slug> · DELETE /widgets/<slug> · POST /build\n",
        { headers: { "content-type": "text/plain; charset=utf-8" } },
      );
    }

    if (!path.startsWith("/widgets") && path !== "/build") return json({ error: "not found" }, 404);
    if (!authorized(req)) return json({ error: "unauthorized" }, 401);

    if (path === "/build") {
      if (req.method !== "POST") return json({ error: "method not allowed" }, 405);
      return handleBuild(req);
    }

    const rest = path.slice("/widgets".length).replace(/^\/+/, "");
    if (rest === "") {
      if (req.method !== "GET") return json({ error: "method not allowed" }, 405);
      const widgets = readdirSync(DIR)
        .filter((f) => f.endsWith(".json") && !f.startsWith(".") && SLUG.test(f.replace(/\.json$/, "")))
        .map(summary)
        .sort((a, b) => a.slug.localeCompare(b.slug));
      return json({ widgets, count: widgets.length });
    }

    const slug = rest;
    if (!SLUG.test(slug)) return json({ error: "bad slug" }, 400);
    const file = join(DIR, `${slug}.json`);

    if (req.method === "GET") {
      if (!existsSync(file)) return json({ error: "no such widget", slug }, 404);

      // Dynamic renderers: scripts/renderers/<slug>.ts exporting render(params) → spec.
      // Any query param (other than auth key) invokes it, so the same slug can serve
      // per-widget values supplied from the phone's configuration screen.
      const renderer = join(ROOT, "scripts", "renderers", `${slug}.ts`);
      const params: Record<string, string[]> = {};
      for (const [k, v] of url.searchParams) {
        if (k !== "key") (params[k] ??= []).push(v);
      }
      if (existsSync(renderer) && Object.keys(params).length > 0) {
        try {
          const mod = await import(`${renderer}?v=${statSync(renderer).mtimeMs}`);
          if (typeof mod.render !== "function") throw new Error("renderer has no render()");
          const rendered = (await mod.render(params)) as Record<string, unknown>;
          let base: Record<string, unknown> = {};
          try { base = JSON.parse(readFileSync(file, "utf8")) as Record<string, unknown>; } catch {}
          if (base.inputs !== undefined && rendered.inputs === undefined) rendered.inputs = base.inputs;
          return json({ ...base, ...rendered, slug, served_at: new Date().toISOString() });
        } catch (e) {
          return json({ error: `render failed: ${e instanceof Error ? e.message : String(e)}` }, 502);
        }
      }

      let raw: string;
      try {
        raw = readFileSync(file, "utf8");
      } catch {
        return json({ error: "unreadable spec" }, 500);
      }
      const etag = `"${Math.round(statSync(file).mtimeMs)}-${raw.length}"`;
      if ((req.headers.get("if-none-match") ?? "") === etag) return new Response(null, { status: 304, headers: { ETag: etag } });
      let spec: Record<string, unknown>;
      try {
        spec = JSON.parse(raw) as Record<string, unknown>;
      } catch {
        return json({ error: "spec is not valid JSON" }, 500);
      }
      return json({ ...spec, slug, served_at: new Date().toISOString() }, 200, { ETag: etag });
    }

    if (req.method === "PUT") {
      let body: unknown;
      try {
        body = await req.json();
      } catch {
        return json({ error: "body is not JSON" }, 400);
      }
      const checked = validateSpec(body);
      if (!checked.ok) return json({ error: checked.error }, 400);
      const stored = writeSpec(slug, checked.spec);
      return json({ ok: true, slug, version: stored.version, updated_at: stored.updated_at });
    }

    if (req.method === "DELETE") {
      try {
        if (existsSync(file)) unlinkSync(file);
      } catch {
        return json({ error: "could not delete" }, 500);
      }
      return json({ ok: true, slug });
    }

    return json({ error: "method not allowed" }, 405);
  },
});

console.log(`spec-widgets server on http://0.0.0.0:${PORT} serving ${DIR} (auth: ${expectedToken() ? "token" : "open"})`);
