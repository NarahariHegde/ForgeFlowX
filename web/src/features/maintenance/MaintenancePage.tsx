import { ChevronRight, Columns3, Inbox, List, Workflow } from "lucide-react";
import { useMemo, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { useCases, useRecommendationSummary, useWorkOrderSummary } from "../../api/queries";
import { useSession } from "../../auth";
import { ScoreMeter } from "../../charts/Figures";
import { type Case, STAGE_INFO, type Stage, byUrgency, headlineOf, progressOf } from "../../lib/cases";
import { cn } from "../../lib/cn";
import { formatDay, formatDuration, isOverdue } from "../../lib/format";
import { useOpenCase } from "../../layout/navigation";
import { Card, PageHeader } from "../../ui/Card";
import { SearchInput, Segmented, Switch } from "../../ui/Form";
import { Avatar, Mono, RelativeTime, useNow } from "../../ui/Misc";
import { DOT, Pill, PriorityLabel } from "../../ui/Pill";
import { ProgressBar } from "../../ui/Progress";
import { EmptyState, ErrorState, Skeleton } from "../../ui/States";

type Column = { key: string; stages: Stage[]; title: string; who: string; total?: number; empty: string; tone: keyof typeof DOT; note?: string };

function matches(c: Case, text: string): boolean {
  const q = text.trim().toLowerCase();
  if (!q) return true;
  return [c.machineId, c.facilityId, c.summary, c.workOrder?.assignee ?? "", STAGE_INFO[c.stage].label].join(" ").toLowerCase().includes(q);
}

/** Every maintenance case as a board: left to right is the order work moves in. */
export function MaintenancePage() {
  const [params, setParams] = useSearchParams();
  const view = params.get("view") === "list" ? "list" : "board";
  const [text, setText] = useState("");
  const [mine, setMine] = useState(false);
  const [showClosed, setShowClosed] = useState(false);
  const { roles, username } = useSession();
  const { cases, isPending, error, refetch } = useCases({ includeClosed: showClosed });
  const recommendations = useRecommendationSummary().data;
  const workOrders = useWorkOrderSummary().data;
  const handsOn = roles.has("technician") || roles.has("maintenance-planner");

  const visible = useMemo(
    () => cases.filter((c) => matches(c, text) && (!mine || c.workOrder?.assignee === username)).sort(byUrgency),
    [cases, text, mine, username],
  );

  const columns: Column[] = [
    { key: "decision", stages: ["DECISION"], title: "Awaiting decision", who: "Planner approves or rejects", total: recommendations?.by_status.PENDING_APPROVAL, tone: "warning", empty: "No recommendations waiting. They appear when the anomaly model raises an alarm on a machine." },
    { key: "schedule", stages: ["TO_SCHEDULE"], title: "To schedule", who: "Planner assigns a technician", total: workOrders?.by_status.OPEN, tone: "info", empty: "Approved work waits here until a planner schedules it." },
    { key: "scheduled", stages: ["SCHEDULED"], title: "Scheduled", who: "Technician starts", total: workOrders?.by_status.SCHEDULED, tone: "info", empty: "Planned jobs wait here until the technician starts them.", note: workOrders?.overdue ? `${workOrders.overdue} overdue` : undefined },
    { key: "progress", stages: ["IN_PROGRESS"], title: "In progress", who: "Technician completes", total: workOrders?.by_status.IN_PROGRESS, tone: "progress", empty: "Nothing is being worked on right now." },
    { key: "done", stages: ["COMPLETED"], title: "Completed", who: "Most recent first", total: workOrders?.by_status.COMPLETED, tone: "success", empty: "Finished work appears here." },
    ...(showClosed
      ? [{ key: "closed", stages: ["REJECTED", "CANCELLED"] as Stage[], title: "Closed without work", who: "Rejected or cancelled", total: (recommendations?.by_status.REJECTED ?? 0) + (workOrders?.by_status.CANCELLED ?? 0), tone: "neutral" as const, empty: "Nothing was rejected or cancelled." }]
      : []),
  ];

  function setView(next: "board" | "list") {
    const p = new URLSearchParams(params);
    if (next === "list") p.set("view", "list");
    else p.delete("view");
    setParams(p, { replace: true });
  }

  return (
    <>
      <PageHeader
        title="Maintenance"
        description="Every case starts as a recommendation from the anomaly model. A planner decides; approved work becomes a work order that is scheduled and carried out. Open a card to see its full history and the next step."
        actions={
          <Segmented
            label="View"
            value={view}
            onChange={setView}
            options={[
              { value: "board", label: <><Columns3 className="size-3.5" aria-hidden /> Board</> },
              { value: "list", label: <><List className="size-3.5" aria-hidden /> List</> },
            ]}
          />
        }
      />

      <div className="mb-5 flex flex-wrap items-center gap-x-5 gap-y-3">
        <SearchInput value={text} onChange={(e) => setText(e.target.value)} placeholder="Filter by machine, technician, text…" className="w-full sm:w-80" aria-label="Filter cases" />
        {handsOn && <Switch checked={mine} onChange={setMine} label="Assigned to me" />}
        <Switch checked={showClosed} onChange={setShowClosed} label="Show rejected and cancelled" />
      </div>

      {error ? (
        <Card>
          <ErrorState error={error} onRetry={() => void refetch()} />
        </Card>
      ) : view === "board" ? (
        <Board columns={columns} cases={visible} loading={isPending} />
      ) : (
        <CaseTable cases={visible} loading={isPending} />
      )}
    </>
  );
}

function Board({ columns, cases, loading }: { columns: Column[]; cases: Case[]; loading: boolean }) {
  return (
    <div className="-mx-4 overflow-x-auto px-4 pb-4 scrollbar-thin sm:-mx-6 sm:px-6 lg:-mx-8 lg:px-8">
      <div className="grid min-w-max auto-cols-[minmax(264px,1fr)] grid-flow-col gap-4 xl:min-w-0 xl:auto-cols-[minmax(0,1fr)] xl:gap-3">
        {columns.map((column, i) => {
          const items = cases.filter((c) => column.stages.includes(c.stage));
          return (
            <section key={column.key} aria-labelledby={`col-${column.key}`} className="flex min-w-0 flex-col rounded-2xl bg-surface-2/70 p-2 ring-1 ring-border/60">
              <header className="px-2 pt-1.5 pb-3">
                <div className="flex items-center gap-2">
                  <span className="tabular text-[11px] font-semibold text-fg-subtle">{i + 1}</span>
                  <span className={cn("size-2 rounded-full", DOT[column.tone])} aria-hidden />
                  <h2 id={`col-${column.key}`} className="truncate text-[13px] font-semibold text-fg">
                    {column.title}
                  </h2>
                  <span className="tabular ml-auto rounded-full bg-surface px-2 py-0.5 text-xs font-medium text-fg-muted ring-1 ring-border">
                    {column.total != null && column.total > items.length ? `${items.length} of ${column.total}` : items.length}
                  </span>
                </div>
                <p className="mt-1 flex items-center gap-1.5 pl-[22px] text-xs text-fg-muted">
                  {column.who}
                  {column.note && <span className="font-medium text-danger-text">· {column.note}</span>}
                </p>
              </header>
              <div className="flex flex-1 flex-col gap-2">
                {loading ? (
                  <>
                    <Skeleton className="h-28 w-full rounded-xl" />
                    <Skeleton className="h-28 w-full rounded-xl" />
                  </>
                ) : items.length === 0 ? (
                  <p className="rounded-xl border border-dashed border-border-strong/70 px-3 py-6 text-center text-xs leading-relaxed text-fg-subtle">{column.empty}</p>
                ) : (
                  items.map((c) => <CaseCard key={c.id} c={c} />)
                )}
              </div>
            </section>
          );
        })}
      </div>
    </div>
  );
}

function CaseCard({ c }: { c: Case }) {
  const openCase = useOpenCase();
  const now = useNow();
  const wo = c.workOrder;
  const overdue = wo?.status === "SCHEDULED" && isOverdue(wo.scheduled_for);
  return (
    <button
      type="button"
      onClick={() => openCase(c.id)}
      className={cn(
        "group w-full rounded-xl border border-border bg-surface p-3.5 text-left shadow-xs transition-[box-shadow,border-color] hover:border-border-strong hover:shadow-card",
        overdue && "border-danger/40",
      )}
    >
      <div className="flex items-center justify-between gap-2">
        <Mono className="truncate text-[13px] font-semibold text-fg">{c.machineId}</Mono>
        {c.priority ? <PriorityLabel priority={c.priority} /> : <span className="truncate text-xs text-fg-subtle">{c.facilityId}</span>}
      </div>
      <p className="mt-1 line-clamp-2 text-[13px] leading-snug text-fg-muted">{headlineOf(c)}</p>

      {c.stage === "DECISION" && c.recommendation && (
        <ScoreMeter score={c.recommendation.evidence.score} threshold={c.recommendation.evidence.threshold} className="mt-3" />
      )}
      <ProgressBar steps={progressOf(c)} className="mt-3" />

      <div className="mt-3 flex items-center justify-between gap-2 text-xs text-fg-muted">
        {c.awaitingWorkOrder ? (
          <Pill tone="info" dot pulse>
            Creating work order
          </Pill>
        ) : c.stage === "DECISION" ? (
          <span>Waiting {formatDuration(now - Date.parse(c.openedAt))}</span>
        ) : wo?.assignee ? (
          <span className="flex min-w-0 items-center gap-1.5">
            <Avatar name={wo.assignee} size="sm" />
            <span className="truncate">{wo.assignee}</span>
          </span>
        ) : (
          <span className="text-fg-subtle">{wo ? "Not assigned" : c.facilityId}</span>
        )}
        {/* Planned work shows its day; everything else when it last moved. */}
        {wo?.status === "SCHEDULED" && wo.scheduled_for ? (
          <span className={cn("shrink-0", overdue ? "font-medium text-danger-text" : "text-fg-muted")}>{overdue ? `Overdue · ${formatDay(wo.scheduled_for)}` : formatDay(wo.scheduled_for)}</span>
        ) : (
          <RelativeTime iso={c.updatedAt} plain className="shrink-0 text-fg-subtle" />
        )}
      </div>
    </button>
  );
}

function CaseTable({ cases, loading }: { cases: Case[]; loading: boolean }) {
  const openCase = useOpenCase();
  if (loading) {
    return (
      <Card className="space-y-3 p-5">
        {Array.from({ length: 6 }, (_, i) => (
          <Skeleton key={i} className="h-10 w-full" />
        ))}
      </Card>
    );
  }
  if (cases.length === 0) {
    return (
      <Card>
        <EmptyState icon={Inbox} title="No cases match">
          Cases start when the anomaly model raises an alarm. Change the filter, or show rejected and cancelled cases.
        </EmptyState>
      </Card>
    );
  }
  const order: Stage[] = ["DECISION", "TO_SCHEDULE", "SCHEDULED", "IN_PROGRESS", "COMPLETED", "REJECTED", "CANCELLED"];
  const sorted = [...cases].sort((a, b) => order.indexOf(a.stage) - order.indexOf(b.stage) || byUrgency(a, b));
  return (
    <Card className="overflow-hidden">
      <div className="relative overflow-x-auto scrollbar-thin">
        <table className="w-full min-w-[860px] text-left text-sm">
          <thead className="border-b border-border bg-surface-2/60 text-xs text-fg-muted">
            <tr>
              <th className="px-4 py-2.5 font-medium">Machine</th>
              <th className="px-4 py-2.5 font-medium">Case</th>
              <th className="px-4 py-2.5 font-medium">Stage</th>
              <th className="w-36 px-4 py-2.5 font-medium">Progress</th>
              <th className="px-4 py-2.5 font-medium">Priority</th>
              <th className="px-4 py-2.5 font-medium">Technician</th>
              <th className="px-4 py-2.5 text-right font-medium">Updated</th>
              <th className="w-8" />
            </tr>
          </thead>
          <tbody className="divide-y divide-border">
            {sorted.map((c) => {
              const wo = c.workOrder;
              const overdue = wo?.status === "SCHEDULED" && isOverdue(wo.scheduled_for);
              return (
                <tr key={c.id} onClick={() => openCase(c.id)} className="group cursor-pointer hover:bg-surface-2/60">
                  <td className="px-4 py-3">
                    <button
                      type="button"
                      onClick={(e) => {
                        e.stopPropagation(); // the row opens the case too
                        openCase(c.id);
                      }}
                      className="text-left"
                    >
                      <Mono className="font-semibold text-fg">{c.machineId}</Mono>
                      <span className="block text-xs text-fg-subtle">{c.facilityId}</span>
                    </button>
                  </td>
                  <td className="max-w-xs px-4 py-3 text-fg-muted">
                    <span className="line-clamp-1">{headlineOf(c)}</span>
                  </td>
                  <td className="px-4 py-3">
                    <Pill tone={STAGE_INFO[c.stage].tone} dot>
                      {c.awaitingWorkOrder ? "Creating work order" : STAGE_INFO[c.stage].label}
                    </Pill>
                  </td>
                  <td className="px-4 py-3">
                    <ProgressBar steps={progressOf(c)} />
                  </td>
                  <td className="px-4 py-3">{c.priority ? <PriorityLabel priority={c.priority} /> : <span className="text-xs text-fg-subtle">–</span>}</td>
                  <td className="px-4 py-3 text-xs text-fg-muted">
                    {wo?.assignee ?? <span className="text-fg-subtle">–</span>}
                    {wo?.scheduled_for && <span className={cn("block", overdue && "font-medium text-danger-text")}>{overdue ? "Overdue · " : ""}{formatDay(wo.scheduled_for)}</span>}
                  </td>
                  <td className="px-4 py-3 text-right text-xs text-fg-muted">
                    <RelativeTime iso={c.updatedAt} plain />
                  </td>
                  <td className="pr-3">
                    <ChevronRight className="size-4 text-fg-subtle opacity-0 transition-opacity group-hover:opacity-100" aria-hidden />
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      <p className="flex items-center gap-2 border-t border-border px-4 py-2.5 text-xs text-fg-subtle">
        <Workflow className="size-3.5" aria-hidden /> Ordered by stage, then priority, then how long the case has been open.
      </p>
    </Card>
  );
}
