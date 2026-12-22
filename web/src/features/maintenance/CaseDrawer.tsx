import { ArrowUpRight, CircleQuestionMark, Clock, Link2, LoaderCircle, UserRound } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router-dom";
import { useCase } from "../../api/queries";
import { ROLE_INFO, useSession } from "../../auth";
import { ContributorBars, ScoreMeter } from "../../charts/Figures";
import { type Case, type CaseAction, STAGE_INFO, actionsFor, headlineOf, nextStepOf, progressOf, timelineOf } from "../../lib/cases";
import { cn } from "../../lib/cn";
import { formatActor, formatDateTime, formatDay, formatScore, isOverdue } from "../../lib/format";
import { Button } from "../../ui/Button";
import { Card, CardBody, CardHeader, Fact } from "../../ui/Card";
import { Sheet } from "../../ui/Dialog";
import { Mono, RelativeTime } from "../../ui/Misc";
import { Pill, PriorityLabel } from "../../ui/Pill";
import { Stepper, Timeline } from "../../ui/Progress";
import { EmptyState, ErrorState, Skeleton } from "../../ui/States";
import { useToast } from "../../ui/Toast";
import { ActionButton, CaseActionDialog } from "./CaseActions";
import { CaseParts } from "./CaseParts";

/** One case, everything about it, over whatever page it was opened from. */
export function CaseDrawer({ caseId, onClose }: { caseId: string; onClose: () => void }) {
  const result = useCase(caseId);
  const c = result.data;
  const toast = useToast();

  return (
    <Sheet
      onClose={onClose}
      title={
        c ? (
          <span className="flex items-center gap-2">
            Case for <Mono>{c.machineId}</Mono>
          </span>
        ) : (
          "Maintenance case"
        )
      }
      description={c ? headlineOf(c) : undefined}
      headerExtra={
        c && (
          <div className="mt-3 flex flex-wrap items-center gap-2">
            <Pill tone={STAGE_INFO[c.stage].tone} dot pulse={c.stage !== "COMPLETED" && c.stage !== "REJECTED" && c.stage !== "CANCELLED"}>
              {c.awaitingWorkOrder ? "Creating work order" : STAGE_INFO[c.stage].label}
            </Pill>
            {c.priority && <PriorityLabel priority={c.priority} className="ml-1" />}
            <span className="text-xs text-fg-muted">· {c.facilityId}</span>
            <div className="ml-auto flex items-center gap-1">
              <Button
                variant="ghost"
                size="xs"
                onClick={() => {
                  void navigator.clipboard?.writeText(window.location.href);
                  toast({ tone: "info", title: "Link copied", description: "Anyone with access can open this case with it." });
                }}
              >
                <Link2 /> Copy link
              </Button>
              <Link
                to={`/machines/${encodeURIComponent(c.machineId)}`}
                onClick={onClose}
                className="inline-flex h-7 items-center gap-1 rounded-md px-2 text-xs font-medium text-accent-text hover:bg-accent-subtle"
              >
                Machine <ArrowUpRight className="size-3.5" aria-hidden />
              </Link>
            </div>
          </div>
        )
      }
    >
      {result.isPending ? (
        <div className="space-y-4 p-6">
          <Skeleton className="h-24 w-full" />
          <Skeleton className="h-32 w-full" />
          <Skeleton className="h-48 w-full" />
        </div>
      ) : result.notFound ? (
        <EmptyState icon={CircleQuestionMark} title="This case does not exist" className="py-20">
          The link may be mistyped, or the case belongs to another environment.
        </EmptyState>
      ) : result.error || !c ? (
        <ErrorState error={result.error} onRetry={() => void result.refetch()} className="py-20" />
      ) : (
        <CaseBody c={c} history={result.history} />
      )}
    </Sheet>
  );
}

function CaseBody({ c, history }: { c: Case; history: Parameters<typeof progressOf>[1] }) {
  const { roles } = useSession();
  const [action, setAction] = useState<CaseAction | null>(null);
  const steps = progressOf(c, history);
  const next = nextStepOf(c);
  const actions = actionsFor(c, roles);
  const rec = c.recommendation;
  const wo = c.workOrder;
  const primary = actions.filter((a) => a !== "cancel" && a !== "reject");
  const secondary = actions.filter((a) => a === "cancel" || a === "reject");

  return (
    <div className="space-y-5 p-6">
      <Card className="px-4 pt-5 pb-4">
        <Stepper steps={steps} />
      </Card>

      <NextStepPanel c={c} next={next}>
        {actions.length > 0 && (
          <div className="flex flex-wrap items-center gap-2">
            {primary.map((a) => (
              <ActionButton key={a} action={a} c={c} onClick={() => setAction(a)} />
            ))}
            <div className="flex-1" />
            {secondary.map((a) => (
              <ActionButton key={a} action={a} c={c} onClick={() => setAction(a)} />
            ))}
          </div>
        )}
      </NextStepPanel>

      <div className="grid gap-5 md:grid-cols-2">
        {rec && (
          <Card>
            <CardHeader title="Why it was raised" description={`Anomaly model ${rec.evidence.model_version} · ${rec.evidence.baseline} baseline`} />
            <CardBody className="space-y-5">
              <div>
                <p className="mb-2 text-xs text-fg-muted">Score against the alarm threshold</p>
                <ScoreMeter score={rec.evidence.score} threshold={rec.evidence.threshold} />
              </div>
              <div>
                <p className="mb-3 text-xs text-fg-muted">What stood out (spreads away from normal)</p>
                <ContributorBars contributors={rec.evidence.top_contributors} />
              </div>
              {rec.evidence.baseline !== "machine" && (
                <p className="text-xs text-fg-muted">
                  This machine does not have its own baseline yet, so it was compared with the fleet. That is less precise.
                </p>
              )}
            </CardBody>
          </Card>
        )}

        <Card>
          <CardHeader title="Work order" description={wo ? `Opened ${formatDateTime(wo.created_at)}` : "Created when the recommendation is approved"} />
          <CardBody>
            {wo ? (
              <dl className="grid grid-cols-2 gap-x-4 gap-y-4">
                <Fact label="Priority">
                  <PriorityLabel priority={wo.priority} />
                </Fact>
                <Fact label="Status">{STAGE_INFO[c.stage].label}</Fact>
                <Fact label="Technician">
                  {wo.assignee ? (
                    <span className="inline-flex items-center gap-1.5">
                      <UserRound className="size-3.5 text-fg-subtle" aria-hidden />
                      {wo.assignee}
                    </span>
                  ) : (
                    <span className="text-fg-subtle">Not assigned</span>
                  )}
                </Fact>
                <Fact label="Planned day">
                  {wo.scheduled_for ? (
                    <span className={cn(wo.status === "SCHEDULED" && isOverdue(wo.scheduled_for) && "font-medium text-danger-text")}>
                      {formatDay(wo.scheduled_for)}
                      {wo.status === "SCHEDULED" && isOverdue(wo.scheduled_for) && " · overdue"}
                    </span>
                  ) : (
                    <span className="text-fg-subtle">Not planned</span>
                  )}
                </Fact>
                <Fact label="Why this priority" className="col-span-2">
                  <span className="whitespace-normal text-fg-muted">{wo.priority_basis}</span>
                </Fact>
                <Fact label="Approved by">{formatActor(wo.approved_by)}</Fact>
                <Fact label="Last change">
                  <RelativeTime iso={wo.updated_at} /> <span className="text-fg-muted">by {formatActor(wo.updated_by)}</span>
                </Fact>
              </dl>
            ) : c.awaitingWorkOrder ? (
              <div className="flex items-center gap-3 rounded-lg bg-info-subtle/60 px-3.5 py-3 text-sm text-info-text">
                <LoaderCircle className="size-4 animate-spin" aria-hidden />
                Creating the work order…
              </div>
            ) : (
              <p className="text-sm text-fg-muted">
                {c.stage === "REJECTED" ? "No work order: the recommendation was rejected." : "No work order yet. It is created when a planner approves."}
              </p>
            )}
          </CardBody>
        </Card>
      </div>

      {wo && <CaseParts workOrder={wo} />}

      <Card>
        <CardHeader title="Activity" description="Everything that happened to this case, with who did it" />
        <CardBody>
          <Timeline entries={timelineOf(c, history)} next={next} />
        </CardBody>
      </Card>

      <p className="text-[11px] text-fg-subtle">
        Recommendation <Mono>{c.id}</Mono>
        {wo && (
          <>
            {" "}
            · Work order <Mono>{wo.id}</Mono>
          </>
        )}
        {rec && <> · Score {formatScore(rec.evidence.score)}</>}
      </p>

      {action && <CaseActionDialog action={action} c={c} onClose={() => setAction(null)} />}
    </div>
  );
}

const PANEL_TONE = {
  neutral: "border-border bg-surface",
  info: "border-info/25 bg-info-subtle/50",
  success: "border-success/25 bg-success-subtle/60",
  warning: "border-warning/35 bg-warning-subtle/60",
  danger: "border-danger/30 bg-danger-subtle/60",
  progress: "border-progress/25 bg-progress-subtle/60",
  accent: "border-accent/25 bg-accent-subtle/60",
} as const;

/** What has to happen now and who does it; the actions when the person looking may take them. */
function NextStepPanel({ c, next, children }: { c: Case; next: ReturnType<typeof nextStepOf>; children: React.ReactNode }) {
  const { roles } = useSession();
  const mayAct = actionsFor(c, roles).length > 0;
  const waitingFor = next.role === "maintenance-planner" || next.role === "technician" ? ROLE_INFO[next.role].label.toLowerCase() : null;
  return (
    <section className={cn("rounded-xl border p-4", PANEL_TONE[next.tone])} aria-label="Next step">
      <div className="flex items-start gap-3">
        <span className="mt-0.5 grid size-8 shrink-0 place-items-center rounded-lg bg-surface text-fg-muted shadow-xs ring-1 ring-border">
          {next.role === "system" ? <LoaderCircle className="size-4 animate-spin" aria-hidden /> : <Clock className="size-4" aria-hidden />}
        </span>
        <div className="min-w-0 flex-1">
          <p className="text-[11px] font-semibold tracking-wide text-fg-muted uppercase">{next.role ? "Next step" : "Status"}</p>
          <p className="mt-0.5 text-sm font-semibold text-fg">{next.title}</p>
          <p className="mt-1 text-sm text-fg-muted">{next.description}</p>
          {waitingFor && !mayAct && (
            <p className="mt-2 text-xs text-fg-muted">
              Waiting for a {waitingFor}. Your role can follow this case but not take this step.
            </p>
          )}
          {mayAct && <div className="mt-3.5">{children}</div>}
        </div>
      </div>
    </section>
  );
}
