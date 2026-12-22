import { describe, expect, it } from "vitest";
import { describeFeature, formatActor, formatDateTime, formatDay, formatDuration, formatHours, formatRate, formatRelative, formatSigma, humanizeEnum, initials, isOverdue, parseDay, todayUtc } from "./format";

describe("format", () => {
  it("reads a calendar day as that day in the browser's zone", () => {
    const d = parseDay("2026-12-22");
    expect([d.getFullYear(), d.getMonth(), d.getDate()]).toEqual([2026, 11, 22]);
  });

  it("decides 'overdue' on the UTC day, like the service", () => {
    const now = new Date("2026-12-22T00:30:00Z");
    expect(todayUtc(now)).toBe("2026-12-22");
    expect(isOverdue("2026-12-21", now)).toBe(true);
    expect(isOverdue("2026-12-22", now)).toBe(false);
    expect(isOverdue(null, now)).toBe(false);
  });

  it("never throws on a malformed date", () => {
    expect(formatDay("null")).toBe("–");
    expect(formatDay("")).toBe("–");
    expect(formatDateTime("not a time")).toBe("–");
    expect(formatRelative("not a time")).toBe("–");
  });

  it("writes durations the short way people say them", () => {
    expect(formatDuration(45_000)).toBe("45 s");
    expect(formatDuration(5 * 60_000)).toBe("5 min");
    expect(formatDuration((2 * 60 + 14) * 60_000)).toBe("2 h 14 min");
    expect(formatDuration((3 * 24 + 4) * 3_600_000)).toBe("3 d 4 h");
    expect(formatDuration(-1)).toBe("0 s");
  });

  it("says 'just now' for the last moments, and a relative time after", () => {
    const now = Date.parse("2026-12-22T12:00:00Z");
    expect(formatRelative("2026-12-22T11:59:30Z", now)).toBe("just now");
    expect(formatRelative("2026-12-22T11:55:00Z", now)).toMatch(/5/);
    expect(formatRelative(null, now)).toBe("–");
  });

  it("turns model feature ids into sensor names with units", () => {
    expect(describeFeature("bearing_temp_c__p90")).toEqual({ name: "Bearing temperature (°C)", detail: "high end (90th percentile)" });
    expect(describeFeature("missing_fraction")).toEqual({ name: "Missing readings", detail: null });
    expect(describeFeature("something_new").name).toBe("Something new");
  });

  it("shows sigmas with a sign", () => {
    expect(formatSigma(6.34)).toBe("+6.3σ");
    expect(formatSigma(-2)).toBe("−2.0σ");
  });

  it("names service accounts as the platform and people as themselves", () => {
    expect(formatActor("system:recommendation-intake")).toBe("ForgeFlow (automatic)");
    expect(formatActor("pat.planner")).toBe("pat.planner");
    expect(formatActor(null)).toBe("–");
  });

  it("makes enums and names readable", () => {
    expect(humanizeEnum("PENDING_APPROVAL")).toBe("Pending approval");
    expect(initials("Pat Planner")).toBe("PP");
    expect(initials("tess.tech")).toBe("TT");
    expect(initials("x")).toBe("X");
  });
});

describe("report figures", () => {
  it("formats hours at a readable scale", () => {
    expect(formatHours(null)).toBe("–");
    expect(formatHours(0.25)).toBe("15 min");
    expect(formatHours(6.5)).toBe("6.5 h");
    expect(formatHours(12)).toBe("12 h");
    expect(formatHours(72)).toBe("3 d");
  });

  it("formats rates as percentages", () => {
    expect(formatRate(null)).toBe("–");
    expect(formatRate(0.875)).toBe("88%");
    expect(formatRate(1)).toBe("100%");
  });
});
