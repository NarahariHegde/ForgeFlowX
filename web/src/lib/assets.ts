import type { Criticality, Lifecycle, Priority } from "../api/types";

/** Mirrors maintenance-service's PriorityPolicy: criticality decides the priority of new work orders. */
export const PRIORITY_FOR: Record<Criticality, Priority> = { LOW: "LOW", MEDIUM: "NORMAL", HIGH: "HIGH", CRITICAL: "URGENT" };

/** A confirmed asset cannot go back to DISCOVERED, so that option is only offered while it still is. */
export function lifecycleOptions(current: Lifecycle): Lifecycle[] {
  return current === "DISCOVERED" ? ["DISCOVERED", "ACTIVE", "RETIRED"] : ["ACTIVE", "RETIRED"];
}
