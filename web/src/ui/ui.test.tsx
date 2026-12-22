import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { Inbox } from "lucide-react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ScoreMeter } from "../charts/Figures";
import { progressOf, toCase } from "../lib/cases";
import { approved, workOrder } from "../test/fixtures";
import { Segmented } from "./Form";
import { StatusPill } from "./Pill";
import { ProgressBar, Stepper } from "./Progress";
import { EmptyState } from "./States";
import { TooltipProvider } from "./Tooltip";

afterEach(cleanup);

describe("StatusPill", () => {
  it("says the status in words, not only in colour", () => {
    render(<StatusPill value="PENDING_APPROVAL" />);
    expect(screen.getByText("Awaiting decision")).toBeTruthy();
  });

  it("still reads well for a status it does not know", () => {
    render(<StatusPill value="ON_HOLD" />);
    expect(screen.getByText("on hold")).toBeTruthy();
  });
});

describe("Stepper", () => {
  it("marks the current step for assistive technology and names each state", () => {
    const steps = progressOf(toCase(approved(), workOrder({ status: "SCHEDULED", assignee: "tess.tech", scheduled_for: "2026-12-23", version: 1 })));
    render(
      <TooltipProvider>
        <Stepper steps={steps} />
      </TooltipProvider>,
    );
    const current = screen.getByRole("listitem", { current: "step" });
    expect(current.textContent).toContain("Started");
    expect(current.textContent).toContain("Waiting for the technician");
    expect(screen.getAllByText("done")).toHaveLength(3);
    expect(screen.getAllByText("not reached")).toHaveLength(1);
  });
});

describe("ProgressBar", () => {
  it("summarises progress in its accessible name", () => {
    const steps = progressOf(toCase(approved(), workOrder()));
    render(<ProgressBar steps={steps} />);
    expect(screen.getByRole("img").getAttribute("aria-label")).toBe("2 of 5 steps done, next: scheduled");
  });
});

describe("ScoreMeter", () => {
  it("prints score and threshold next to the meter", () => {
    render(<ScoreMeter score={3.1} threshold={2} />);
    expect(screen.getByRole("meter").getAttribute("aria-label")).toBe("Anomaly score 3.10, threshold 2.00");
    expect(screen.getByText("3.10")).toBeTruthy();
  });

  it("says so when there is no score", () => {
    render(<ScoreMeter score={null} threshold={2} />);
    expect(screen.getByText("No score")).toBeTruthy();
  });
});

describe("EmptyState and Segmented", () => {
  it("explains an empty list", () => {
    render(
      <EmptyState icon={Inbox} title="Nothing waiting">
        New work appears here.
      </EmptyState>,
    );
    expect(screen.getByText("Nothing waiting")).toBeTruthy();
    expect(screen.getByText("New work appears here.")).toBeTruthy();
  });

  it("is a radio group that reports the chosen value", () => {
    const onChange = vi.fn();
    render(
      <Segmented
        label="Health"
        value="ALL"
        onChange={onChange}
        options={[
          { value: "ALL", label: "All", count: 4 },
          { value: "AT_RISK", label: "At risk", count: 1 },
        ]}
      />,
    );
    expect(screen.getByRole("radio", { name: /All/ }).getAttribute("aria-checked")).toBe("true");
    fireEvent.click(screen.getByRole("radio", { name: /At risk/ }));
    expect(onChange).toHaveBeenCalledWith("AT_RISK");
  });
});
