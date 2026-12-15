#!/usr/bin/env bun
/**
 * Widget spec CLI — how Zo pushes a widget to the phone.
 *
 *   bun scripts/widget.ts token              # print (or create) the shared token
 *   bun scripts/widget.ts list               # what the app will see
 *   bun scripts/widget.ts show <slug>        # one spec, pretty-printed
 *   bun scripts/widget.ts validate <file>    # check a spec without pushing
 *   bun scripts/widget.ts push <slug> -f spec.json
 *   cat spec.json | bun scripts/widget.ts push <slug>
 *   bun scripts/widget.ts rm <slug>
 *
 * A push bumps `version` and stamps `updated_at`; the next launcher refresh picks it up.
 */

import { chmodSync, existsSync, mkdirSync, readdirSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { randomBytes } from "node:crypto";

const SPECS = join(import.meta.dir, "..", "specs");
const TOKEN_FILE = join(SPECS, ".token");

const SLUG = /^[a-z0-9][a-z0-9-]{0,47}$/;
const TYPES = ["big", "line", "progress", "rows", "divider", "note"] as const;
const MAX_BLOCKS = 30;
const HEX = /^#[0-9a-fA-F]{6}$/;

type Json = Record<string, unknown>;

function cut(v: unknown, n: number): string {
  const s = typeof v === "string" ? v : v == null ? "" : String(v);
  const flat = s.replace(/\s+/g, " ").trim();
  return flat.length <= n ? flat : flat.slice(0, n - 1).trimEnd() + "…";
}

function fail(msg: string): never {
  console.error(`error: ${msg}`);
  process.exit(1);
}

export function validate(input: unknown, slug: string): Json {
  if (!SLUG.test(slug)) fail(`bad slug "${slug}" — lowercase letters, digits, hyphens, max 48`);
  if (!input || typeof input !== "object") fail("spec must be a JSON object");
  const o = input as Json;
  const blocks = o.blocks;
  if (!Array.isArray(blocks)) fail("spec.blocks must be an array");
  const out: Json[] = [];
  blocks.forEach((raw, i) => {
    if (!raw || typeof raw !== "object") fail(`blocks[${i}] is not an object`);
    const b = raw as Json;
    const type = String(b.type ?? "").trim().toLowerCase();
    if (!(TYPES as readonly string[]).includes(type)) {
      fail(`blocks[${i}].type "${type}" is not one of ${TYPES.join(", ")}`);
    }
    if (type === "divider") {
      out.push({ type });
      return;
    }
    if (type === "rows") {
      if (!Array.isArray(b.rows) || b.rows.length === 0) fail(`blocks[${i}].rows must be a non-empty array`);
      const rows = (b.rows as Json[]).map((r, j) => {
        if (!r || typeof r !== "object") fail(`blocks[${i}].rows[${j}] is not an object`);
        const k = cut(r.k, 24);
        if (!k) fail(`blocks[${i}].rows[${j}].k is empty`);
        return { k, v: cut(r.v, 48), ...(r.tone ? { tone: cut(r.tone, 8) } : {}) };
      });
      out.push({ type, rows });
      return;
    }
    if (type === "big") {
      const value = cut(b.value, 24);
      if (!value) fail(`blocks[${i}].value is empty`);
      out.push({ type, value, ...(b.label ? { label: cut(b.label, 60) } : {}) });
      return;
    }
    if (type === "progress") {
      const value = Number(b.value);
      if (!Number.isFinite(value)) fail(`blocks[${i}].value must be a number (0-100)`);
      out.push({
        type,
        label: cut(b.label, 40),
        value: Math.max(0, Math.min(100, value)),
        ...(b.text ? { text: cut(b.text, 16) } : {}),
        ...(b.tone ? { tone: cut(b.tone, 8) } : {}),
      });
      return;
    }
    const text = cut(b.text, type === "line" ? 180 : 120);
    if (!text) fail(`blocks[${i}].text is empty`);
    out.push({
      type,
      text,
      ...(b.tone ? { tone: cut(b.tone, 8) } : {}),
      ...(type === "line" && b.bold ? { bold: true } : {}),
    });
  });
  if (out.length === 0) fail("spec has no blocks");
  const drawn = out.reduce((n, b) => n + (b.type === "rows" ? (b.rows as Json[]).length : 1), 0);
  if (drawn > MAX_BLOCKS) fail(`spec draws ${drawn} views, max is ${MAX_BLOCKS}`);

  const tapUrl = typeof o.tap_url === "string" && /^https?:\/\//i.test(o.tap_url.trim()) ? o.tap_url.trim() : undefined;
  return {
    slug,
    title: cut(o.title, 60) || slug,
    ...(tapUrl ? { tap_url: tapUrl } : {}),
    blocks: out,
  };
}

function specPath(slug: string): string {
  if (!SLUG.test(slug)) fail(`bad slug "${slug}"`);
  return join(SPECS, `${slug}.json`);
}

function readSpec(slug: string): Json | null {
  const p = specPath(slug);
  if (!existsSync(p)) return null;
  return JSON.parse(readFileSync(p, "utf8")) as Json;
}

function stamp(): string {
  const d = new Date(Date.now() + 5.5 * 3600_000);
  return d.toISOString().replace(/\.\d{3}Z$/, "+05:30");
}

function write(slug: string, spec: Json) {
  mkdirSync(SPECS, { recursive: true });
  const tmp = join(SPECS, `.${slug}.json.tmp`);
  writeFileSync(tmp, JSON.stringify(spec, null, 2) + "\n");
  renameSync(tmp, specPath(slug));
}

function token(): string {
  if (process.env.ZO_WIDGET_TOKEN?.trim()) return process.env.ZO_WIDGET_TOKEN.trim();
  mkdirSync(SPECS, { recursive: true });
  if (existsSync(TOKEN_FILE)) return readFileSync(TOKEN_FILE, "utf8").trim();
  const fresh = randomBytes(24).toString("base64url");
  writeFileSync(TOKEN_FILE, fresh + "\n", { mode: 0o600 });
  chmodSync(TOKEN_FILE, 0o600);
  return fresh;
}

function list(): Json[] {
  if (!existsSync(SPECS)) return [];
  return readdirSync(SPECS)
    .filter((f) => f.endsWith(".json") && !f.startsWith("."))
    .map((f) => {
      try {
        const s = JSON.parse(readFileSync(join(SPECS, f), "utf8")) as Json;
        return {
          slug: String(s.slug ?? f.replace(/\.json$/, "")),
          title: String(s.title ?? ""),
          version: Number(s.version ?? 1),
          updated_at: String(s.updated_at ?? ""),
          blocks: Array.isArray(s.blocks) ? s.blocks.length : 0,
        };
      } catch {
        return { slug: f.replace(/\.json$/, ""), title: "(unreadable)", version: 0, updated_at: "", blocks: 0 };
      }
    })
    .sort((a, b) => a.slug.localeCompare(b.slug));
}

async function readInput(args: string[]): Promise<string> {
  const at = args.indexOf("-f");
  const file = at >= 0 ? args[at + 1] : args.indexOf("--file") >= 0 ? args[args.indexOf("--file") + 1] : undefined;
  if (file) return readFileSync(file, "utf8");
  if (process.stdin.isTTY) fail("no spec given — pass -f <file> or pipe JSON on stdin");
  return await new Response(process.stdin).text();
}

async function main() {
  const [cmd, ...rest] = process.argv.slice(2);
  switch (cmd) {
    case "token": {
      console.log(token());
      return;
    }
    case "list": {
      const rows = list();
      if (rows.length === 0) {
        console.log("no specs yet");
        return;
      }
      for (const r of rows) {
        console.log(`${r.slug.padEnd(20)} v${String(r.version).padEnd(4)} ${String(r.blocks).padStart(2)} blocks  ${r.updated_at}  ${r.title}`);
      }
      return;
    }
    case "show": {
      const s = readSpec(rest[0] ?? "");
      if (!s) fail(`no spec "${rest[0]}"`);
      console.log(JSON.stringify(s, null, 2));
      return;
    }
    case "validate": {
      const file = rest[0] ?? fail("usage: validate <file>");
      const parsed = JSON.parse(readFileSync(file, "utf8")) as Json;
      validate(parsed, String(parsed.slug ?? "widget"));
      console.log(`ok — ${file}`);
      return;
    }
    case "push": {
      const slug = rest[0] ?? fail("usage: push <slug> [-f file]");
      if (!SLUG.test(slug)) fail(`bad slug "${slug}"`);
      const incoming = JSON.parse(await readInput(rest)) as Json;
      const clean = validate(incoming, slug);
      const prev = readSpec(slug);
      const version = Number(prev?.version ?? 0) + 1;
      write(slug, { ...clean, version, updated_at: stamp() });
      console.log(`pushed ${slug} v${version} → ${specPath(slug)}`);
      return;
    }
    case "rm": {
      const slug = rest[0] ?? fail("usage: rm <slug>");
      const p = specPath(slug);
      if (!existsSync(p)) fail(`no spec "${slug}"`);
      renameSync(p, join(SPECS, `.trash-${Date.now()}-${slug}.json`));
      console.log(`removed ${slug}`);
      return;
    }
    default:
      console.log(
        [
          "usage: bun scripts/widget.ts <command>",
          "  token                       print (or create) the shared widget token",
          "  list                        list specs the app can see",
          "  show <slug>                 print one spec",
          "  validate <file>             validate a spec file",
          "  push <slug> [-f file]       validate, bump version, write",
          "  rm <slug>                   remove a spec",
        ].join("\n"),
      );
  }
}

if (import.meta.main) main();
