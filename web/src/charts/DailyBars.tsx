import { useLayoutEffect, useMemo, useRef, useState } from "react";
import type { TrendPoint } from "../api/types";
import { cn } from "../lib/cn";
import { formatDay } from "../lib/format";
import { niceTicks } from "./ScoreTrend";

const HEIGHT = 220;
const M = { top: 12, right: 12, bottom: 26, left: 32 };

const SERIES = [
  { key: "alarms", label: "Alarms raised", className: "fill-chart-1", swatch: "bg-chart-1" },
  { key: "completed", label: "Repairs completed", className: "fill-chart-2", swatch: "bg-chart-2" },
] as const;

/** Every n-th day gets an axis label, so labels never collide (about 64 px each). */
export function labelEvery(days: number, innerWidth: number): number {
  const fit = Math.max(1, Math.floor(innerWidth / 64));
  return Math.max(1, Math.ceil(days / fit));
}

/**
 * Alarms raised and repairs completed per day, as paired bars: whether the team keeps up with what the
 * models find. Hover or focus a day for its numbers; the table view carries the same data.
 */
export function DailyBars({ points }: { points: TrendPoint[] }) {
  const box = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(720);
  const [active, setActive] = useState<number | null>(null);
  const [showTable, setShowTable] = useState(false);

  useLayoutEffect(() => {
    const element = box.current;
    if (!element) return;
    const observer = new ResizeObserver(([entry]) => entry && setWidth(Math.max(300, entry.contentRect.width)));
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  const chart = useMemo(() => {
    const innerW = width - M.left - M.right;
    const innerH = HEIGHT - M.top - M.bottom;
    const max = Math.max(1, ...points.map((p) => Math.max(p.alarms, p.completed)));
    const ticks = niceTicks(max, 3).filter((t) => Number.isInteger(t));
    const yMax = ticks.at(-1) ?? max;
    const slot = innerW / Math.max(points.length, 1);
    const gap = 2; // surface gap between the pair
    const bar = Math.max(1.5, Math.min(14, (slot * 0.7 - gap) / 2));
    const y = (v: number) => M.top + innerH - (v / yMax) * innerH;
    return { innerW, innerH, ticks, slot, bar, gap, y, every: labelEvery(points.length, innerW) };
  }, [points, width]);

  const total = (key: "alarms" | "completed") => points.reduce((sum, p) => sum + p[key], 0);
  const shown = active != null ? points[active] : undefined;

  return (
    <div>
      <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
        <ul className="flex flex-wrap gap-4 text-xs text-fg-muted" aria-label="Legend">
          {SERIES.map((s) => (
            <li key={s.key} className="flex items-center gap-1.5">
              <span className={cn("size-2.5 rounded-sm", s.swatch)} aria-hidden />
              {s.label} <span className="tabular font-medium text-fg">{total(s.key)}</span>
            </li>
          ))}
        </ul>
        <button type="button" className="text-xs font-medium text-accent-text hover:underline" onClick={() => setShowTable((v) => !v)} aria-expanded={showTable}>
          {showTable ? "Show chart" : "Show as table"}
        </button>
      </div>
      {showTable ? (
        <div className="max-h-[260px] overflow-y-auto rounded-lg border border-border scrollbar-thin">
          <table className="w-full text-sm">
            <thead className="sticky top-0 bg-surface-2 text-left text-xs text-fg-muted">
              <tr>
                <th className="px-3 py-2 font-medium">Day</th>
                <th className="px-3 py-2 text-right font-medium">Alarms raised</th>
                <th className="px-3 py-2 text-right font-medium">Repairs completed</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {[...points].reverse().map((p) => (
                <tr key={p.day}>
                  <td className="px-3 py-1.5">{formatDay(p.day)}</td>
                  <td className="tabular px-3 py-1.5 text-right">{p.alarms}</td>
                  <td className="tabular px-3 py-1.5 text-right">{p.completed}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <div ref={box} className="relative" onMouseLeave={() => setActive(null)}>
          <svg width={width} height={HEIGHT} role="img" aria-label={`Alarms raised and repairs completed per day over ${points.length} days`} className="block max-w-full">
            {chart.ticks.map((t) => (
              <g key={t}>
                <line x1={M.left} x2={M.left + chart.innerW} y1={chart.y(t)} y2={chart.y(t)} className="stroke-chart-grid" strokeWidth={1} />
                <text x={M.left - 8} y={chart.y(t)} dy="0.32em" textAnchor="end" className="fill-fg-subtle text-[11px] tabular">
                  {t}
                </text>
              </g>
            ))}
            {points.map((p, i) => {
              const cx = M.left + chart.slot * (i + 0.5);
              return (
                <g key={p.day}>
                  {active === i && <rect x={cx - chart.slot / 2} y={M.top} width={chart.slot} height={chart.innerH} className="fill-surface-2" />}
                  {SERIES.map((s, k) => {
                    const v = p[s.key];
                    if (v === 0) return null;
                    const x = k === 0 ? cx - chart.gap / 2 - chart.bar : cx + chart.gap / 2;
                    const top = chart.y(v);
                    const h = M.top + chart.innerH - top;
                    const r = Math.min(2, chart.bar / 2, h);
                    // Rounded at the data end, square on the baseline.
                    return <path key={s.key} className={s.className} d={`M${x},${top + h}V${top + r}q0,-${r} ${r},-${r}h${chart.bar - 2 * r}q${r},0 ${r},${r}V${top + h}Z`} />;
                  })}
                  {i % chart.every === 0 && (
                    <text x={cx} y={HEIGHT - 8} textAnchor="middle" className="fill-fg-subtle text-[11px]">
                      {new Intl.DateTimeFormat(undefined, { day: "numeric", month: "short", timeZone: "UTC" }).format(new Date(`${p.day}T00:00:00Z`))}
                    </text>
                  )}
                  <rect
                    x={cx - chart.slot / 2}
                    y={M.top}
                    width={chart.slot}
                    height={chart.innerH}
                    fill="transparent"
                    onMouseEnter={() => setActive(i)}
                    onFocus={() => setActive(i)}
                    onBlur={() => setActive(null)}
                    tabIndex={-1}
                  />
                </g>
              );
            })}
            <line x1={M.left} x2={M.left + chart.innerW} y1={M.top + chart.innerH} y2={M.top + chart.innerH} className="stroke-chart-axis" strokeWidth={1} />
          </svg>
          {shown && active != null && (
            <div
              className="pointer-events-none absolute top-1 z-10 w-44 rounded-lg border border-border bg-surface px-3 py-2 text-xs shadow-pop"
              style={{ left: Math.min(Math.max(M.left + chart.slot * (active + 0.5) - 88, 0), width - 176) }}
            >
              <p className="mb-1 font-medium text-fg">{formatDay(shown.day)}</p>
              {SERIES.map((s) => (
                <p key={s.key} className="flex items-center justify-between gap-2 text-fg-muted">
                  <span className="flex items-center gap-1.5">
                    <span className={cn("size-2 rounded-sm", s.swatch)} aria-hidden />
                    {s.label}
                  </span>
                  <span className="tabular font-medium text-fg">{shown[s.key]}</span>
                </p>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
