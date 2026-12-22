// The maintenance case: one recommendation and the work order it led to, seen as a single
// piece of work moving through fixed steps. The services keep the two halves apart (each owns
// its data); this module puts them together for people.
//
//   detected ─► approved ─► scheduled ─► started ─► completed
//                  │            └───────────┴──────► cancelled
//                  └──► rejected

import { type WorkOrderAction, workOrderActions } from "../auth";
import type { Priority, Recommendation, WorkOrder, WorkOrderActivity } from "../api/types";
import { formatActor, formatDateTime, formatDay, formatScore, isOverdue, sensorName } from "./format";

export type Stage = "DECISION" | "TO_SCHEDULE" | "SCHEDULED" | "IN_PROGRESS" | "COMPLETED" | "REJECTED" | "CANCELLED";

export const ACTIVE_STAGES: readonly Stage[] = ["DECISION", "TO_SCHEDULE", "SCHEDULED", "IN_PROGRESS"];

export const STAGE_INFO: Record<Stage, { label: string; tone: Tone; who: string }> = {
  DECISION: { label: "Awaiting decision", tone: "warning", who: "Planner decides" },
  TO_SCHEDULE: { label: "To schedule", tone: "info", who: "Planner assigns" },
  SCHEDULED: { label: "Scheduled", tone: "info", who: "Technician starts" },
  IN_PROGRESS: { label: "In progress", tone: "progress", who: "Technician completes" },
  COMPLETED: { label: "Completed", tone: "success", who: "Done" },
  REJECTED: { label: "Rejected", tone: "neutral", who: "Closed" },
  CANCELLED: { label: "Cancelled", tone: "neutral", who: "Closed" },
};

export type Tone = "neutral" | "info" | "success" | "warning" | "danger" | "progress" | "accent";

export interface Case {
  /** The recommendation id: the case's identity from its first step to its last. */
  id: string;
  machineId: string;
  facilityId: string;
  summary: string;
  stage: Stage;
  recommendation: Recommendation | undefined;
  workOrder: WorkOrder | undefined;
  priority: Priority | undefined;
  openedAt: string;
  updatedAt: string;
  /** Approved, but the work order has not arrived yet (it is created asynchronously). */
  awaitingWorkOrder: boolean;
}

export function stageOf(recommendation: Recommendation | undefined, workOrder: WorkOrder | undefined): Stage {
  if (workOrder) {
    switch (workOrder.status) {
      case "OPEN":
        return "TO_SCHEDULE";
      case "SCHEDULED":
        return "SCHEDULED";
      case "IN_PROGRESS":
        return "IN_PROGRESS";
      case "COMPLETED":
        return "COMPLETED";
      case "CANCELLED":
        return "CANCELLED";
    }
  }
  if (recommendation?.status === "REJECTED") return "REJECTED";
  if (recommendation?.status === "APPROVED") return "TO_SCHEDULE";
  return "DECISION";
}

export function toCase(recommendation: Recommendation | undefined, workOrder: WorkOrder | undefined): Case {
  const source = workOrder ?? recommendation;
  if (!source) throw new Error("a case needs a recommendation or a work order");
  const decidedAt = recommendation?.decision?.decided_at;
  const openedAt = recommendation?.created_at ?? workOrder!.created_at;
  const updatedAt = [workOrder?.updated_at, decidedAt, openedAt].filter((t): t is string => !!t).sort().at(-1)!;
  return {
    id: workOrder?.recommendation_id ?? recommendation!.id,
    machineId: source.machine_id,
    facilityId: source.facility_id,
    summary: source.summary,
    stage: stageOf(recommendation, workOrder),
    recommendation,
    workOrder,
    priority: workOrder?.priority,
    openedAt,
    updatedAt,
    awaitingWorkOrder: recommendation?.status === "APPROVED" && !workOrder,
  };
}

/**
 * Joins recommendations and work orders into cases, one per recommendation id. An approved
 * recommendation without a work order becomes a case only while the work order can still
 * be on its way (decided within `pendingWindowMs`); older ones are simply outside the lists.
 */
export function mergeCases(
  recommendations: readonly Recommendation[],
  workOrders: readonly WorkOrder[],
  { now = Date.now(), pendingWindowMs = 5 * 60_000 } = {},
): Case[] {
  const byRecommendation = new Map(recommendations.map((r) => [r.id, r]));
  const cases = new Map<string, Case>();
  for (const w of workOrders) {
    cases.set(w.recommendation_id, toCase(byRecommendation.get(w.recommendation_id), w));
  }
  for (const r of recommendations) {
    if (cases.has(r.id)) continue;
    if (r.status === "APPROVED") {
      const decided = r.decision ? new Date(r.decision.decided_at).getTime() : 0;
      if (now - decided > pendingWindowMs) continue;
    }
    cases.set(r.id, toCase(r, undefined));
  }
  return [...cases.values()];
}

/** A short, readable title: what the model saw, without internal feature names. */
export function headlineOf(c: Case): string {
  const lead = c.recommendation?.evidence.top_contributors[0];
  if (lead) return `Anomaly led by ${sensorName(lead.feature).toLowerCase()}`;
  return c.summary.replace(/^Inspect machine [^:]+:\s*/, "").replace(/^./, (ch) => ch.toUpperCase());
}

const PRIORITY_RANK: Record<Priority, number> = { URGENT: 0, HIGH: 1, NORMAL: 2, LOW: 3 };

/** The order work should be picked up in: most urgent, then longest waiting. */
export function byUrgency(a: Case, b: Case): number {
  const pa = a.priority ? PRIORITY_RANK[a.priority] : 2;
  const pb = b.priority ? PRIORITY_RANK[b.priority] : 2;
  return pa - pb || a.openedAt.localeCompare(b.openedAt);
}

// ---------------------------------------------------------------------------------------------
// Progress: the five steps every case goes through

export type StepKey = "detected" | "approved" | "scheduled" | "started" | "completed";
export type StepState = "done" | "current" | "upcoming" | "stopped";

export interface Step {
  key: StepKey;
  label: string;
  state: StepState;
  /** When the step happened (done) or stopped. */
  at?: string;
  /** Who did it, or a short note ("Rejected", "Waiting for a planner"). */
  caption?: string;
}

const STEP_LABELS: Record<StepKey, string> = {
  detected: "Detected",
  approved: "Approved",
  scheduled: "Scheduled",
  started: "Started",
  completed: "Completed",
};

const STEP_ORDER: StepKey[] = ["detected", "approved", "scheduled", "started", "completed"];

const WAITING_FOR: Record<StepKey, string> = {
  detected: "",
  approved: "Waiting for a planner",
  scheduled: "Waiting for a planner",
  started: "Waiting for the technician",
  completed: "Work under way",
};

/**
 * Builds the five steps of a case. With the work order's history the times and people of every
 * step are exact; without it (lists) they are taken from the work order's latest state.
 */
export function progressOf(c: Case, history?: readonly WorkOrderActivity[]): Step[] {
  const rec = c.recommendation;
  const wo = c.workOrder;
  const reached = new Map<StepKey, { at?: string; caption?: string }>();

  reached.set("detected", { at: rec?.created_at ?? wo?.created_at, caption: rec ? `score ${formatScore(rec.evidence.score)}` : undefined });
  if (rec?.decision && rec.status === "APPROVED") {
    reached.set("approved", { at: rec.decision.decided_at, caption: formatActor(rec.decision.decided_by) });
  } else if (wo) {
    reached.set("approved", { at: wo.created_at, caption: formatActor(wo.approved_by) });
  }

  if (history && history.length > 0) {
    for (const a of history) {
      if (a.kind === "SCHEDULED" || a.kind === "RESCHEDULED") {
        reached.set("scheduled", { at: a.occurred_at, caption: a.assignee ? `${a.assignee} · ${formatDay(a.scheduled_for)}` : formatActor(a.actor) });
      } else if (a.kind === "STARTED") {
        reached.set("started", { at: a.occurred_at, caption: formatActor(a.actor) });
      } else if (a.kind === "COMPLETED") {
        reached.set("completed", { at: a.occurred_at, caption: formatActor(a.actor) });
      }
    }
  } else if (wo) {
    // Without the history, the work order's fields still tell which steps were reached.
    const status = wo.status;
    if (wo.scheduled_for || status === "SCHEDULED" || status === "IN_PROGRESS" || status === "COMPLETED") {
      reached.set("scheduled", {
        at: status === "SCHEDULED" ? wo.updated_at : undefined,
        caption: wo.assignee ? `${wo.assignee} · ${formatDay(wo.scheduled_for)}` : undefined,
      });
    }
    if (status === "IN_PROGRESS" || status === "COMPLETED") {
      reached.set("started", { at: status === "IN_PROGRESS" ? wo.updated_at : undefined });
    }
    if (status === "COMPLETED") reached.set("completed", { at: wo.updated_at, caption: formatActor(wo.updated_by) });
  }

  // A step is never skipped, so everything before the furthest step reached was done too, even
  // when the history does not record it (rows migrated from before the history existed).
  const furthest = Math.max(...STEP_ORDER.map((key, i) => (reached.has(key) ? i : -1)));
  for (const key of STEP_ORDER.slice(0, furthest)) {
    if (!reached.has(key)) {
      reached.set(key, key === "scheduled" && wo?.assignee ? { caption: `${wo.assignee} · ${formatDay(wo.scheduled_for)}` } : {});
    }
  }

  const stopped = c.stage === "REJECTED" || c.stage === "CANCELLED";
  const firstOpen = STEP_ORDER.find((key) => !reached.has(key));
  return STEP_ORDER.map((key) => {
    const hit = reached.get(key);
    if (hit) return { key, label: STEP_LABELS[key], state: "done", at: hit.at, caption: hit.caption };
    if (key === firstOpen) {
      if (stopped) {
        const at = c.stage === "REJECTED" ? rec?.decision?.decided_at : wo?.updated_at;
        const by = c.stage === "REJECTED" ? rec?.decision?.decided_by : wo?.updated_by;
        return { key, label: c.stage === "REJECTED" ? "Rejected" : "Cancelled", state: "stopped", at, caption: formatActor(by) };
      }
      return { key, label: STEP_LABELS[key], state: "current", caption: c.awaitingWorkOrder ? "Creating work order…" : WAITING_FOR[key] };
    }
    return { key, label: STEP_LABELS[key], state: "upcoming" };
  });
}

// ---------------------------------------------------------------------------------------------
// Timeline: everything that happened to a case, oldest first

export type TimelineKind =
  | "opened"
  | "approved"
  | "rejected"
  | "work-order"
  | "scheduled"
  | "rescheduled"
  | "started"
  | "completed"
  | "cancelled";

export interface TimelineEntry {
  id: string;
  kind: TimelineKind;
  at: string;
  title: string;
  actor: string;
  detail?: string;
  note?: string | null;
  tone: Tone;
}

export function timelineOf(c: Case, history?: readonly WorkOrderActivity[]): TimelineEntry[] {
  const entries: TimelineEntry[] = [];
  const rec = c.recommendation;
  const wo = c.workOrder;

  if (rec) {
    const e = rec.evidence;
    entries.push({
      id: `${rec.id}-opened`,
      kind: "opened",
      at: rec.created_at,
      title: "Anomaly alarm opened a recommendation",
      actor: `Anomaly model ${e.model_version}`,
      detail: `Score ${formatScore(e.score)} above threshold ${formatScore(e.threshold)}, ${e.baseline} baseline. Telemetry window ending ${formatDateTime(e.window_end)}.`,
      tone: "warning",
    });
    if (rec.decision) {
      const approved = rec.status === "APPROVED";
      entries.push({
        id: `${rec.id}-decision`,
        kind: approved ? "approved" : "rejected",
        at: rec.decision.decided_at,
        title: approved ? "Recommendation approved" : "Recommendation rejected",
        actor: formatActor(rec.decision.decided_by),
        note: rec.decision.note,
        tone: approved ? "success" : "neutral",
      });
    }
  }

  if (wo) {
    const steps: readonly WorkOrderActivity[] = history?.length
      ? history
      : [
          { work_order_id: wo.id, sequence: 0, kind: "OPENED", status: "OPEN", actor: "system:recommendation-intake", occurred_at: wo.created_at, assignee: null, scheduled_for: null, note: null },
          ...(wo.version > 0
            ? [{ work_order_id: wo.id, sequence: wo.version, kind: activityKindOf(wo), status: wo.status, actor: wo.updated_by, occurred_at: wo.updated_at, assignee: wo.assignee, scheduled_for: wo.scheduled_for, note: wo.closing_note } satisfies WorkOrderActivity]
            : []),
        ];
    for (const a of steps) entries.push(activityEntry(a, wo));
  }

  return entries.sort((a, b) => a.at.localeCompare(b.at));
}

function activityKindOf(wo: WorkOrder): WorkOrderActivity["kind"] {
  switch (wo.status) {
    case "IN_PROGRESS":
      return "STARTED";
    case "COMPLETED":
      return "COMPLETED";
    case "CANCELLED":
      return "CANCELLED";
    default:
      return "SCHEDULED";
  }
}

function activityEntry(a: WorkOrderActivity, wo: WorkOrder): TimelineEntry {
  const base = { id: `${a.work_order_id}-${a.sequence}`, at: a.occurred_at, actor: formatActor(a.actor) };
  switch (a.kind) {
    case "OPENED":
      return { ...base, kind: "work-order", title: "Work order created", detail: `Priority ${wo.priority.toLowerCase()}: ${wo.priority_basis}.`, tone: "info" };
    case "SCHEDULED":
      return { ...base, kind: "scheduled", title: `Scheduled for ${formatDay(a.scheduled_for)}`, detail: a.assignee ? `Assigned to ${a.assignee}.` : undefined, tone: "info" };
    case "RESCHEDULED":
      return { ...base, kind: "rescheduled", title: `Rescheduled to ${formatDay(a.scheduled_for)}`, detail: a.assignee ? `Assigned to ${a.assignee}.` : undefined, tone: "info" };
    case "STARTED":
      return { ...base, kind: "started", title: "Work started", tone: "progress" };
    case "COMPLETED":
      return { ...base, kind: "completed", title: "Work completed", note: a.note, tone: "success" };
    case "CANCELLED":
      return { ...base, kind: "cancelled", title: "Work order cancelled", note: a.note, tone: "neutral" };
  }
}

// ---------------------------------------------------------------------------------------------
// Next step: what has to happen now, who does it, and whether the person looking can

export interface NextStep {
  title: string;
  description: string;
  /** The role that acts next, for "waiting for …"; null when nobody has to act. */
  role: "maintenance-planner" | "technician" | "system" | null;
  tone: Tone;
}

export function nextStepOf(c: Case, now = new Date()): NextStep {
  if (c.awaitingWorkOrder) {
    return {
      title: "Creating the work order",
      description: "The approval is on its way to the maintenance service, which creates the work order and sets its priority from the machine's criticality. This usually takes a few seconds.",
      role: "system",
      tone: "info",
    };
  }
  const wo = c.workOrder;
  switch (c.stage) {
    case "DECISION":
      return {
        title: "Decision needed",
        description: "A maintenance planner reviews the evidence and approves (a work order is created) or rejects with a reason. The decision is final and recorded under their name.",
        role: "maintenance-planner",
        tone: "warning",
      };
    case "TO_SCHEDULE":
      return {
        title: "Schedule the work",
        description: "A maintenance planner assigns a technician and a day.",
        role: "maintenance-planner",
        tone: "info",
      };
    case "SCHEDULED": {
      const late = isOverdue(wo?.scheduled_for, now);
      return {
        title: late ? "Overdue: start or reschedule" : "Start the work",
        description: late
          ? `It was planned for ${formatDay(wo?.scheduled_for)} and has not started. The technician starts it, or a planner reschedules it.`
          : `${wo?.assignee ?? "The technician"} starts the job on ${formatDay(wo?.scheduled_for)}.`,
        role: "technician",
        tone: late ? "danger" : "info",
      };
    }
    case "IN_PROGRESS":
      return {
        title: "Complete the work",
        description: "The technician closes the work order with a note on what was done.",
        role: "technician",
        tone: "progress",
      };
    case "COMPLETED":
      return { title: "Work completed", description: "Nothing left to do for this case.", role: null, tone: "success" };
    case "REJECTED":
      return { title: "Closed: rejected", description: "A planner decided no work is needed. A new alarm on the machine opens a new recommendation.", role: null, tone: "neutral" };
    case "CANCELLED":
      return { title: "Closed: cancelled", description: "The work order was cancelled; see the reason below.", role: null, tone: "neutral" };
  }
}

export type CaseAction = "approve" | "reject" | WorkOrderAction;

/** What the person looking may do to the case now; mirrors the services' role rules. */
export function actionsFor(c: Case, roles: Set<string>): CaseAction[] {
  if (c.stage === "DECISION" && c.recommendation?.status === "PENDING_APPROVAL") {
    return roles.has("maintenance-planner") ? ["approve", "reject"] : [];
  }
  return c.workOrder ? workOrderActions(c.workOrder.status, roles) : [];
}
