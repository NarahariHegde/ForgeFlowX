import { useMemo } from "react";
import { useAuth } from "react-oidc-context";
import { Api } from "./api/client";
import type { WorkOrderStatus } from "./api/types";

export type Role = "maintenance-planner" | "technician" | "asset-admin" | "storekeeper";

export const ROLE_INFO: Record<Role, { label: string; duty: string }> = {
  "maintenance-planner": {
    label: "Maintenance planner",
    duty: "approves recommendations, schedules and cancels work",
  },
  technician: { label: "Technician", duty: "starts and completes scheduled work" },
  "asset-admin": { label: "Asset administrator", duty: "confirms machines and sets their criticality" },
  storekeeper: { label: "Storekeeper", duty: "receives, counts and adjusts spare parts stock" },
};

export const VIEWER_INFO = { label: "Viewer", duty: "can follow everything, but not change it" };

/**
 * Realm roles from the access token. This only decides what the UI offers:
 * the services check the token's signature and roles on every request.
 */
export function rolesOf(accessToken: string | undefined): Set<string> {
  try {
    const payload = accessToken?.split(".")[1];
    if (!payload) return new Set();
    const json = atob(payload.replace(/-/g, "+").replace(/_/g, "/"));
    const roles: unknown = JSON.parse(json)?.realm_access?.roles;
    return new Set(Array.isArray(roles) ? roles.filter((r): r is string => typeof r === "string") : []);
  } catch {
    return new Set();
  }
}

/** The platform roles a person has, in a stable order (realm housekeeping roles left out). */
export function platformRoles(roles: Set<string>): Role[] {
  return (Object.keys(ROLE_INFO) as Role[]).filter((role) => roles.has(role));
}

export type WorkOrderAction = "schedule" | "start" | "complete" | "cancel";

/** Mirrors the work order state machine and the role rules of maintenance-service. */
export function workOrderActions(status: WorkOrderStatus, roles: Set<string>): WorkOrderAction[] {
  const planner = roles.has("maintenance-planner");
  const hands = planner || roles.has("technician");
  const actions: WorkOrderAction[] = [];
  if (planner && (status === "OPEN" || status === "SCHEDULED")) actions.push("schedule");
  if (hands && status === "SCHEDULED") actions.push("start");
  if (hands && status === "IN_PROGRESS") actions.push("complete");
  if (planner && status !== "COMPLETED" && status !== "CANCELLED") actions.push("cancel");
  return actions;
}

export function canDecide(roles: Set<string>): boolean {
  return roles.has("maintenance-planner");
}

export function canEditAssets(roles: Set<string>): boolean {
  return roles.has("asset-admin");
}

export function canKeepStore(roles: Set<string>): boolean {
  return roles.has("storekeeper");
}

/** Planners and technicians set parts aside for a work order (inventory-service rule). */
export function canReserveParts(roles: Set<string>): boolean {
  return roles.has("maintenance-planner") || roles.has("technician");
}

export function useSession() {
  const auth = useAuth();
  const token = auth.user?.access_token;
  const roles = useMemo(() => rolesOf(token), [token]);
  // The token is read at call time, so a silently renewed token is used without re-creating the client.
  const api = useMemo(() => new Api(() => auth.user?.access_token), [auth]);
  const profile = auth.user?.profile;
  const username = (profile?.preferred_username as string | undefined) ?? "unknown";
  const displayName = profile?.given_name
    ? [profile.given_name, profile.family_name].filter(Boolean).join(" ")
    : (profile?.name ?? username);
  return {
    api,
    roles,
    username,
    displayName,
    signIn: () => auth.signinRedirect(),
    signOut: () => auth.signoutRedirect(),
  };
}
