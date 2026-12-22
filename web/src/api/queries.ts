import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { useSession } from "../auth";
import { ACTIVE_STAGES, type Case, mergeCases, toCase } from "../lib/cases";
import type { RecommendationQuery, WorkOrderQuery } from "./client";
import { isApiError } from "./client";
import type { Recommendation, WorkOrder } from "./types";

/** Query keys: one place, so a change invalidates exactly what depends on it. */
export const keys = {
  fleet: ["fleet"] as const,
  scores: (machineId: string, limit: number) => ["scores", machineId, limit] as const,
  recommendations: (q: RecommendationQuery = {}) => ["recommendations", "list", q] as const,
  recommendation: (id: string) => ["recommendations", "one", id] as const,
  recommendationSummary: ["recommendations", "summary"] as const,
  workOrders: (q: WorkOrderQuery = {}) => ["work-orders", "list", q] as const,
  workOrderFor: (recommendationId: string) => ["work-orders", "by-recommendation", recommendationId] as const,
  workOrderHistory: (id: string) => ["work-orders", "history", id] as const,
  workOrderSummary: ["work-orders", "summary"] as const,
  assets: ["assets"] as const,
  notifications: (unreadOnly: boolean) => ["notifications", "list", unreadOnly] as const,
  unreadCount: ["notifications", "unread-count"] as const,
  reliability: (what: string, days: number) => ["reliability", what, days] as const,
  parts: (text: string, lowStock: boolean) => ["parts", "list", text, lowStock] as const,
  partMovements: (partNumber: string) => ["parts", "movements", partNumber] as const,
  reservations: (workOrderId: string) => ["reservations", workOrderId] as const,
};

export function useFleet() {
  const { api } = useSession();
  return useQuery({ queryKey: keys.fleet, queryFn: ({ signal }) => api.fleet(signal) });
}

export function useScores(machineId: string, limit: number) {
  const { api } = useSession();
  return useQuery({
    queryKey: keys.scores(machineId, limit),
    queryFn: ({ signal }) => api.scores(machineId, limit, signal),
    placeholderData: (previous) => previous, // a new range keeps the old chart until the new one is there
  });
}

export function useRecommendations(q: RecommendationQuery = {}, enabled = true) {
  const { api } = useSession();
  return useQuery({ queryKey: keys.recommendations(q), queryFn: ({ signal }) => api.recommendations(q, signal), enabled });
}

export function useRecommendationSummary() {
  const { api } = useSession();
  return useQuery({ queryKey: keys.recommendationSummary, queryFn: ({ signal }) => api.recommendationSummary(signal) });
}

export function useWorkOrders(q: WorkOrderQuery = {}, enabled = true) {
  const { api } = useSession();
  return useQuery({ queryKey: keys.workOrders(q), queryFn: ({ signal }) => api.workOrders(q, signal), enabled });
}

export function useWorkOrderSummary() {
  const { api } = useSession();
  return useQuery({ queryKey: keys.workOrderSummary, queryFn: ({ signal }) => api.workOrderSummary(signal) });
}

export function useAssets() {
  const { api } = useSession();
  return useQuery({ queryKey: keys.assets, queryFn: ({ signal }) => api.assets(signal) });
}

const ACTIVE_WORK = ["OPEN", "SCHEDULED", "IN_PROGRESS"] as const;

/**
 * Everything that is being worked on, plus the most recent closed work, as cases.
 * Counts for whole columns come from the summary endpoints, not from these pages.
 */
export function useCases({ includeClosed = false } = {}) {
  const pending = useRecommendations({ status: "PENDING_APPROVAL" });
  const approved = useRecommendations({ status: "APPROVED", limit: 50 });
  const rejected = useRecommendations({ status: "REJECTED", limit: 30 }, includeClosed);
  const active = useWorkOrders({ status: ACTIVE_WORK });
  const completed = useWorkOrders({ status: ["COMPLETED"], sort: "RECENT", limit: 30 });
  const cancelled = useWorkOrders({ status: ["CANCELLED"], sort: "RECENT", limit: 30 }, includeClosed);

  const queries = [pending, approved, active, completed, ...(includeClosed ? [rejected, cancelled] : [])];
  const recommendations: Recommendation[] = [...(pending.data ?? []), ...(approved.data ?? []), ...(includeClosed ? (rejected.data ?? []) : [])];
  const workOrders: WorkOrder[] = [...(active.data ?? []), ...(completed.data ?? []), ...(includeClosed ? (cancelled.data ?? []) : [])];
  const cases = mergeCases(recommendations, workOrders);
  const error = queries.find((q) => q.isError)?.error ?? null;

  return {
    cases,
    activeCases: cases.filter((c) => ACTIVE_STAGES.includes(c.stage)),
    isPending: queries.some((q) => q.isPending),
    isFetching: queries.some((q) => q.isFetching),
    error,
    refetch: () => Promise.all(queries.map((q) => q.refetch())),
  };
}

/**
 * One case with everything about it. While an approval is turning into a work order,
 * the lookup is repeated every two seconds, so the person sees the work order appear.
 */
export function useCase(recommendationId: string | null) {
  const { api } = useSession();
  const queryClient = useQueryClient();
  const id = recommendationId ?? "";

  const recommendation = useQuery({
    queryKey: keys.recommendation(id),
    queryFn: ({ signal }) => api.recommendation(id, signal),
    enabled: !!recommendationId,
    initialData: () => findCached<Recommendation>(queryClient, ["recommendations", "list"], (r) => r.id === id),
    initialDataUpdatedAt: 0,
  });
  const approvedWithoutOrder = recommendation.data?.status === "APPROVED";
  const workOrder = useQuery({
    queryKey: keys.workOrderFor(id),
    queryFn: async ({ signal }) => (await api.workOrders({ recommendationId: id, limit: 1 }, signal))[0] ?? null,
    enabled: !!recommendationId,
    refetchInterval: (query) => (approvedWithoutOrder && !query.state.data ? 2_000 : 15_000),
  });
  const workOrderId = workOrder.data?.id;
  const history = useQuery({
    queryKey: keys.workOrderHistory(workOrderId ?? ""),
    queryFn: ({ signal }) => api.workOrderHistory(workOrderId!, signal),
    enabled: !!workOrderId,
  });

  const notFound = isApiError(recommendation.error, 404);
  const data: Case | undefined =
    recommendation.data || workOrder.data ? toCase(recommendation.data ?? undefined, workOrder.data ?? undefined) : undefined;

  return {
    data,
    history: history.data,
    isPending: recommendation.isPending || workOrder.isPending,
    error: notFound ? null : (recommendation.error ?? workOrder.error ?? null),
    notFound: notFound && !workOrder.data,
    refetch: () => Promise.all([recommendation.refetch(), workOrder.refetch(), history.refetch()]),
  };
}

function findCached<T>(client: ReturnType<typeof useQueryClient>, prefix: readonly unknown[], match: (item: T) => boolean): T | undefined {
  for (const [, data] of client.getQueriesData<T[]>({ queryKey: prefix })) {
    const hit = data?.find(match);
    if (hit) return hit;
  }
  return undefined;
}

/** After any change to a case, everything that may show it is refreshed. */
export function useInvalidateCases() {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: ["recommendations"] }),
      queryClient.invalidateQueries({ queryKey: ["work-orders"] }),
    ]);
}

// ---- notifications: polled, so a new alert shows up without a reload ------------------------------

export function useUnreadCount() {
  const { api } = useSession();
  return useQuery({ queryKey: keys.unreadCount, queryFn: ({ signal }) => api.unreadCount(signal), refetchInterval: 20_000 });
}

export function useNotifications(unreadOnly: boolean, enabled = true) {
  const { api } = useSession();
  return useQuery({
    queryKey: keys.notifications(unreadOnly),
    queryFn: ({ signal }) => api.notifications(unreadOnly, 50, signal),
    enabled,
    refetchInterval: 20_000,
  });
}

// ---- reliability ----------------------------------------------------------------------------------

export function useReliability(days: number) {
  const { api } = useSession();
  const keep = { placeholderData: keepPreviousData };  // a new period keeps the old figures until the new ones are there
  const summary = useQuery({ queryKey: keys.reliability("summary", days), queryFn: ({ signal }) => api.reliabilitySummary(days, signal), ...keep });
  const trend = useQuery({ queryKey: keys.reliability("trend", days), queryFn: ({ signal }) => api.reliabilityTrend(days, signal), ...keep });
  const machines = useQuery({ queryKey: keys.reliability("machines", days), queryFn: ({ signal }) => api.reliabilityMachines(days, signal), ...keep });
  const technicians = useQuery({
    queryKey: keys.reliability("technicians", days),
    queryFn: ({ signal }) => api.reliabilityTechnicians(days, signal),
    ...keep,
  });
  return { summary, trend, machines, technicians };
}

// ---- spare parts ----------------------------------------------------------------------------------

export function useParts(text = "", lowStock = false, enabled = true) {
  const { api } = useSession();
  return useQuery({
    queryKey: keys.parts(text.trim(), lowStock),
    queryFn: ({ signal }) => api.parts({ text, lowStock }, signal),
    placeholderData: (previous) => previous,
    enabled,
  });
}

export function usePartMovements(partNumber: string | null) {
  const { api } = useSession();
  return useQuery({
    queryKey: keys.partMovements(partNumber ?? ""),
    queryFn: ({ signal }) => api.partMovements(partNumber!, signal),
    enabled: !!partNumber,
  });
}

export function useReservations(workOrderId: string | undefined) {
  const { api } = useSession();
  return useQuery({
    queryKey: keys.reservations(workOrderId ?? ""),
    queryFn: ({ signal }) => api.reservations(workOrderId!, signal),
    enabled: !!workOrderId,
  });
}

/** Stock and reservations change together: refresh both. */
export function useInvalidateStock() {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: ["parts"] }),
      queryClient.invalidateQueries({ queryKey: ["reservations"] }),
    ]);
}
