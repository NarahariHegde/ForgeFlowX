import { describe, expect, it } from "vitest";
import { activity, approved, recommendation, workOrder } from "../test/fixtures";
import { actionsFor, byUrgency, headlineOf, mergeCases, nextStepOf, progressOf, stageOf, timelineOf, toCase } from "./cases";

const states = (c: ReturnType<typeof toCase>, history?: Parameters<typeof progressOf>[1]) => progressOf(c, history).map((s) => `${s.key}:${s.state}`);

describe("stageOf", () => {
  it("follows the work order once there is one, the recommendation before", () => {
    expect(stageOf(recommendation(), undefined)).toBe("DECISION");
    expect(stageOf(approved(), undefined)).toBe("TO_SCHEDULE");
    expect(stageOf(recommendation({ status: "REJECTED" }), undefined)).toBe("REJECTED");
    expect(stageOf(approved(), workOrder())).toBe("TO_SCHEDULE");
    expect(stageOf(approved(), workOrder({ status: "SCHEDULED" }))).toBe("SCHEDULED");
    expect(stageOf(approved(), workOrder({ status: "IN_PROGRESS" }))).toBe("IN_PROGRESS");
    expect(stageOf(undefined, workOrder({ status: "COMPLETED" }))).toBe("COMPLETED");
    expect(stageOf(approved(), workOrder({ status: "CANCELLED" }))).toBe("CANCELLED");
  });
});

describe("mergeCases", () => {
  const now = Date.parse("2026-12-20T10:02:00Z");

  it("joins a recommendation and its work order into one case keyed by the recommendation", () => {
    const cases = mergeCases([approved()], [workOrder()], { now });
    expect(cases).toHaveLength(1);
    expect(cases[0]).toMatchObject({ id: "rec-1", stage: "TO_SCHEDULE", priority: "HIGH", awaitingWorkOrder: false });
    expect(cases[0]!.recommendation?.id).toBe("rec-1");
    expect(cases[0]!.workOrder?.id).toBe("wo-1");
  });

  it("keeps a fresh approval without work order as 'creating', and drops a stale one", () => {
    const fresh = mergeCases([approved()], [], { now });
    expect(fresh[0]).toMatchObject({ stage: "TO_SCHEDULE", awaitingWorkOrder: true });
    expect(mergeCases([approved()], [], { now: now + 10 * 60_000 })).toEqual([]);
  });

  it("keeps a work order whose recommendation is not in the lists", () => {
    const cases = mergeCases([], [workOrder({ status: "COMPLETED" })], { now });
    expect(cases[0]).toMatchObject({ id: "rec-1", stage: "COMPLETED", openedAt: "2026-12-20T10:00:02Z" });
  });
});

describe("progressOf", () => {
  it("shows a new alarm as detected, with the decision as the current step", () => {
    expect(states(toCase(recommendation(), undefined))).toEqual([
      "detected:done",
      "approved:current",
      "scheduled:upcoming",
      "started:upcoming",
      "completed:upcoming",
    ]);
    expect(progressOf(toCase(recommendation(), undefined))[1]!.caption).toBe("Waiting for a planner");
  });

  it("says the work order is being created right after approval", () => {
    const steps = progressOf(toCase(approved(), undefined));
    expect(steps[1]).toMatchObject({ state: "done", caption: "pat.planner", at: "2026-12-20T10:00:00Z" });
    expect(steps[2]).toMatchObject({ state: "current", caption: "Creating work order…" });
  });

  it("marks where a rejected case stopped and who stopped it", () => {
    const rejected = recommendation({ status: "REJECTED", decision: { decided_by: "pat.planner", decided_at: "2026-12-20T11:00:00Z", note: "sensor drift" } });
    const steps = progressOf(toCase(rejected, undefined));
    expect(steps.map((s) => s.state)).toEqual(["done", "stopped", "upcoming", "upcoming", "upcoming"]);
    expect(steps[1]).toMatchObject({ label: "Rejected", caption: "pat.planner", at: "2026-12-20T11:00:00Z" });
  });

  it("uses the exact times and people from the history when it is there", () => {
    const wo = workOrder({ status: "COMPLETED", assignee: "tess.tech", scheduled_for: "2026-12-23", version: 3 });
    const history = [
      activity("OPENED", 0, { actor: "system:recommendation-intake" }),
      activity("SCHEDULED", 1, { assignee: "alex", scheduled_for: "2026-12-22" }),
      activity("RESCHEDULED", 2, { assignee: "tess.tech", scheduled_for: "2026-12-23" }),
      activity("STARTED", 3, { actor: "tess.tech" }),
      activity("COMPLETED", 4, { actor: "tess.tech", note: "Replaced the seal" }),
    ];
    const steps = progressOf(toCase(approved(), wo), history);
    expect(steps.every((s) => s.state === "done")).toBe(true);
    expect(steps[2]).toMatchObject({ at: "2026-12-22T08:00:00Z" }); // the latest scheduling wins
    expect(steps[2]!.caption).toContain("tess.tech");
    expect(steps[3]).toMatchObject({ at: "2026-12-23T08:00:00Z", caption: "tess.tech" });
    expect(steps[4]).toMatchObject({ at: "2026-12-24T08:00:00Z", caption: "tess.tech" });
  });

  it("counts the steps before the furthest one reached as done, even when the history skips them", () => {
    // Work orders from before the history existed were migrated with their latest state only.
    const wo = workOrder({ status: "COMPLETED", assignee: "tess.tech", scheduled_for: "2026-12-23", version: 3 });
    const history = [activity("OPENED", 0), activity("COMPLETED", 3, { actor: "tess.tech" })];
    const steps = progressOf(toCase(approved(), wo), history);
    expect(steps.map((s) => s.state)).toEqual(["done", "done", "done", "done", "done"]);
    expect(steps[2]!.caption).toContain("tess.tech");
    expect(steps[3]!.at).toBeUndefined(); // not known, so not invented
  });

  it("derives the reached steps from the work order alone in lists", () => {
    const c = toCase(approved(), workOrder({ status: "IN_PROGRESS", assignee: "tess.tech", scheduled_for: "2026-12-21", version: 2 }));
    expect(states(c)).toEqual(["detected:done", "approved:done", "scheduled:done", "started:done", "completed:current"]);
  });

  it("stops a cancelled work order at the first step it did not reach", () => {
    const c = toCase(approved(), workOrder({ status: "CANCELLED", version: 1, updated_by: "pat.planner" }));
    const steps = progressOf(c);
    expect(steps.map((s) => s.state)).toEqual(["done", "done", "stopped", "upcoming", "upcoming"]);
    expect(steps[2]).toMatchObject({ label: "Cancelled", caption: "pat.planner" });
  });
});

describe("timelineOf", () => {
  it("tells the whole story oldest first, with who did what", () => {
    const wo = workOrder({ status: "COMPLETED", version: 3 });
    const history = [
      activity("OPENED", 0, { actor: "system:recommendation-intake", occurred_at: "2026-12-20T10:00:02Z" }),
      activity("SCHEDULED", 1, { assignee: "tess.tech", scheduled_for: "2026-12-22" }),
      activity("STARTED", 2, { actor: "tess.tech" }),
      activity("COMPLETED", 3, { actor: "tess.tech", note: "Replaced the seal" }),
    ];
    const entries = timelineOf(toCase(approved(), wo), history);
    expect(entries.map((e) => e.kind)).toEqual(["opened", "approved", "work-order", "scheduled", "started", "completed"]);
    expect(entries[0]!.actor).toBe("Anomaly model v7");
    expect(entries[1]).toMatchObject({ actor: "pat.planner", note: "Friday window" });
    expect(entries[2]!.actor).toBe("ForgeFlow (automatic)");
    expect(entries[2]!.detail).toContain("asset criticality HIGH");
    expect(entries[5]).toMatchObject({ title: "Work completed", note: "Replaced the seal" });
  });

  it("falls back to the work order's latest state without history", () => {
    const wo = workOrder({ status: "SCHEDULED", assignee: "tess.tech", scheduled_for: "2026-12-22", version: 1, updated_at: "2026-12-20T12:00:00Z", updated_by: "pat.planner" });
    const kinds = timelineOf(toCase(approved(), wo)).map((e) => e.kind);
    expect(kinds).toEqual(["opened", "approved", "work-order", "scheduled"]);
  });
});

describe("nextStepOf", () => {
  const today = new Date("2026-12-22T12:00:00Z");

  it("names who acts next at every stage", () => {
    expect(nextStepOf(toCase(recommendation(), undefined), today).role).toBe("maintenance-planner");
    expect(nextStepOf(toCase(approved(), undefined), today)).toMatchObject({ role: "system", title: "Creating the work order" });
    expect(nextStepOf(toCase(approved(), workOrder()), today).role).toBe("maintenance-planner");
    expect(nextStepOf(toCase(approved(), workOrder({ status: "IN_PROGRESS" })), today).role).toBe("technician");
    expect(nextStepOf(toCase(approved(), workOrder({ status: "COMPLETED" })), today).role).toBeNull();
  });

  it("calls out work that should have started already", () => {
    const late = toCase(approved(), workOrder({ status: "SCHEDULED", assignee: "tess.tech", scheduled_for: "2026-12-21" }));
    expect(nextStepOf(late, today)).toMatchObject({ tone: "danger", title: "Overdue: start or reschedule" });
    const onTime = toCase(approved(), workOrder({ status: "SCHEDULED", assignee: "tess.tech", scheduled_for: "2026-12-22" }));
    expect(nextStepOf(onTime, today)).toMatchObject({ tone: "info", title: "Start the work" });
  });
});

describe("actionsFor", () => {
  const planner = new Set(["maintenance-planner"]);
  const technician = new Set(["technician"]);
  const viewer = new Set<string>();

  it("offers the decision only to planners", () => {
    const c = toCase(recommendation(), undefined);
    expect(actionsFor(c, planner)).toEqual(["approve", "reject"]);
    expect(actionsFor(c, technician)).toEqual([]);
    expect(actionsFor(c, viewer)).toEqual([]);
  });

  it("follows the work order's state machine and roles", () => {
    expect(actionsFor(toCase(approved(), workOrder()), planner)).toEqual(["schedule", "cancel"]);
    expect(actionsFor(toCase(approved(), workOrder({ status: "SCHEDULED" })), technician)).toEqual(["start"]);
    expect(actionsFor(toCase(approved(), workOrder({ status: "IN_PROGRESS" })), technician)).toEqual(["complete"]);
    expect(actionsFor(toCase(approved(), workOrder({ status: "COMPLETED" })), planner)).toEqual([]);
    expect(actionsFor(toCase(approved(), undefined), planner)).toEqual([]); // nothing to act on until the work order exists
  });
});

describe("headlineOf and byUrgency", () => {
  it("names the leading sensor instead of a feature id", () => {
    expect(headlineOf(toCase(recommendation(), undefined))).toBe("Anomaly led by bearing temperature");
    const plain = recommendation({ evidence: { ...recommendation().evidence, top_contributors: [] } });
    expect(headlineOf(toCase(plain, undefined))).toBe("Anomaly score 3.10 above threshold 2.00");
  });

  it("puts the most urgent first, then the longest waiting", () => {
    const low = toCase(approved({ id: "a" }), workOrder({ recommendation_id: "a", priority: "LOW" }));
    const urgentNew = toCase(approved({ id: "b", created_at: "2026-12-21T00:00:00Z" }), workOrder({ recommendation_id: "b", priority: "URGENT" }));
    const urgentOld = toCase(approved({ id: "c", created_at: "2026-12-19T00:00:00Z" }), workOrder({ recommendation_id: "c", priority: "URGENT" }));
    expect([low, urgentNew, urgentOld].sort(byUrgency).map((c) => c.id)).toEqual(["c", "b", "a"]);
  });
});
