import { describe, expect, it } from "vitest";
import { canDecide, canEditAssets, platformRoles, rolesOf, workOrderActions } from "./auth";

function token(payload: unknown): string {
  const body = btoa(JSON.stringify(payload)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  return `header.${body}.signature`;
}

describe("rolesOf", () => {
  it("reads the realm roles from the access token", () => {
    const roles = rolesOf(token({ realm_access: { roles: ["technician", "default-roles-forgeflow", 7] } }));
    expect([...roles]).toEqual(["technician", "default-roles-forgeflow"]);
    expect(platformRoles(roles)).toEqual(["technician"]);
  });

  it("treats a missing or broken token as no roles", () => {
    expect(rolesOf(undefined).size).toBe(0);
    expect(rolesOf("not-a-jwt").size).toBe(0);
    expect(rolesOf(token({ sub: "x" })).size).toBe(0);
  });
});

describe("what each role may do", () => {
  const planner = new Set(["maintenance-planner"]);
  const technician = new Set(["technician"]);
  const admin = new Set(["asset-admin"]);
  const viewer = new Set<string>();

  it("mirrors maintenance-service's work order rules", () => {
    expect(workOrderActions("OPEN", planner)).toEqual(["schedule", "cancel"]);
    expect(workOrderActions("SCHEDULED", planner)).toEqual(["schedule", "start", "cancel"]);
    expect(workOrderActions("IN_PROGRESS", planner)).toEqual(["complete", "cancel"]);
    expect(workOrderActions("OPEN", technician)).toEqual([]);
    expect(workOrderActions("SCHEDULED", technician)).toEqual(["start"]);
    expect(workOrderActions("IN_PROGRESS", technician)).toEqual(["complete"]);
    expect(workOrderActions("COMPLETED", planner)).toEqual([]);
    expect(workOrderActions("CANCELLED", planner)).toEqual([]);
    expect(workOrderActions("SCHEDULED", viewer)).toEqual([]);
  });

  it("lets only planners decide and only administrators edit assets", () => {
    expect([canDecide(planner), canDecide(technician), canDecide(admin)]).toEqual([true, false, false]);
    expect([canEditAssets(admin), canEditAssets(planner), canEditAssets(viewer)]).toEqual([true, false, false]);
  });
});
