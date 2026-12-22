import { describe, expect, it } from "vitest";
import type { AppNotification } from "../api/types";
import { canKeepStore, canReserveParts, platformRoles } from "../auth";
import { labelEvery } from "../charts/DailyBars";
import { targetOf } from "../layout/Notifications";
import { stockLevel } from "./parts/PartsPage";

const note = (over: Partial<AppNotification>): AppNotification => ({
  id: "n1",
  kind: "DECISION_NEEDED",
  severity: "WARNING",
  title: "t",
  body: "b",
  machine_id: "M-1",
  case_id: null,
  audience: "maintenance-planner",
  recipient: null,
  created_at: "2026-12-01T10:00:00Z",
  read: false,
  ...over,
});

describe("notification targets", () => {
  it("opens the case when there is one", () => {
    expect(targetOf(note({ case_id: "rec-1" }))).toEqual({ kind: "case", id: "rec-1" });
  });

  it("leads to the page about the subject otherwise", () => {
    expect(targetOf(note({ kind: "LOW_STOCK", machine_id: null }))).toEqual({ kind: "page", path: "/parts?low=1" });
    expect(targetOf(note({ kind: "MACHINE_DISCOVERED", machine_id: "M 2" }))).toEqual({ kind: "page", path: "/assets?edit=M%202" });
    expect(targetOf(note({ kind: "WORK_COMPLETED" }))).toEqual({ kind: "page", path: "/machines/M-1" });
    expect(targetOf(note({ machine_id: null }))).toBeNull();
  });
});

describe("stock level", () => {
  it("is full at twice the reorder point and coloured by what is available", () => {
    expect(stockLevel({ available: 10, reorder_point: 5 })).toEqual({ ratio: 1, tone: "success" });
    expect(stockLevel({ available: 5, reorder_point: 5 })).toEqual({ ratio: 0.5, tone: "warning" });
    expect(stockLevel({ available: 0, reorder_point: 5 })).toEqual({ ratio: 0, tone: "danger" });
    expect(stockLevel({ available: 3, reorder_point: 0 }).ratio).toBe(1);
  });
});

describe("daily bars", () => {
  it("labels few enough days that labels never collide", () => {
    expect(labelEvery(7, 700)).toBe(1);
    expect(labelEvery(30, 640)).toBe(3);
    expect(labelEvery(90, 320)).toBe(18);
  });
});

describe("store roles", () => {
  it("knows the storekeeper and who may reserve parts", () => {
    const store = new Set(["storekeeper"]);
    expect(platformRoles(store)).toEqual(["storekeeper"]);
    expect(canKeepStore(store)).toBe(true);
    expect(canReserveParts(store)).toBe(false);
    expect(canReserveParts(new Set(["technician"]))).toBe(true);
    expect(canReserveParts(new Set(["maintenance-planner"]))).toBe(true);
  });
});
