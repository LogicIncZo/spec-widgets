/**
 * Dynamic renderer for the `bus-stop` widget.
 *
 * The phone's config screen sends its input values as query parameters, e.g.
 *   GET /widgets/bus-stop?stop=Guindy&routes=21G&routes=27B&limit=3
 *
 * The server merges `inputs` from specs/bus-stop.json into the returned spec so the
 * config screen can render the same fields again next time.
 */
import { build } from "../builds/bus-stop";

export async function render(params: Record<string, string[]>): Promise<Record<string, unknown>> {
  const stop = (params.stop ?? []).map((s) => s.trim()).find(Boolean) ?? "";
  if (!stop) {
    return {
      title: "Bus stop",
      tap_url: "https://maps.reclaim.city/buses/",
      blocks: [{ type: "line", text: "Set a stop in widget settings", tone: "muted" }],
    };
  }
  const routes = (params.routes ?? []).map((s) => s.trim()).filter(Boolean);
  const limit = Math.max(1, Math.min(6, Number((params.limit ?? ["3"])[0]) || 3));
  const system = (params.system ?? ["mtc"])[0]?.trim() || "mtc";
  return build(stop, system, routes, limit);
}
