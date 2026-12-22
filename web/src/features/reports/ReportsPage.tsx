import { ChartColumn, Clock, Gauge, type LucideIcon, Timer, TrendingUp, Users, Wrench } from "lucide-react";
import type { ReactNode } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { useReliability } from "../../api/queries";
import { DailyBars } from "../../charts/DailyBars";
import { cn } from "../../lib/cn";
import { formatCount, formatDay, formatHours, formatRate } from "../../lib/format";
import { Card, CardBody, CardHeader, PageHeader } from "../../ui/Card";
import { Segmented } from "../../ui/Form";
import { Mono, RelativeTime } from "../../ui/Misc";
import { EmptyState, ErrorState, Skeleton, SkeletonRows } from "../../ui/States";

const PERIODS = ["7", "30", "90"] as const;
type Period = (typeof PERIODS)[number];

export function ReportsPage() {
  const [params, setParams] = useSearchParams();
  const period: Period = (PERIODS as readonly string[]).includes(params.get("days") ?? "") ? (params.get("days") as Period) : "30";
  const days = Number(period);
  const { summary, trend, machines, technicians } = useReliability(days);
  const s = summary.data;

  function setPeriod(next: Period) {
    const p = new URLSearchParams(params);
    p.set("days", next);
    setParams(p, { replace: true });
  }

  return (
    <>
      <PageHeader
        title="Reports"
        description="How fast alarms turn into decisions and repairs, which machines need the most work, and how the work is spread. Figures come from the event stream and include every case, not only the ones on the board."
        actions={
          <Segmented<Period>
            label="Period"
            value={period}
            onChange={setPeriod}
            options={[
              { value: "7", label: "7 days" },
              { value: "30", label: "30 days" },
              { value: "90", label: "90 days" },
            ]}
          />
        }
      />

      {summary.error ? (
        <Card>
          <ErrorState error={summary.error} onRetry={() => void summary.refetch()} />
        </Card>
      ) : (
        <>
          {s && (
            <p className="mb-3 text-xs text-fg-muted">
              {formatDay(s.from)} to {formatDay(s.to)} (UTC days)
            </p>
          )}
          <div className={cn("grid grid-cols-2 gap-3 sm:gap-4 xl:grid-cols-4", summary.isFetching && s && "opacity-70 transition-opacity")}>
            <Kpi icon={TrendingUp} label="Alarms raised" value={s && formatCount(s.alarms)} loading={!s}>
              {s && (
                <>
                  {formatCount(s.approved)} approved · {formatCount(s.rejected)} rejected
                  {s.approval_rate != null && <> ({formatRate(s.approval_rate)} approved)</>}
                </>
              )}
            </Kpi>
            <Kpi icon={Clock} label="Time to decision" value={s && formatHours(s.mean_hours_to_decision)} hint="average" loading={!s}>
              {s && <>Median {formatHours(s.median_hours_to_decision)}, from alarm to a planner's decision</>}
            </Kpi>
            <Kpi icon={Wrench} label="Time to repair" value={s && formatHours(s.mean_hours_to_repair)} hint="average" loading={!s}>
              {s && <>From start of work to completion · {formatCount(s.completed)} completed</>}
            </Kpi>
            <Kpi icon={Timer} label="Alarm to fixed" value={s && formatHours(s.mean_hours_alarm_to_fixed)} hint="average" loading={!s}>
              From the alarm to the completed repair: the whole loop
            </Kpi>
            <Kpi icon={Gauge} label="Started on time" value={s && formatRate(s.on_time_rate)} loading={!s}>
              Completed work that started on or before its planned day
            </Kpi>
            <Kpi icon={Wrench} label="Open work orders" value={s && formatCount(s.open_work)} loading={!s} tone={s && s.overdue_now > 0 ? "danger" : undefined}>
              {s && (s.overdue_now > 0 ? <span className="font-medium text-danger-text">{s.overdue_now} overdue now</span> : "None overdue")}
            </Kpi>
            <Kpi icon={ChartColumn} label="Cancelled" value={s && formatCount(s.cancelled)} loading={!s}>
              Work orders closed without a repair
            </Kpi>
            <Kpi icon={Users} label="Decisions taken" value={s && formatCount(s.decided)} loading={!s}>
              Approvals and rejections in the period
            </Kpi>
          </div>
        </>
      )}

      <Card className="mt-6">
        <CardHeader title="Alarms and repairs per day" description="When the orange bars keep up with the blue ones, the team is keeping up with what the models find." />
        <CardBody>
          {trend.error ? (
            <ErrorState error={trend.error} onRetry={() => void trend.refetch()} />
          ) : !trend.data ? (
            <Skeleton className="h-[240px] w-full" />
          ) : (
            <DailyBars points={trend.data} />
          )}
        </CardBody>
      </Card>

      <div className="mt-6 grid grid-cols-1 gap-6 2xl:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
        <Card className="overflow-hidden">
          <CardHeader title="Machines with the most alarms" description="Where maintenance time goes. Frequent alarms with short gaps point to a recurring fault." />
          {machines.error ? (
            <ErrorState error={machines.error} onRetry={() => void machines.refetch()} />
          ) : !machines.data ? (
            <SkeletonRows rows={5} className="px-5 pb-5" />
          ) : machines.data.length === 0 ? (
            <EmptyState icon={ChartColumn} title="No alarms in this period" />
          ) : (
            <Table
              head={["Machine", "Alarms", "Completed", "Repair time", "Between alarms", "Last alarm"]}
              rows={machines.data.slice(0, 12).map((m) => ({
                key: m.machine_id,
                cells: [
                  <>
                    <Link to={`/machines/${encodeURIComponent(m.machine_id)}`} className="font-semibold text-fg hover:underline">
                      <Mono>{m.machine_id}</Mono>
                    </Link>
                    <div className="text-xs text-fg-muted">{m.facility_id}</div>
                  </>,
                  <Bar value={m.alarms} max={Math.max(...machines.data.map((x) => x.alarms), 1)} />,
                  formatCount(m.completed),
                  formatHours(m.repair_hours),
                  formatHours(m.mean_hours_between_alarms),
                  <RelativeTime iso={m.last_alarm_at} />,
                ],
              }))}
            />
          )}
        </Card>
        <Card className="overflow-hidden">
          <CardHeader title="Technicians" description="Current load and the period's completed work" />
          {technicians.error ? (
            <ErrorState error={technicians.error} onRetry={() => void technicians.refetch()} />
          ) : !technicians.data ? (
            <SkeletonRows rows={4} className="px-5 pb-5" />
          ) : technicians.data.length === 0 ? (
            <EmptyState icon={Users} title="No work has been assigned yet" />
          ) : (
            <Table
              head={["Technician", "Planned", "In progress", "Completed", "Repair time", "On time"]}
              rows={technicians.data.map((t) => ({
                key: t.assignee,
                cells: [<span className="font-medium text-fg">{t.assignee}</span>, t.scheduled, t.in_progress, t.completed, formatHours(t.mean_hours_to_repair), formatRate(t.on_time_rate)],
              }))}
            />
          )}
        </Card>
      </div>
    </>
  );
}

function Kpi({
  icon: Icon,
  label,
  value,
  hint,
  loading,
  tone,
  children,
}: {
  icon: LucideIcon;
  label: string;
  value: string | undefined | null | false;
  hint?: string;
  loading: boolean;
  tone?: "danger";
  children?: ReactNode;
}) {
  return (
    <Card className="px-4 py-4 sm:px-5">
      <div className="flex items-center gap-2 text-xs font-medium text-fg-muted">
        <Icon className="size-3.5 shrink-0 text-fg-subtle" aria-hidden />
        <span className="truncate">{label}</span>
        {hint && <span className="hidden font-normal text-fg-subtle sm:inline">· {hint}</span>}
      </div>
      {loading ? (
        <Skeleton className="mt-2 h-8 w-20" />
      ) : (
        <p className={cn("tabular mt-1.5 text-2xl font-semibold tracking-tight text-fg", tone === "danger" && "text-danger-text")}>{value}</p>
      )}
      <p className="mt-1 text-xs text-fg-muted">{children}</p>
    </Card>
  );
}

function Bar({ value, max }: { value: number; max: number }) {
  return (
    <span className="flex items-center gap-2">
      <span className="tabular w-6 text-right">{value}</span>
      <span className="h-1.5 w-16 overflow-hidden rounded-full bg-surface-3" aria-hidden>
        <span className="block h-full rounded-full bg-chart-1" style={{ width: `${(value / max) * 100}%` }} />
      </span>
    </span>
  );
}

function Table({ head, rows }: { head: string[]; rows: { key: string; cells: ReactNode[] }[] }) {
  return (
    <div className="relative overflow-x-auto scrollbar-thin">
      <table className="w-full text-sm">
        <thead className="border-y border-border bg-surface-2/60 text-left text-xs text-fg-muted">
          <tr>
            {head.map((h, i) => (
              <th key={h} className={cn("py-2 font-medium whitespace-nowrap", i === 0 ? "px-5" : "px-3")}>
                {h}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-border">
          {rows.map((r) => (
            <tr key={r.key} className="hover:bg-surface-2/50">
              {r.cells.map((c, i) => (
                <td key={i} className={cn("tabular py-2.5 whitespace-nowrap text-fg-muted", i === 0 ? "px-5" : "px-3")}>
                  {c}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
