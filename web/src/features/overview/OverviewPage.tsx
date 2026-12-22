import {
  ArrowRight,
  BadgeCheck,
  CalendarClock,
  ChevronRight,
  CircleCheck,
  Factory,
  type LucideIcon,
  Package,
  Play,
  Siren,
  ThumbsUp,
  Wrench,
} from "lucide-react";
import type { ReactNode } from "react";
import { Link, useNavigate } from "react-router-dom";
import { useAssets, useCases, useFleet, useParts, useRecommendationSummary, useWorkOrderSummary } from "../../api/queries";
import type { HealthStatus, MachineHealth, WorkOrderStatus } from "../../api/types";
import { ROLE_INFO, VIEWER_INFO, platformRoles, useSession } from "../../auth";
import { HealthBar, ScoreMeter } from "../../charts/Figures";
import { type Case, STAGE_INFO, byUrgency, headlineOf } from "../../lib/cases";
import { cn } from "../../lib/cn";
import { formatActor, formatDay, formatDuration, greeting, isOverdue } from "../../lib/format";
import { caseHref, useOpenCase } from "../../layout/navigation";
import { Card, CardBody, CardHeader } from "../../ui/Card";
import { Mono, RelativeTime, useNow } from "../../ui/Misc";
import { DOT, Pill, PriorityLabel, StatusPill } from "../../ui/Pill";
import { EmptyState, ErrorState, Skeleton } from "../../ui/States";

export function OverviewPage() {
  const { roles, displayName } = useSession();
  const mine = platformRoles(roles);
  const duties = mine.length ? mine.map((r) => `${ROLE_INFO[r].label}: ${ROLE_INFO[r].duty}`) : [`${VIEWER_INFO.label}: ${VIEWER_INFO.duty}`];
  return (
    <>
      <div className="mb-7">
        <h1 className="text-2xl font-semibold tracking-tight text-fg">
          {greeting()}, {displayName.split(" ")[0]}
        </h1>
        <p className="mt-1 text-sm text-fg-muted">
          You are signed in as {duties.join("; ")}.
        </p>
      </div>
      <Pipeline />
      <div className="mt-6 grid grid-cols-1 gap-6 xl:grid-cols-[minmax(0,1.35fr)_minmax(0,1fr)]">
        <Attention />
        <FleetHealth />
      </div>
      <RecentActivity />
    </>
  );
}

// ---------------------------------------------------------------------------------------------

interface StageTile {
  key: string;
  title: string;
  who: string;
  count: number | undefined;
  icon: LucideIcon;
  tone: keyof typeof DOT;
  href: string;
  extra?: ReactNode;
}

/** The whole flow left to right, with how much work is at each step right now. */
function Pipeline() {
  const fleet = useFleet();
  const recommendations = useRecommendationSummary();
  const workOrders = useWorkOrderSummary();
  const now = useNow();
  const r = recommendations.data;
  const w = workOrders.data;
  const oldest = r?.oldest_pending_since;
  const tiles: StageTile[] = [
    { key: "alarm", title: "Machines at risk", who: "Anomaly model raises alarms", count: fleet.data?.filter((m) => m.status === "AT_RISK").length, icon: Siren, tone: "danger", href: "/machines?status=AT_RISK" },
    {
      key: "decision",
      title: "Awaiting decision",
      who: "Planner approves or rejects",
      count: r?.by_status.PENDING_APPROVAL,
      icon: ThumbsUp,
      tone: "warning",
      href: "/maintenance",
      extra: oldest ? <>oldest {formatDuration(now - Date.parse(oldest))}</> : undefined,
    },
    { key: "schedule", title: "To schedule", who: "Planner assigns a technician", count: w?.by_status.OPEN, icon: CalendarClock, tone: "info", href: "/maintenance" },
    {
      key: "scheduled",
      title: "Scheduled",
      who: "Technician starts",
      count: w?.by_status.SCHEDULED,
      icon: Wrench,
      tone: "info",
      href: "/maintenance",
      extra: w?.overdue ? <span className="font-medium text-danger-text">{w.overdue} overdue</span> : undefined,
    },
    { key: "progress", title: "In progress", who: "Technician completes", count: w?.by_status.IN_PROGRESS, icon: Play, tone: "progress", href: "/maintenance" },
    { key: "done", title: "Completed", who: "Closed with a note", count: w?.by_status.COMPLETED, icon: CircleCheck, tone: "success", href: "/maintenance?view=list" },
  ];
  return (
    <Card>
      <CardHeader title="How maintenance flows" description="From an anomaly alarm to finished work. Each step shows how many cases are there now and who acts next." />
      <CardBody>
        <ol className="grid grid-cols-2 gap-2 sm:grid-cols-3 xl:grid-cols-6">
          {tiles.map((t, i) => (
            <li key={t.key} className="relative">
              <Link to={t.href} className="group flex h-full flex-col rounded-xl border border-border bg-surface-2/50 p-3.5 transition-colors hover:border-border-strong hover:bg-surface-2">
                <div className="flex items-center gap-2 text-xs font-medium text-fg-muted">
                  <span className="tabular text-fg-subtle">{i + 1}</span>
                  <span className={cn("size-1.5 rounded-full", DOT[t.tone])} aria-hidden />
                  <span className="truncate">{t.title}</span>
                </div>
                <div className="mt-2 flex items-end gap-2">
                  {t.count == null ? <Skeleton className="h-8 w-10" /> : <span className="text-3xl font-semibold tracking-tight text-fg">{t.count}</span>}
                  <t.icon className="mb-1.5 ml-auto size-4 text-fg-subtle transition-colors group-hover:text-fg-muted" aria-hidden />
                </div>
                <p className="mt-1 text-xs text-fg-muted">{t.who}</p>
                {t.extra && <p className="mt-0.5 text-xs text-fg-muted">{t.extra}</p>}
              </Link>
              {i < tiles.length - 1 && (
                <ChevronRight className="absolute top-1/2 -right-2.5 z-10 hidden size-4 -translate-y-1/2 rounded-full bg-surface text-fg-subtle xl:block" aria-hidden />
              )}
            </li>
          ))}
        </ol>
      </CardBody>
    </Card>
  );
}

// ---------------------------------------------------------------------------------------------

interface Task {
  id: string;
  icon: LucideIcon;
  tone: keyof typeof DOT;
  title: ReactNode;
  detail: ReactNode;
  cta: string;
  open: () => void;
}

/** The work that is waiting for the person looking, by what their roles let them do. */
function Attention() {
  const { roles, username } = useSession();
  const { activeCases, isPending, error, refetch } = useCases();
  const assets = useAssets();
  const fleet = useFleet();
  const lowStock = useParts("", true, roles.has("storekeeper"));
  const openCase = useOpenCase();
  const navigate = useNavigate();
  const now = useNow();
  const tasks: Task[] = [];
  const sorted = [...activeCases].sort(byUrgency);
  const caseTask = (c: Case, icon: LucideIcon, tone: Task["tone"], title: ReactNode, detail: ReactNode, cta: string): Task => ({
    id: c.id,
    icon,
    tone,
    title,
    detail,
    cta,
    open: () => openCase(c.id),
  });
  const machine = (id: string) => <Mono className="font-semibold">{id}</Mono>;

  if (roles.has("maintenance-planner")) {
    for (const c of sorted.filter((c) => c.stage === "DECISION")) {
      tasks.push(caseTask(c, ThumbsUp, "warning", <>Decide on {machine(c.machineId)}</>, <>{headlineOf(c)} · waiting {formatDuration(now - Date.parse(c.openedAt))}</>, "Review"));
    }
    for (const c of sorted.filter((c) => c.stage === "TO_SCHEDULE" && !c.awaitingWorkOrder)) {
      tasks.push(caseTask(c, CalendarClock, "info", <>Schedule work on {machine(c.machineId)}</>, c.priority ? <PriorityLabel priority={c.priority} /> : headlineOf(c), "Schedule"));
    }
    for (const c of sorted.filter((c) => c.stage === "SCHEDULED" && isOverdue(c.workOrder?.scheduled_for))) {
      tasks.push(caseTask(c, CalendarClock, "danger", <>Overdue on {machine(c.machineId)}</>, <>Planned {formatDay(c.workOrder?.scheduled_for)} for {c.workOrder?.assignee}, not started</>, "Reschedule"));
    }
  }
  if (roles.has("technician")) {
    const mineFirst = (c: Case) => (c.workOrder?.assignee === username ? 0 : 1);
    for (const c of sorted.filter((c) => c.stage === "IN_PROGRESS").sort((a, b) => mineFirst(a) - mineFirst(b))) {
      tasks.push(caseTask(c, Play, "progress", <>Complete work on {machine(c.machineId)}</>, <>Started · {c.workOrder?.assignee === username ? "assigned to you" : `assigned to ${c.workOrder?.assignee}`}</>, "Complete"));
    }
    for (const c of sorted.filter((c) => c.stage === "SCHEDULED").sort((a, b) => mineFirst(a) - mineFirst(b))) {
      tasks.push(caseTask(c, Wrench, isOverdue(c.workOrder?.scheduled_for) ? "danger" : "info", <>Start work on {machine(c.machineId)}</>, <>{formatDay(c.workOrder?.scheduled_for)} · {c.workOrder?.assignee === username ? "assigned to you" : `assigned to ${c.workOrder?.assignee}`}</>, "Open"));
    }
  }
  if (roles.has("asset-admin")) {
    for (const a of (assets.data ?? []).filter((a) => a.lifecycle === "DISCOVERED")) {
      tasks.push({
        id: `asset-${a.machine_id}`,
        icon: BadgeCheck,
        tone: "warning",
        title: <>Confirm machine {machine(a.machine_id)}</>,
        detail: <>Discovered <RelativeTime iso={a.registered_at} plain /> · set its criticality so its work gets the right priority</>,
        cta: "Confirm",
        open: () => navigate(`/assets?edit=${encodeURIComponent(a.machine_id)}`),
      });
    }
  }
  if (roles.has("storekeeper")) {
    for (const p of lowStock.data ?? []) {
      tasks.push({
        id: `part-${p.part_number}`,
        icon: Package,
        tone: p.available <= 0 ? "danger" : "warning",
        title: <>Reorder {machine(p.part_number)}</>,
        detail: <>{p.name} · {p.available} {p.unit} available, reorder point {p.reorder_point}</>,
        cta: "Receive",
        open: () => navigate(`/parts?low=1&part=${encodeURIComponent(p.part_number)}`),
      });
    }
  }
  if (platformRoles(roles).length === 0) {
    for (const m of (fleet.data ?? []).filter((m) => m.status === "AT_RISK")) {
      tasks.push({ id: `m-${m.machine_id}`, icon: Siren, tone: "danger", title: <>{machine(m.machine_id)} is at risk</>, detail: m.reason, cta: "View", open: () => navigate(`/machines/${encodeURIComponent(m.machine_id)}`) });
    }
  }

  const shown = tasks.slice(0, 8);
  return (
    <Card>
      <CardHeader
        title="Needs your attention"
        description="Waiting for someone with your role, most urgent first"
        actions={tasks.length > 0 && <Pill tone="warning">{tasks.length} open</Pill>}
      />
      {error ? (
        <ErrorState error={error} onRetry={() => void refetch()} />
      ) : isPending ? (
        <CardBody className="space-y-2">
          {[0, 1, 2].map((i) => (
            <Skeleton key={i} className="h-14 w-full" />
          ))}
        </CardBody>
      ) : shown.length === 0 ? (
        <EmptyState icon={CircleCheck} title="You're all caught up">
          Nothing is waiting for your role right now. New work appears here as soon as it arrives; the page refreshes by itself.
        </EmptyState>
      ) : (
        <ul className="divide-y divide-border border-t border-border">
          {shown.map((t) => (
            <li key={t.id}>
              <button type="button" onClick={t.open} className="group flex w-full items-center gap-3.5 px-5 py-3 text-left hover:bg-surface-2/60">
                <span className={cn("grid size-8 shrink-0 place-items-center rounded-lg ring-1 ring-inset", TASK_TONE[t.tone])}>
                  <t.icon className="size-4" aria-hidden />
                </span>
                <span className="min-w-0 flex-1">
                  <span className="block truncate text-sm text-fg">{t.title}</span>
                  <span className="block truncate text-xs text-fg-muted">{t.detail}</span>
                </span>
                <span className="inline-flex shrink-0 items-center gap-1 text-xs font-medium text-accent-text opacity-80 group-hover:opacity-100">
                  {t.cta} <ArrowRight className="size-3.5" aria-hidden />
                </span>
              </button>
            </li>
          ))}
          {tasks.length > shown.length && (
            <li className="px-5 py-2.5 text-xs text-fg-muted">
              and {tasks.length - shown.length} more on the{" "}
              <Link to="/maintenance" className="font-medium text-accent-text hover:underline">
                maintenance board
              </Link>
            </li>
          )}
        </ul>
      )}
    </Card>
  );
}

const TASK_TONE: Record<keyof typeof DOT, string> = {
  neutral: "bg-surface-2 text-fg-muted ring-border",
  info: "bg-info-subtle text-info-text ring-info/20",
  success: "bg-success-subtle text-success-text ring-success/25",
  warning: "bg-warning-subtle text-warning-text ring-warning/30",
  danger: "bg-danger-subtle text-danger-text ring-danger/25",
  progress: "bg-progress-subtle text-progress-text ring-progress/25",
  accent: "bg-accent-subtle text-accent-text ring-accent/25",
};

// ---------------------------------------------------------------------------------------------

const SEVERITY: Record<HealthStatus, number> = { AT_RISK: 0, WATCH: 1, UNKNOWN: 2, HEALTHY: 3 };

function concern(m: MachineHealth): number {
  return SEVERITY[m.status] * 100 - (m.score != null && m.threshold ? m.score / m.threshold : 0);
}

function FleetHealth() {
  const fleet = useFleet();
  const navigate = useNavigate();
  const machines = fleet.data ?? [];
  const counts: Record<HealthStatus, number> = { HEALTHY: 0, WATCH: 0, AT_RISK: 0, UNKNOWN: 0 };
  machines.forEach((m) => counts[m.status]++);
  const worst = [...machines].sort((a, b) => concern(a) - concern(b)).slice(0, 5);
  return (
    <Card>
      <CardHeader
        title="Fleet health"
        description={`${machines.length} machines reporting`}
        actions={
          <Link to="/machines" className="text-xs font-medium text-accent-text hover:underline">
            All machines
          </Link>
        }
      />
      {fleet.error ? (
        <ErrorState error={fleet.error} onRetry={() => void fleet.refetch()} />
      ) : fleet.isPending ? (
        <CardBody>
          <Skeleton className="h-2 w-full" />
          <Skeleton className="mt-4 h-24 w-full" />
        </CardBody>
      ) : machines.length === 0 ? (
        <EmptyState icon={Factory} title="No machine has reported yet">
          Machines appear here as soon as their telemetry arrives.
        </EmptyState>
      ) : (
        <CardBody>
          <HealthBar counts={counts} onSelect={(status) => navigate(`/machines?status=${status}`)} />
          <p className="mt-5 mb-1 text-xs font-medium text-fg-muted">Closest to trouble</p>
          <ul className="-mx-2">
            {worst.map((m) => (
              <li key={m.machine_id}>
                <Link to={`/machines/${encodeURIComponent(m.machine_id)}`} className="flex items-center gap-3 rounded-lg px-2 py-2 hover:bg-surface-2/70">
                  <Mono className="w-24 shrink-0 truncate text-[13px] font-semibold text-fg">{m.machine_id}</Mono>
                  <StatusPill value={m.status} />
                  <ScoreMeter score={m.score} threshold={m.threshold} className="ml-auto" />
                </Link>
              </li>
            ))}
          </ul>
        </CardBody>
      )}
    </Card>
  );
}

// ---------------------------------------------------------------------------------------------

interface Activity {
  id: string;
  at: string;
  caseId: string;
  machineId: string;
  text: string;
  actor: string;
  tone: keyof typeof DOT;
}

const WORK_EVENT: Record<WorkOrderStatus, string> = {
  OPEN: "Work order created",
  SCHEDULED: "Work scheduled",
  IN_PROGRESS: "Work started",
  COMPLETED: "Work completed",
  CANCELLED: "Work order cancelled",
};

/** What happened recently across all cases, newest first. */
function RecentActivity() {
  const { cases, isPending } = useCases();
  const events: Activity[] = [];
  for (const c of cases) {
    const rec = c.recommendation;
    const wo = c.workOrder;
    if (rec) {
      events.push({ id: `${c.id}-o`, at: rec.created_at, caseId: c.id, machineId: c.machineId, text: "Alarm opened a recommendation", actor: `Model ${rec.evidence.model_version}`, tone: "warning" });
      if (rec.decision) {
        events.push({ id: `${c.id}-d`, at: rec.decision.decided_at, caseId: c.id, machineId: c.machineId, text: rec.status === "APPROVED" ? "Recommendation approved" : "Recommendation rejected", actor: formatActor(rec.decision.decided_by), tone: rec.status === "APPROVED" ? "success" : "neutral" });
      }
    }
    if (wo && wo.version > 0) {
      const text = wo.status === "SCHEDULED" ? `Work scheduled for ${formatDay(wo.scheduled_for)} with ${wo.assignee}` : WORK_EVENT[wo.status];
      events.push({ id: `${c.id}-w`, at: wo.updated_at, caseId: c.id, machineId: c.machineId, text, actor: formatActor(wo.updated_by), tone: STAGE_INFO[c.stage].tone });
    } else if (wo) {
      events.push({ id: `${c.id}-w`, at: wo.created_at, caseId: c.id, machineId: c.machineId, text: `Work order created (${wo.priority.toLowerCase()} priority)`, actor: "ForgeFlow", tone: "info" });
    }
  }
  const latest = events.sort((a, b) => b.at.localeCompare(a.at)).slice(0, 10);
  return (
    <Card className="mt-6">
      <CardHeader title="Recent activity" description="The latest steps across all cases" />
      {isPending ? (
        <CardBody className="space-y-2">
          {[0, 1, 2, 3].map((i) => (
            <Skeleton key={i} className="h-9 w-full" />
          ))}
        </CardBody>
      ) : latest.length === 0 ? (
        <EmptyState icon={Siren} title="Nothing has happened yet">
          Activity appears when the anomaly model raises its first alarm.
        </EmptyState>
      ) : (
        <ol className="border-t border-border px-5 py-2">
          {latest.map((e) => (
            <li key={e.id}>
              <Link to={caseHref(e.caseId, "/")} className="flex items-center gap-3 rounded-lg py-2 text-sm hover:text-fg">
                <span className={cn("size-2 shrink-0 rounded-full", DOT[e.tone])} aria-hidden />
                <Mono className="w-24 shrink-0 truncate text-[13px] font-semibold text-fg">{e.machineId}</Mono>
                <span className="min-w-0 flex-1 truncate text-fg">{e.text}</span>
                <span className="hidden shrink-0 text-xs text-fg-muted sm:inline">{e.actor}</span>
                <RelativeTime iso={e.at} plain className="w-24 shrink-0 text-right text-xs text-fg-subtle" />
              </Link>
            </li>
          ))}
        </ol>
      )}
    </Card>
  );
}
