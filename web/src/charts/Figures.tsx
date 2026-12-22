import type { Contributor, HealthStatus } from "../api/types";
import { cn } from "../lib/cn";
import { describeFeature, formatSigma } from "../lib/format";
import { Tooltip } from "../ui/Tooltip";

/**
 * Score against threshold as a meter. The fill carries severity (blue below 75 % of the
 * threshold, amber approaching it, red past it); the tick marks the threshold. The numbers
 * are always printed beside it, so colour is never the only cue.
 */
export function ScoreMeter({
  score,
  threshold,
  className,
  showValues = true,
}: {
  score: number | null;
  threshold: number | null;
  className?: string;
  showValues?: boolean;
}) {
  if (score == null || threshold == null || threshold <= 0) {
    return <span className={cn("text-xs text-fg-subtle", className)}>No score</span>;
  }
  const max = Math.max(threshold * 2, score * 1.05);
  const ratio = score / threshold;
  const fill = ratio >= 1 ? "bg-danger" : ratio >= 0.75 ? "bg-warning" : "bg-info";
  return (
    <div
      className={cn("flex items-center gap-2.5", className)}
      role="meter"
      aria-valuenow={score}
      aria-valuemin={0}
      aria-valuemax={max}
      aria-label={`Anomaly score ${score.toFixed(2)}, threshold ${threshold.toFixed(2)}`}
    >
      <div className="relative h-1.5 w-20 shrink-0 rounded-full bg-surface-3">
        <div className={cn("absolute inset-y-0 left-0 rounded-full", fill)} style={{ width: `${Math.min(100, (score / max) * 100)}%` }} />
        <div className="absolute -top-1 -bottom-1 w-0.5 -translate-x-1/2 rounded-full bg-fg-muted" style={{ left: `${(threshold / max) * 100}%` }} />
      </div>
      {showValues && (
        <span className="tabular text-xs whitespace-nowrap text-fg-muted">
          <span className="font-medium text-fg">{score.toFixed(2)}</span> / {threshold.toFixed(2)}
        </span>
      )}
    </div>
  );
}

const HEALTH_ORDER: { status: HealthStatus; label: string; fill: string }[] = [
  { status: "AT_RISK", label: "At risk", fill: "bg-danger" },
  { status: "WATCH", label: "Watch", fill: "bg-warning" },
  { status: "UNKNOWN", label: "No data", fill: "bg-fg-subtle/60" },
  { status: "HEALTHY", label: "Healthy", fill: "bg-success" },
];

/** The fleet as one whole split by health: a thin segmented bar and a legend that carries the numbers. */
export function HealthBar({ counts, onSelect }: { counts: Record<HealthStatus, number>; onSelect?: (status: HealthStatus) => void }) {
  const total = HEALTH_ORDER.reduce((sum, h) => sum + counts[h.status], 0);
  const share = (n: number) => (total ? Math.round((n / total) * 100) : 0);
  return (
    <div>
      <div className="flex h-2 gap-0.5" role="img" aria-label={HEALTH_ORDER.map((h) => `${h.label}: ${counts[h.status]}`).join(", ")}>
        {total === 0 && <div className="h-full flex-1 rounded-full bg-surface-3" />}
        {HEALTH_ORDER.filter((h) => counts[h.status] > 0).map((h) => (
          <Tooltip key={h.status} content={`${h.label}: ${counts[h.status]} of ${total} machines (${share(counts[h.status])} %)`}>
            <div className={cn("h-full rounded-full first:rounded-l-full last:rounded-r-full", h.fill)} style={{ flexGrow: counts[h.status] }} />
          </Tooltip>
        ))}
      </div>
      <ul className="mt-3 grid grid-cols-2 gap-x-4 gap-y-1.5 sm:grid-cols-4">
        {HEALTH_ORDER.map((h) => (
          <li key={h.status}>
            <button
              type="button"
              onClick={() => onSelect?.(h.status)}
              disabled={!onSelect}
              className="flex w-full items-center gap-2 rounded-md py-0.5 text-left text-xs text-fg-muted enabled:hover:text-fg"
            >
              <span className={cn("size-2 shrink-0 rounded-full", h.fill)} aria-hidden />
              <span className="flex-1 truncate">{h.label}</span>
              <span className="tabular font-medium text-fg">{counts[h.status]}</span>
            </button>
          </li>
        ))}
      </ul>
    </div>
  );
}

/**
 * What drives an anomaly score: each feature's robust z-score (how many spreads it is away
 * from the machine's normal), as bars from a zero line, the value printed at the tip.
 */
export function ContributorBars({ contributors, className }: { contributors: Contributor[]; className?: string }) {
  if (contributors.length === 0) {
    return <p className={cn("text-sm text-fg-muted", className)}>No feature stands out from normal operation.</p>;
  }
  const max = Math.max(3, ...contributors.map((c) => Math.abs(c.robust_z)));
  const twoSided = contributors.some((c) => c.robust_z < 0);
  const span = twoSided ? 50 : 100; // % of the track one side may use
  const origin = twoSided ? 50 : 0;
  return (
    <ul className={cn("space-y-3", className)}>
      {contributors.map((c) => {
        const feature = describeFeature(c.feature);
        const width = (Math.abs(c.robust_z) / max) * span;
        const positive = c.robust_z >= 0;
        return (
          <li key={c.feature} className="grid grid-cols-[minmax(0,1.5fr)_minmax(0,1fr)_3rem] items-center gap-3">
            <div className="min-w-0">
              <p className="truncate text-[13px] font-medium text-fg">{feature.name}</p>
              {feature.detail && <p className="truncate text-xs text-fg-muted">{feature.detail}</p>}
            </div>
            <div className="relative h-6" aria-label={`${feature.name}: ${formatSigma(c.robust_z)} ${positive ? "above" : "below"} normal`}>
              <span className="absolute inset-y-0 w-px bg-chart-axis" style={{ left: `${origin}%` }} aria-hidden />
              <span
                className={cn("absolute top-1/2 h-2.5 -translate-y-1/2 bg-chart-1", positive ? "rounded-r" : "rounded-l")}
                style={positive ? { left: `${origin}%`, width: `${width}%` } : { right: `${100 - origin}%`, width: `${width}%` }}
                aria-hidden
              />
            </div>
            <span className="tabular text-right text-xs font-medium whitespace-nowrap text-fg">{formatSigma(c.robust_z)}</span>
          </li>
        );
      })}
    </ul>
  );
}
