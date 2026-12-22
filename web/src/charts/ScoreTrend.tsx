import { Table2 } from "lucide-react";
import { type KeyboardEvent, type PointerEvent, useLayoutEffect, useMemo, useRef, useState } from "react";
import type { AlertState, ScorePoint } from "../api/types";
import { cn } from "../lib/cn";
import { formatDateTime } from "../lib/format";
import { Button } from "../ui/Button";

const HEIGHT = 260;
const M = { top: 18, right: 96, bottom: 30, left: 44 };
const STATE_LABEL: Record<AlertState, string> = { normal: "Normal", suspect: "Suspect", alarm: "Alarm" };

interface Point {
  t: number;
  score: number;
  threshold: number;
  state: AlertState;
  iso: string;
}

/** Clean tick values (1, 2, 2.5, 5 × 10^n) from 0 up to the first one at or above max, so every value fits. */
export function niceTicks(max: number, count = 4): number[] {
  if (!(max > 0)) return [0, 1];
  const raw = max / count;
  const magnitude = 10 ** Math.floor(Math.log10(raw));
  const step = ([1, 2, 2.5, 5, 10].find((m) => m * magnitude >= raw) ?? 10) * magnitude;
  const top = Math.ceil(max / step - 1e-9) * step;
  const ticks: number[] = [];
  for (let v = 0; v <= top + step * 0.001; v += step) ticks.push(Number(v.toFixed(6)));
  return ticks;
}

const HOUR = 3_600_000;
const TIME_STEPS = [HOUR, 3 * HOUR, 6 * HOUR, 12 * HOUR, 24 * HOUR, 48 * HOUR, 7 * 24 * HOUR];

function timeTicks(t0: number, t1: number, width: number): number[] {
  const wanted = Math.max(2, Math.floor(width / 110));
  const step = TIME_STEPS.find((s) => (t1 - t0) / s <= wanted) ?? TIME_STEPS.at(-1)!;
  const offset = new Date(t0).getTimezoneOffset() * 60_000; // align ticks to local midnight / hours
  const first = Math.ceil((t0 - offset) / step) * step + offset;
  const ticks: number[] = [];
  for (let t = first; t <= t1; t += step) ticks.push(t);
  return ticks;
}

/**
 * Anomaly score over time for one machine: one series (2px line over a 10 % wash), the
 * threshold as a labelled dashed reference line, alert episodes as shaded bands named in
 * the legend, a crosshair tooltip for pointer and keyboard, and a table view of every value.
 */
export function ScoreTrend({ points, loading = false }: { points: ScorePoint[]; loading?: boolean }) {
  const box = useRef<HTMLDivElement>(null); // always rendered: measured for the width
  const plot = useRef<HTMLDivElement>(null); // the interactive area: pointer positions are relative to it
  const [width, setWidth] = useState(720);
  const [active, setActive] = useState<number | null>(null);
  const [showTable, setShowTable] = useState(false);
  const hasData = points.length > 0;

  useLayoutEffect(() => {
    const element = box.current;
    if (!element) return;
    const observer = new ResizeObserver(([entry]) => entry && setWidth(Math.max(320, entry.contentRect.width)));
    observer.observe(element);
    return () => observer.disconnect();
  }, [hasData]); // the measured element changes when the empty state gives way to the chart

  const data: Point[] = useMemo(
    () =>
      points
        .map((p) => ({ t: Date.parse(p.window_end), score: p.score, threshold: p.threshold, state: p.alert_state, iso: p.window_end }))
        .sort((a, b) => a.t - b.t),
    [points],
  );

  const chart = useMemo(() => {
    if (data.length === 0) return null;
    const innerW = width - M.left - M.right;
    const innerH = HEIGHT - M.top - M.bottom;
    const t0 = data[0]!.t;
    const t1 = data.at(-1)!.t;
    const span = Math.max(t1 - t0, 1);
    const yMax = niceTicks(Math.max(...data.map((d) => Math.max(d.score, d.threshold))) * 1.05).at(-1)!;
    const x = (t: number) => (t1 === t0 ? M.left + innerW / 2 : M.left + ((t - t0) / span) * innerW);
    const y = (v: number) => M.top + innerH - (Math.max(0, v) / yMax) * innerH;

    // A gap in the data (more than three windows) breaks the line instead of drawing across it.
    const intervals = data.slice(1).map((d, i) => d.t - data[i]!.t).sort((a, b) => a - b);
    const interval = intervals[Math.floor(intervals.length / 2)] ?? 30 * 60_000;
    let line = "";
    let area = "";
    let segmentStart = 0;
    data.forEach((d, i) => {
      const broken = i > 0 && d.t - data[i - 1]!.t > interval * 3;
      if (i === 0 || broken) {
        if (broken) area += `L${x(data[i - 1]!.t)},${y(0)}L${x(data[segmentStart]!.t)},${y(0)}Z`;
        line += `M${x(d.t)},${y(d.score)}`;
        area += `M${x(d.t)},${y(d.score)}`;
        segmentStart = i;
      } else {
        line += `L${x(d.t)},${y(d.score)}`;
        area += `L${x(d.t)},${y(d.score)}`;
      }
    });
    area += `L${x(data.at(-1)!.t)},${y(0)}L${x(data[segmentStart]!.t)},${y(0)}Z`;

    // The threshold can change with a new model version, so it is drawn as steps.
    let threshold = "";
    data.forEach((d, i) => {
      threshold += i === 0 ? `M${M.left},${y(d.threshold)}` : `H${x(d.t)}V${y(d.threshold)}`;
    });
    threshold += `H${M.left + innerW}`;

    // Each window covers the 30 minutes before its end; neighbouring windows in the same state merge.
    const bands: { state: AlertState; from: number; to: number }[] = [];
    for (const d of data) {
      if (d.state === "normal") continue;
      const from = Math.max(t0, d.t - interval);
      const last = bands.at(-1);
      if (last && last.state === d.state && from - last.to <= interval * 0.01) last.to = d.t;
      else bands.push({ state: d.state, from, to: d.t });
    }

    return { innerW, innerH, x, y, yTicks: niceTicks(yMax), xTicks: timeTicks(t0, t1, innerW), line, area, threshold, bands, span };
  }, [data, width]);

  if (data.length === 0 || !chart) {
    return (
      <div ref={box} className="grid h-[260px] place-items-center rounded-lg border border-dashed border-border text-sm text-fg-muted">
        No scored telemetry windows for this machine yet. They appear as the anomaly model scores its telemetry.
      </div>
    );
  }

  const last = data.at(-1)!;
  const shown = active != null ? data[active] : undefined;
  const timeFormat = new Intl.DateTimeFormat(undefined, chart.span <= 36 * HOUR ? { hour: "2-digit", minute: "2-digit" } : { day: "numeric", month: "short" });

  function nearest(clientX: number) {
    const rect = plot.current?.getBoundingClientRect();
    if (!rect || !chart) return;
    const px = clientX - rect.left;
    let best = 0;
    let bestDistance = Infinity;
    data.forEach((d, i) => {
      const distance = Math.abs(chart.x(d.t) - px);
      if (distance < bestDistance) {
        bestDistance = distance;
        best = i;
      }
    });
    setActive(best);
  }

  function onKey(event: KeyboardEvent) {
    const current = active ?? data.length - 1;
    const next = { ArrowLeft: current - 1, ArrowRight: current + 1, Home: 0, End: data.length - 1 }[event.key];
    if (next === undefined) return;
    event.preventDefault();
    setActive(Math.min(data.length - 1, Math.max(0, next)));
  }

  const hasAlarm = chart.bands.some((b) => b.state === "alarm");
  const hasSuspect = chart.bands.some((b) => b.state === "suspect");

  return (
    <div ref={box} className={cn("transition-opacity", loading && "opacity-60")}>
      <div className="mb-3 flex flex-wrap items-center gap-x-5 gap-y-1.5 text-xs text-fg-muted">
        <span className="inline-flex items-center gap-1.5">
          <span className="h-0.5 w-4 rounded-full bg-chart-1" aria-hidden /> Anomaly score
        </span>
        <span className="inline-flex items-center gap-1.5">
          <span className="w-4 border-t-[1.5px] border-dashed border-chart-reference" aria-hidden /> Alarm threshold
        </span>
        {hasSuspect && (
          <span className="inline-flex items-center gap-1.5">
            <span className="size-2.5 rounded-sm bg-warning/30 ring-1 ring-warning/50 ring-inset" aria-hidden /> Suspect
          </span>
        )}
        {hasAlarm && (
          <span className="inline-flex items-center gap-1.5">
            <span className="size-2.5 rounded-sm bg-danger/25 ring-1 ring-danger/50 ring-inset" aria-hidden /> Alarm
          </span>
        )}
        <Button variant="ghost" size="xs" className="ml-auto" onClick={() => setShowTable((v) => !v)} aria-pressed={showTable}>
          <Table2 /> {showTable ? "Hide table" : "Show as table"}
        </Button>
      </div>

      <div
        ref={plot}
        className="relative touch-none rounded-lg outline-offset-4 select-none"
        tabIndex={0}
        role="group"
        aria-label={`Anomaly score per 30-minute window, ${data.length} windows. Latest ${last.score.toFixed(2)} against threshold ${last.threshold.toFixed(2)} (${STATE_LABEL[last.state]}). Use the arrow keys to read values.`}
        onKeyDown={onKey}
        onFocus={() => active == null && setActive(data.length - 1)}
        onBlur={() => setActive(null)}
        onPointerMove={(e: PointerEvent) => nearest(e.clientX)}
        onPointerLeave={() => setActive(null)}
      >
        <svg width={width} height={HEIGHT} className="block overflow-visible" aria-hidden>
          {chart.bands.map((b, i) => (
            <rect
              key={i}
              x={chart.x(b.from)}
              y={M.top}
              width={Math.max(2, chart.x(b.to) - chart.x(b.from))}
              height={chart.innerH}
              className={b.state === "alarm" ? "fill-danger/10" : "fill-warning/15"}
            />
          ))}
          {chart.yTicks.map((v) => (
            <g key={v}>
              <line x1={M.left} x2={M.left + chart.innerW} y1={chart.y(v)} y2={chart.y(v)} className={v === 0 ? "stroke-chart-axis" : "stroke-chart-grid"} strokeWidth={1} shapeRendering="crispEdges" />
              <text x={M.left - 8} y={chart.y(v)} dy="0.32em" textAnchor="end" className="tabular fill-fg-subtle text-[11px]">
                {v}
              </text>
            </g>
          ))}
          {chart.xTicks.map((t) => (
            <text key={t} x={chart.x(t)} y={HEIGHT - 8} textAnchor="middle" className="tabular fill-fg-subtle text-[11px]">
              {timeFormat.format(t)}
            </text>
          ))}
          <path d={chart.area} className="fill-chart-1/10" />
          <path d={chart.threshold} fill="none" className="stroke-chart-reference" strokeWidth={1.5} strokeDasharray="6 4" />
          <text x={M.left + chart.innerW + 8} y={chart.y(last.threshold)} dy="0.32em" className="fill-fg-muted text-[11px]">
            Threshold <tspan className="tabular font-semibold fill-fg">{last.threshold.toFixed(2)}</tspan>
          </text>
          <path d={chart.line} fill="none" className="stroke-chart-1" strokeWidth={2} strokeLinejoin="round" strokeLinecap="round" />
          {Math.abs(chart.y(last.score) - chart.y(last.threshold)) > 14 && (
            <text x={chart.x(last.t) + 10} y={chart.y(last.score)} dy="0.32em" className="tabular fill-fg text-[11px] font-semibold">
              {last.score.toFixed(2)}
            </text>
          )}
          <circle cx={chart.x(last.t)} cy={chart.y(last.score)} r={4} className="fill-chart-1 stroke-surface" strokeWidth={2} />
          {shown && (
            <g>
              <line x1={chart.x(shown.t)} x2={chart.x(shown.t)} y1={M.top} y2={M.top + chart.innerH} className="stroke-fg-subtle" strokeWidth={1} />
              <circle cx={chart.x(shown.t)} cy={chart.y(shown.score)} r={4.5} className="fill-chart-1 stroke-surface" strokeWidth={2} />
            </g>
          )}
        </svg>
        {shown && (
          <div
            className="pointer-events-none absolute top-2 z-10 w-52 rounded-lg border border-border bg-surface p-2.5 text-xs shadow-pop"
            style={{ left: chart.x(shown.t) > width - 240 ? chart.x(shown.t) - 220 : chart.x(shown.t) + 12 }}
            aria-live="polite"
          >
            <p className="text-fg-muted">Window ending {formatDateTime(shown.iso)}</p>
            <div className="mt-2 space-y-1">
              <p className="flex items-center gap-2">
                <span className="h-0.5 w-3 rounded-full bg-chart-1" aria-hidden />
                <span className="tabular text-sm font-semibold text-fg">{shown.score.toFixed(2)}</span>
                <span className="text-fg-muted">score</span>
              </p>
              <p className="flex items-center gap-2">
                <span className="w-3 border-t-[1.5px] border-dashed border-chart-reference" aria-hidden />
                <span className="tabular font-medium text-fg">{shown.threshold.toFixed(2)}</span>
                <span className="text-fg-muted">threshold</span>
              </p>
            </div>
            <p className={cn("mt-2 font-medium", shown.state === "alarm" ? "text-danger-text" : shown.state === "suspect" ? "text-warning-text" : "text-fg-muted")}>
              {STATE_LABEL[shown.state]}
              {shown.score > shown.threshold ? " · above threshold" : ""}
            </p>
          </div>
        )}
      </div>
      <p className="mt-1 text-[11px] text-fg-subtle">Time is the end of each 30-minute telemetry window (when the readings were taken), not when they were processed.</p>

      {showTable && (
        <div className="mt-4 max-h-72 overflow-auto rounded-lg border border-border scrollbar-thin">
          <table className="w-full text-left text-xs">
            <thead className="sticky top-0 bg-surface-2 text-fg-muted">
              <tr>
                <th className="px-3 py-2 font-medium">Window ending</th>
                <th className="px-3 py-2 text-right font-medium">Score</th>
                <th className="px-3 py-2 text-right font-medium">Threshold</th>
                <th className="px-3 py-2 font-medium">State</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {[...data].reverse().map((d) => (
                <tr key={d.t}>
                  <td className="px-3 py-1.5 text-fg-muted">{formatDateTime(d.iso)}</td>
                  <td className="tabular px-3 py-1.5 text-right font-medium text-fg">{d.score.toFixed(2)}</td>
                  <td className="tabular px-3 py-1.5 text-right text-fg-muted">{d.threshold.toFixed(2)}</td>
                  <td className="px-3 py-1.5 text-fg-muted">{STATE_LABEL[d.state]}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
