import { describe, expect, it } from "vitest";
import { niceTicks } from "./ScoreTrend";

describe("niceTicks", () => {
  it("always reaches the largest value, so no line leaves the plot", () => {
    expect(niceTicks(45)).toEqual([0, 20, 40, 60]);
    expect(niceTicks(40).at(-1)).toBe(40);
    expect(niceTicks(6.2)).toEqual([0, 2, 4, 6, 8]);
    expect(niceTicks(9)).toEqual([0, 2.5, 5, 7.5, 10]);
    for (const max of [0.3, 1, 5.92, 13, 99, 1234]) expect(niceTicks(max).at(-1)!).toBeGreaterThanOrEqual(max);
  });

  it("copes with an empty or zero range", () => {
    expect(niceTicks(0)).toEqual([0, 1]);
    expect(niceTicks(Number.NaN)).toEqual([0, 1]);
  });
});
