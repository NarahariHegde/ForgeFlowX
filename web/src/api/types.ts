// Wire types of the service APIs (snake_case, as the services send them).

export type HealthStatus = "HEALTHY" | "WATCH" | "AT_RISK" | "UNKNOWN";

export interface Contributor {
  feature: string;
  robust_z: number;
}

export interface MachineHealth {
  machine_id: string;
  facility_id: string;
  status: HealthStatus;
  source: "MODEL" | "RULES" | "NONE";
  reason: string;
  assessed_at: string | null;
  score: number | null;
  threshold: number | null;
  model_version: string | null;
  top_contributors: Contributor[];
}

export type AlertState = "normal" | "suspect" | "alarm";

/** One scored 30-minute telemetry window (GET /api/v1/machines/{id}/predictions). */
export interface ScorePoint {
  window_end: string;
  score: number;
  threshold: number;
  alert_state: AlertState;
  model_version: string | null;
  baseline: string | null;
}

export type RecommendationStatus = "PENDING_APPROVAL" | "APPROVED" | "REJECTED";

export interface Recommendation {
  id: string;
  machine_id: string;
  facility_id: string;
  status: RecommendationStatus;
  summary: string;
  evidence: {
    prediction_event_id: string;
    window_end: string;
    score: number;
    threshold: number;
    model_name: string;
    model_version: string;
    baseline: string;
    top_contributors: Contributor[];
  };
  created_at: string;
  decision: { decided_by: string; decided_at: string; note: string | null } | null;
  version: number;
}

export interface RecommendationSummary {
  by_status: Record<RecommendationStatus, number>;
  oldest_pending_since: string | null;
}

export type WorkOrderStatus = "OPEN" | "SCHEDULED" | "IN_PROGRESS" | "COMPLETED" | "CANCELLED";
export type Priority = "LOW" | "NORMAL" | "HIGH" | "URGENT";

export interface WorkOrder {
  id: string;
  recommendation_id: string;
  machine_id: string;
  facility_id: string;
  summary: string;
  priority: Priority;
  priority_basis: string;
  status: WorkOrderStatus;
  approved_by: string;
  assignee: string | null;
  scheduled_for: string | null;
  closing_note: string | null;
  created_at: string;
  updated_at: string;
  updated_by: string;
  version: number;
}

export type ActivityKind = "OPENED" | "SCHEDULED" | "RESCHEDULED" | "STARTED" | "COMPLETED" | "CANCELLED";

/** One step of a work order (GET /api/v1/work-orders/{id}/history). */
export interface WorkOrderActivity {
  work_order_id: string;
  sequence: number;
  kind: ActivityKind;
  status: WorkOrderStatus;
  actor: string;
  occurred_at: string;
  assignee: string | null;
  scheduled_for: string | null;
  note: string | null;
}

export interface WorkOrderSummary {
  by_status: Record<WorkOrderStatus, number>;
  active_by_priority: Record<Priority, number>;
  overdue: number;
}

export type Criticality = "LOW" | "MEDIUM" | "HIGH" | "CRITICAL";
export type Lifecycle = "DISCOVERED" | "ACTIVE" | "RETIRED";

export interface Asset {
  machine_id: string;
  facility_id: string;
  name: string | null;
  criticality: Criticality;
  lifecycle: Lifecycle;
  registered_at: string;
  updated_at: string;
  updated_by: string;
  version: number;
}

// ---- notification-service -------------------------------------------------------------------------

export type NotificationSeverity = "INFO" | "WARNING" | "CRITICAL";

export interface AppNotification {
  id: string;
  kind: string;
  severity: NotificationSeverity;
  title: string;
  body: string;
  machine_id: string | null;
  case_id: string | null;
  audience: string;
  recipient: string | null;
  created_at: string;
  read: boolean;
}

// ---- reliability-service --------------------------------------------------------------------------

export interface ReliabilitySummary {
  period_days: number;
  from: string;
  to: string;
  alarms: number;
  decided: number;
  approved: number;
  rejected: number;
  approval_rate: number | null;
  completed: number;
  cancelled: number;
  open_work: number;
  overdue_now: number;
  mean_hours_to_decision: number | null;
  median_hours_to_decision: number | null;
  mean_hours_to_repair: number | null;
  mean_hours_alarm_to_fixed: number | null;
  on_time_rate: number | null;
}

export interface TrendPoint {
  day: string;
  alarms: number;
  completed: number;
}

export interface MachineReliability {
  machine_id: string;
  facility_id: string;
  alarms: number;
  completed: number;
  repair_hours: number;
  mean_hours_between_alarms: number | null;
  last_alarm_at: string | null;
}

export interface TechnicianLoad {
  assignee: string;
  scheduled: number;
  in_progress: number;
  completed: number;
  mean_hours_to_repair: number | null;
  on_time_rate: number | null;
}

// ---- inventory-service ----------------------------------------------------------------------------

export interface Part {
  part_number: string;
  name: string;
  unit: string;
  location: string | null;
  on_hand: number;
  reserved: number;
  available: number;
  reorder_point: number;
  low_stock: boolean;
  created_at: string;
  updated_at: string;
  updated_by: string;
  version: number;
}

export type MovementKind = "RECEIVED" | "ADJUSTED" | "RESERVED" | "RELEASED" | "CONSUMED";

export interface StockMovement {
  id: string;
  part_number: string;
  kind: MovementKind;
  quantity: number;
  on_hand_after: number;
  reserved_after: number;
  work_order_id: string | null;
  note: string | null;
  actor: string;
  occurred_at: string;
}

export type ReservationStatus = "RESERVED" | "CONSUMED" | "RELEASED";

export interface Reservation {
  id: string;
  work_order_id: string;
  part_number: string;
  part_name: string;
  unit: string;
  quantity: number;
  status: ReservationStatus;
  reserved_by: string;
  reserved_at: string;
  closed_at: string | null;
  closed_by: string | null;
}
