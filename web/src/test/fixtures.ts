import type { Recommendation, WorkOrder, WorkOrderActivity } from "../api/types";

export function recommendation(overrides: Partial<Recommendation> = {}): Recommendation {
  return {
    id: "rec-1",
    machine_id: "press-07",
    facility_id: "plant-a",
    status: "PENDING_APPROVAL",
    summary: "Inspect machine press-07: anomaly score 3.10 above threshold 2.00",
    evidence: {
      prediction_event_id: "pred-1",
      window_end: "2026-12-20T09:30:00Z",
      score: 3.1,
      threshold: 2,
      model_name: "isolation-forest",
      model_version: "v7",
      baseline: "machine",
      top_contributors: [{ feature: "bearing_temp_c__p90", robust_z: 6.3 }],
    },
    created_at: "2026-12-20T09:31:00Z",
    decision: null,
    version: 0,
    ...overrides,
  };
}

export function approved(overrides: Partial<Recommendation> = {}): Recommendation {
  return recommendation({
    status: "APPROVED",
    decision: { decided_by: "pat.planner", decided_at: "2026-12-20T10:00:00Z", note: "Friday window" },
    version: 1,
    ...overrides,
  });
}

export function workOrder(overrides: Partial<WorkOrder> = {}): WorkOrder {
  return {
    id: "wo-1",
    recommendation_id: "rec-1",
    machine_id: "press-07",
    facility_id: "plant-a",
    summary: "Inspect machine press-07: anomaly score 3.10 above threshold 2.00",
    priority: "HIGH",
    priority_basis: "asset criticality HIGH",
    status: "OPEN",
    approved_by: "pat.planner",
    assignee: null,
    scheduled_for: null,
    closing_note: null,
    created_at: "2026-12-20T10:00:02Z",
    updated_at: "2026-12-20T10:00:02Z",
    updated_by: "system:recommendation-intake",
    version: 0,
    ...overrides,
  };
}

export function activity(kind: WorkOrderActivity["kind"], sequence: number, overrides: Partial<WorkOrderActivity> = {}): WorkOrderActivity {
  const status: Record<WorkOrderActivity["kind"], WorkOrderActivity["status"]> = {
    OPENED: "OPEN",
    SCHEDULED: "SCHEDULED",
    RESCHEDULED: "SCHEDULED",
    STARTED: "IN_PROGRESS",
    COMPLETED: "COMPLETED",
    CANCELLED: "CANCELLED",
  };
  return {
    work_order_id: "wo-1",
    sequence,
    kind,
    status: status[kind],
    actor: "pat.planner",
    occurred_at: `2026-12-2${sequence}T08:00:00Z`,
    assignee: null,
    scheduled_for: null,
    note: null,
    ...overrides,
  };
}
