import type {
  AppNotification,
  Asset,
  Criticality,
  Lifecycle,
  MachineHealth,
  MachineReliability,
  Part,
  Recommendation,
  RecommendationStatus,
  RecommendationSummary,
  ReliabilitySummary,
  Reservation,
  ScorePoint,
  StockMovement,
  TechnicianLoad,
  TrendPoint,
  WorkOrder,
  WorkOrderActivity,
  WorkOrderStatus,
  WorkOrderSummary,
} from "./types";

/** An error answer from a service; the message is the RFC 9457 problem detail when there is one. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    detail: string,
  ) {
    super(detail);
    this.name = "ApiError";
  }
}

const FALLBACK: Record<number, string> = {
  401: "Your session has expired. Sign in again.",
  403: "Your role does not allow this action.",
  404: "Not found.",
  409: "This was changed in the meantime. Reload and try again.",
  429: "Too many requests. Wait a moment and try again.",
  502: "A service is not reachable right now. Try again in a moment.",
  503: "A service is not available right now. Try again in a moment.",
  504: "A service took too long to answer. Try again in a moment.",
};

export async function toApiError(response: Response): Promise<ApiError> {
  let detail: string | undefined;
  try {
    const body: unknown = await response.json();
    if (body && typeof body === "object" && "detail" in body && typeof body.detail === "string") {
      detail = body.detail;
    }
  } catch {
    // not JSON: fall through to the generic text
  }
  return new ApiError(response.status, detail ?? FALLBACK[response.status] ?? `Request failed (HTTP ${response.status}).`);
}

export function isApiError(error: unknown, status?: number): error is ApiError {
  return error instanceof ApiError && (status === undefined || error.status === status);
}

type Params = Record<string, string | number | readonly string[] | null | undefined>;

/** Builds a query string, leaving out empty values; lists are sent comma-separated. */
export function query(params: Params): string {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value == null || value === "") continue;
    if (Array.isArray(value)) {
      if (value.length > 0) search.set(key, value.join(","));
    } else {
      search.set(key, String(value));
    }
  }
  const text = search.toString();
  return text ? `?${text}` : "";
}

export interface WorkOrderQuery {
  status?: readonly WorkOrderStatus[];
  machineId?: string;
  recommendationId?: string;
  sort?: "PRIORITY" | "RECENT";
  limit?: number;
}

export interface RecommendationQuery {
  status?: RecommendationStatus;
  machineId?: string;
  limit?: number;
}

/** All calls go to the page's own origin; the edge gateway routes them to the owning service. */
export class Api {
  constructor(private readonly accessToken: () => string | undefined) {}

  private async request<T>(path: string, init?: { method?: string; body?: unknown; signal?: AbortSignal }): Promise<T> {
    const response = await this.send(path, init);
    return (await response.json()) as T;
  }

  /** For answers without a body (204). */
  private async command(path: string, method = "POST", body?: unknown): Promise<void> {
    await this.send(path, { method, body });
  }

  private async send(path: string, init?: { method?: string; body?: unknown; signal?: AbortSignal }): Promise<Response> {
    const token = this.accessToken();
    const response = await fetch(path, {
      method: init?.method ?? "GET",
      headers: {
        accept: "application/json",
        ...(token ? { authorization: `Bearer ${token}` } : {}),
        ...(init?.body !== undefined ? { "content-type": "application/json" } : {}),
      },
      body: init?.body !== undefined ? JSON.stringify(init.body) : undefined,
      signal: init?.signal,
    });
    if (!response.ok) {
      throw await toApiError(response);
    }
    return response;
  }

  // machine-health-service
  fleet = (signal?: AbortSignal) => this.request<MachineHealth[]>("/api/v1/machines", { signal });

  scores = (machineId: string, limit: number, signal?: AbortSignal) =>
    this.request<ScorePoint[]>(`/api/v1/machines/${encodeURIComponent(machineId)}/predictions${query({ limit })}`, { signal });

  recommendations = (q: RecommendationQuery = {}, signal?: AbortSignal) =>
    this.request<Recommendation[]>(
      `/api/v1/recommendations${query({ status: q.status, machine_id: q.machineId, limit: q.limit ?? 200 })}`,
      { signal },
    );

  recommendation = (id: string, signal?: AbortSignal) =>
    this.request<Recommendation>(`/api/v1/recommendations/${encodeURIComponent(id)}`, { signal });

  recommendationSummary = (signal?: AbortSignal) =>
    this.request<RecommendationSummary>("/api/v1/recommendations/summary", { signal });

  decide = (id: string, decision: "approve" | "reject", note: string) =>
    this.request<Recommendation>(`/api/v1/recommendations/${encodeURIComponent(id)}/${decision}`, {
      method: "POST",
      body: { note: note.trim() || null },
    });

  // maintenance-service
  workOrders = (q: WorkOrderQuery = {}, signal?: AbortSignal) =>
    this.request<WorkOrder[]>(
      `/api/v1/work-orders${query({
        status: q.status,
        machine_id: q.machineId,
        recommendation_id: q.recommendationId,
        sort: q.sort,
        limit: q.limit ?? 200,
      })}`,
      { signal },
    );

  workOrderHistory = (id: string, signal?: AbortSignal) =>
    this.request<WorkOrderActivity[]>(`/api/v1/work-orders/${encodeURIComponent(id)}/history`, { signal });

  workOrderSummary = (signal?: AbortSignal) => this.request<WorkOrderSummary>("/api/v1/work-orders/summary", { signal });

  schedule = (id: string, assignee: string, scheduledFor: string) =>
    this.request<WorkOrder>(`/api/v1/work-orders/${encodeURIComponent(id)}/schedule`, {
      method: "POST",
      body: { assignee: assignee.trim(), scheduled_for: scheduledFor },
    });

  start = (id: string) => this.request<WorkOrder>(`/api/v1/work-orders/${encodeURIComponent(id)}/start`, { method: "POST" });

  close = (id: string, how: "complete" | "cancel", note: string) =>
    this.request<WorkOrder>(`/api/v1/work-orders/${encodeURIComponent(id)}/${how}`, {
      method: "POST",
      body: { note: note.trim() },
    });

  // asset-registry-service
  assets = (signal?: AbortSignal) => this.request<Asset[]>("/api/v1/assets?limit=200", { signal });

  updateAsset = (
    asset: Asset,
    change: { facility_id: string; name: string | null; criticality: Criticality; lifecycle: Lifecycle },
  ) =>
    this.request<Asset>(`/api/v1/assets/${encodeURIComponent(asset.machine_id)}`, {
      method: "PUT",
      body: { ...change, version: asset.version },
    });

  // notification-service
  notifications = (unreadOnly: boolean, limit = 50, signal?: AbortSignal) =>
    this.request<AppNotification[]>(`/api/v1/notifications${query({ unread_only: unreadOnly ? "true" : null, limit })}`, { signal });

  unreadCount = (signal?: AbortSignal) => this.request<{ count: number }>("/api/v1/notifications/unread-count", { signal });

  markRead = (id: string) => this.command(`/api/v1/notifications/${encodeURIComponent(id)}/read`);

  markAllRead = () => this.command("/api/v1/notifications/read-all");

  // reliability-service
  reliabilitySummary = (days: number, signal?: AbortSignal) =>
    this.request<ReliabilitySummary>(`/api/v1/reliability/summary${query({ days })}`, { signal });

  reliabilityTrend = (days: number, signal?: AbortSignal) =>
    this.request<TrendPoint[]>(`/api/v1/reliability/trend${query({ days })}`, { signal });

  reliabilityMachines = (days: number, signal?: AbortSignal) =>
    this.request<MachineReliability[]>(`/api/v1/reliability/machines${query({ days, limit: 50 })}`, { signal });

  reliabilityTechnicians = (days: number, signal?: AbortSignal) =>
    this.request<TechnicianLoad[]>(`/api/v1/reliability/technicians${query({ days })}`, { signal });

  // inventory-service
  parts = (q: { text?: string; lowStock?: boolean } = {}, signal?: AbortSignal) =>
    this.request<Part[]>(`/api/v1/parts${query({ q: q.text?.trim(), low_stock: q.lowStock ? "true" : null, limit: 500 })}`, { signal });

  partMovements = (partNumber: string, signal?: AbortSignal) =>
    this.request<StockMovement[]>(`/api/v1/parts/${encodeURIComponent(partNumber)}/movements${query({ limit: 50 })}`, { signal });

  createPart = (part: { part_number: string; name: string; unit: string; location: string | null; reorder_point: number; on_hand: number }) =>
    this.request<Part>("/api/v1/parts", { method: "POST", body: part });

  updatePart = (part: Part, change: { name: string; unit: string; location: string | null; reorder_point: number }) =>
    this.request<Part>(`/api/v1/parts/${encodeURIComponent(part.part_number)}`, { method: "PUT", body: { ...change, version: part.version } });

  receive = (partNumber: string, quantity: number, note: string) =>
    this.request<Part>(`/api/v1/parts/${encodeURIComponent(partNumber)}/receipts`, {
      method: "POST",
      body: { quantity, note: note.trim() || null },
    });

  adjust = (partNumber: string, countedOnHand: number, note: string) =>
    this.request<Part>(`/api/v1/parts/${encodeURIComponent(partNumber)}/adjustments`, {
      method: "POST",
      body: { counted_on_hand: countedOnHand, note: note.trim() },
    });

  reservations = (workOrderId: string, signal?: AbortSignal) =>
    this.request<Reservation[]>(`/api/v1/reservations${query({ work_order_id: workOrderId })}`, { signal });

  reserve = (workOrderId: string, partNumber: string, quantity: number) =>
    this.request<Reservation>("/api/v1/reservations", {
      method: "POST",
      body: { work_order_id: workOrderId, part_number: partNumber, quantity },
    });

  release = (reservationId: string) => this.command(`/api/v1/reservations/${encodeURIComponent(reservationId)}`, "DELETE");
}
