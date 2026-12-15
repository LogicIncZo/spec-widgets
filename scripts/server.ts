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
 *
 * Auth (optional): set a token via --token, WIDGET_TOKEN, or <dir>/.token. Accepted as
 * `X-Widget-Token`, `Authorization: Bearer …`, `X-Zo-Widget-Token`, or `?key=`. With no
 * token configured the server is open — fine on a LAN, put a token on the public internet.
 *
 * Expose it with opentunnel (or any tunnel/reverse proxy):
 *   opentunnel --profile <profile> route add widgets 8787
 *   → https://widgets.<your-tunnel>.opentunnel.xyz is the URL to type into the phone app.
 */

import { existsSync, mkdirSync, readdirSync, readFileSync, renameSync, statSync, unlinkSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { timingSafeEqual } from "node:crypto";

const args = process.argv.slice(2);
function flag(name: string, fallback: string): string {
  const i = args.indexOf(`--${name}`);
  return i >= 0 && args[i + 1] ? args[i + 1] : fallback;
}
const PORT = Number(flag("port", process.env.PORT ?? "8787"));
const DIR = flag("dir", join(import.meta.dir, "..", "specs"));
const SLUG = /^[a-z0-9][a-z0-9-]{0,47}$/;
const MAX_BLOCKS = 30;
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

Bun.serve({
  port: PORT,
  hostname: "0.0.0.0",
  async fetch(req: Request): Promise<Response> {
    const url = new URL(req.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";

    if (path === "/") {
      return new Response(
        "Spec Widgets server\nGET /widgets · GET /widgets/<slug> · PUT /widgets/<slug> · DELETE /widgets/<slug>\n",
        { headers: { "content-type": "text/plain; charset=utf-8" } },
      );
    }

    if (!path.startsWith("/widgets")) return json({ error: "not found" }, 404);
    if (!authorized(req)) return json({ error: "unauthorized" }, 401);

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
      const previous = existsSync(file) ? (() => {
        try {
          return JSON.parse(readFileSync(file, "utf8")) as Record<string, unknown>;
        } catch {
          return {} as Record<string, unknown>;
        }
      })() : ({} as Record<string, unknown>);
      const spec = {
        ...checked.spec,
        slug,
        version: Number(previous.version ?? 0) + 1,
        updated_at: stamp(),
      };
      const tmp = join(DIR, `.${slug}.json.tmp`);
      writeFileSync(tmp, JSON.stringify(spec, null, 2) + "\n");
      renameSync(tmp, file);
      return json({ ok: true, slug, version: spec.version, updated_at: spec.updated_at });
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

