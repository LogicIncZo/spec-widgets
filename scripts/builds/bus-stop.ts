#!/usr/bin/env bun
/**
 * Builds the `bus-stop` widget spec from Reclaim City live MTC departures.
 *
 *   bun scripts/builds/bus-stop.ts --stop "Guindy" --dry
 *   bun scripts/builds/bus-stop.ts --stop "13.00867,80.21261"
 *   bun scripts/builds/bus-stop.ts --stop Guindy --routes "21G,27B" --limit 4
 *   bun scripts/builds/bus-stop.ts --loop 120
 *
 * Stop can also live in specs/bus-stop.config.json:
 *   { "stop": "Guindy", "system": "mtc", "routes": [], "limit": 4 }
 */

import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = new URL("../..", import.meta.url).pathname;
const CONFIG = join(ROOT, "specs", "bus-stop.config.json");
const API = "https://api.reclaim.city/transit/v1/departures";

type LiveBus = {
  at?: string;
  route?: string;
  route_id?: string;
  towards?: string;
  stop_id?: string;
  delay_min?: number;
  bus?: string;
  in_min?: number;
};
type TimetableDep = { at?: string; route?: string; towards?: string };
type Departures = {
  stop?: { name?: string; stop_ids?: string[]; map?: string };
  live?: { feed_age_s?: number; buses?: LiveBus[] };
  timetable?: { departures?: TimetableDep[] };
};

type Config = { stop?: string; system?: string; routes?: string[] | string; limit?: number };

function arg(name: string): string | undefined {
  const i = process.argv.indexOf(`--${name}`);
  return i >= 0 ? process.argv[i + 1] : undefined;
}
function config(): Config {
  if (!existsSync(CONFIG)) return {};
  try {
    return JSON.parse(readFileSync(CONFIG, "utf8")) as Config;
  } catch {
    return {};
  }
}
function clean(s: unknown, n: number): string {
  const flat = String(s ?? "").replace(/\s+/g, " ").trim();
  return flat.length <= n ? flat : flat.slice(0, n - 1).trimEnd() + "…";
}
function title(s: string): string {
  return s
    .toLowerCase()
    .replace(/\b(t\.?|b\.?t\.?|r\.?s\.?|m\.?g\.?r\.?|b\.?t)\b\.?/g, (m) => m.toUpperCase())
    .replace(/(^|[\s(-])([a-z])/g, (_, p, c) => p + c.toUpperCase());
}
function istNow(): { hhmm: string; mins: number } {
  const d = new Date(Date.now() + 5.5 * 3600_000);
  const h = d.getUTCHours();
  const m = d.getUTCMinutes();
  return { hhmm: `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}`, mins: h * 60 + m };
}
function minsUntil(hhmm?: string): number | null {
  if (!hhmm) return null;
  const m = /^(\d{1,2}):(\d{2})$/.exec(hhmm.trim());
  if (!m) return null;
  const now = istNow().mins;
  const t = Number(m[1]) * 60 + Number(m[2]);
  return t - now;
}
function etaLabel(min: number | undefined | null): string {
  if (min == null) return "—";
  if (min <= 0) return "Now";
  return `${min} min`;
}

export async function build(stop: string, system: string, routes: string[], limit: number): Promise<Record<string, unknown>> {
  const u = new URL(API);
  u.searchParams.set("system", system);
  u.searchParams.set("stop", stop);
  u.searchParams.set("window_min", "90");
  u.searchParams.set("limit", "20");
  const res = await fetch(u, { headers: { accept: "application/json" } });
  if (!res.ok) throw new Error(`departures ${res.status}: ${(await res.text()).slice(0, 200)}`);
  const data = (await res.json()) as Departures;
  const stopName = clean(data.stop?.name?.split(" (stops:")[0] || stop, 28);
  const want = routes.map((r) => r.trim().toLowerCase()).filter(Boolean);
  const matches = (b: { route?: string; route_id?: string }) => {
    if (!want.length) return true;
    const r = (b.route || b.route_id || "").toLowerCase();
    return want.some((w) => r === w || r.startsWith(w));
  };

  const now = istNow();
  const live = (data.live?.buses ?? [])
    .filter((b) => (b.in_min ?? -1) >= 0 && matches(b))
    .sort((a, b) => (a.in_min ?? 999) - (b.in_min ?? 999))
    .slice(0, limit);

  const blocks: Record<string, unknown>[] = [];
  if (live.length) {
    const first = live[0];
    blocks.push({
      type: "big",
      value: etaLabel(first.in_min),
      label: `${first.route ?? first.route_id ?? "Bus"} to ${title(first.towards ?? "")}`.trim(),
    });
    const rest = live.slice(1);
    if (rest.length) {
      blocks.push({
        type: "rows",
        rows: rest.map((b) => {
          const delay = b.delay_min ?? 0;
          return {
            k: clean(`${b.route ?? b.route_id ?? "?"} → ${title(b.towards ?? "")}`, 24),
            v: etaLabel(b.in_min),
            tone: delay <= 2 ? "good" : delay <= 8 ? "warn" : "bad",
          };
        }),
      });
    }
  } else {
    const sched = (data.timetable?.departures ?? [])
      .filter(matches)
      .map((d) => ({ ...d, mins: minsUntil(d.at) }))
      .filter((d) => d.mins != null && (d.mins as number) >= 0)
      .sort((a, b) => (a.mins as number) - (b.mins as number))
      .slice(0, limit);
    if (sched.length) {
      const first = sched[0];
      blocks.push({
        type: "big",
        value: etaLabel(first.mins),
        label: `${first.route ?? "Bus"} to ${title(first.towards ?? "")} · scheduled`.trim(),
      });
      const rest = sched.slice(1);
      if (rest.length) {
        blocks.push({
          type: "rows",
          rows: rest.map((d) => ({
            k: clean(`${d.route ?? "?"} → ${title(d.towards ?? "")}`, 24),
            v: etaLabel(d.mins),
            tone: "muted",
          })),
        });
      }
    } else {
      blocks.push({ type: "line", text: `No buses listed at ${stopName} in the next 90 min`, tone: "muted" });
    }
  }

  const age = data.live?.feed_age_s;
  const feed = live.length && age != null ? `live MTC · feed ${age}s old` : "MTC timetable (no live buses)";
  blocks.push({ type: "note", text: `${stopName} · ${feed} · ${now.hhmm} IST`, tone: "muted" });

  return {
    title: clean(`Bus stop · ${stopName}`, 60),
    tap_url: data.stop?.map || `https://maps.reclaim.city/buses/`,
    blocks,
  };
}

async function runOnce(): Promise<void> {
  const c = config();
  const stop = (arg("stop") ?? process.env.BUS_STOP ?? c.stop ?? "").trim();
  if (!stop) {
    console.error('error: no stop configured — pass --stop "Name or lat,lon", set BUS_STOP, or add specs/bus-stop.config.json');
    process.exit(1);
  }
  const system = (arg("system") ?? process.env.BUS_SYSTEM ?? c.system ?? "mtc").trim() || "mtc";
  const rawRoutes = arg("routes") ?? process.env.BUS_ROUTES ?? c.routes ?? [];
  const routes = (Array.isArray(rawRoutes) ? rawRoutes.join(",") : String(rawRoutes)).split(",");
  const limit = Math.max(1, Math.min(6, Number(arg("limit") ?? process.env.BUS_LIMIT ?? c.limit ?? 3)));
  const spec = await build(stop, system, routes, limit);
  if (process.argv.includes("--dry")) {
    console.log(JSON.stringify({ slug: "bus-stop", ...spec }, null, 2));
    return;
  }
  const proc = Bun.spawnSync(["bun", "scripts/widget.ts", "push", "bus-stop"], {
    cwd: ROOT,
    stdin: new TextEncoder().encode(JSON.stringify(spec)),
    stdout: "inherit",
    stderr: "inherit",
  });
  if ((proc.exitCode ?? 1) !== 0) process.exit(proc.exitCode ?? 1);
}

if (import.meta.main) {
  const at = process.argv.indexOf("--loop");
  if (at >= 0) {
    const every = Math.max(30, Number(process.argv[at + 1] ?? 120)) * 1000;
    for (;;) {
      try {
        await runOnce();
      } catch (e) {
        console.error(new Date().toISOString(), e instanceof Error ? e.message : e);
      }
      await Bun.sleep(every);
    }
  } else {
    await runOnce();
  }
}
