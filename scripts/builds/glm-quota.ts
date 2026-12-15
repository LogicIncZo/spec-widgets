#!/usr/bin/env bun
/**
 * Builds the `glm-quota` widget spec from `zai-usage quota --json` and pushes it.
 *
 *   bun scripts/builds/glm-quota.ts            # push
 *   bun scripts/builds/glm-quota.ts --dry      # print the spec only
 *
 * Same shape as any other widget feed: read a data source, emit blocks, let widget.ts
 * validate + stamp. Add a sibling file per data source.
 */

import { $ } from "bun";

type Limit = { id: string; label?: string; percentage: number; nextResetTime?: number };

function hoursUntil(ts?: number): string {
  if (!ts) return "—";
  const ms = ts - Date.now();
  if (ms <= 0) return "now";
  const h = Math.floor(ms / 3_600_000);
  const d = Math.floor(h / 24);
  return d >= 1 ? `${d}d ${h % 24}h` : `${h}h`;
}

export async function build(): Promise<Record<string, unknown>> {
  const bin = process.env.ZAI_USAGE_BIN ?? `${process.env.HOME}/.local/bin/zai-usage`;
  const out = await $`${bin} quota --json`.quiet().text();
  const q = JSON.parse(out) as { plan?: string; limits?: Limit[] };
  const limits = (q.limits ?? []).filter((l) => Number.isFinite(l.percentage));
  if (!limits.length) throw new Error("no limits in zai-usage output");

  const worst = limits.reduce((a, b) => (b.percentage > a.percentage ? b : a));
  const shown = limits.filter((l) => l !== worst).slice(0, 3);
  const ist = new Date().toLocaleTimeString("en-IN", {
    timeZone: "Asia/Kolkata",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  });

  return {
    title: `GLM · ${(q.plan ?? "plan").toLowerCase()}`,
    blocks: [
      { type: "big", value: `${Math.round(worst.percentage)}%`, label: `${worst.label ?? worst.id} used` },
      {
        type: "progress",
        label: worst.label ?? worst.id,
        value: Math.round(worst.percentage),
        text: `resets in ${hoursUntil(worst.nextResetTime)}`,
      },
      ...(shown.length
        ? [
            {
              type: "rows",
              rows: shown.map((l) => ({
                k: l.label ?? l.id,
                v: `${Math.round(l.percentage)}% · ${hoursUntil(l.nextResetTime)}`,
                tone: l.percentage > 80 ? "bad" : l.percentage > 50 ? "warn" : "default",
              })),
            },
          ]
        : []),
      { type: "note", text: `zai-usage · ${ist} IST` },
    ],
  };
}

if (import.meta.main) {
  const spec = await build();
  if (process.argv.includes("--dry")) {
    console.log(JSON.stringify(spec, null, 2));
  } else {
    const proc = Bun.spawnSync(["bun", "scripts/widget.ts", "push", "glm-quota"], {
      cwd: new URL("../..", import.meta.url).pathname,
      stdin: new TextEncoder().encode(JSON.stringify(spec)),
      stdout: "inherit",
      stderr: "inherit",
    });
    process.exit(proc.exitCode ?? 1);
  }
}
