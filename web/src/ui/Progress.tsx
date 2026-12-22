import {
  Ban,
  CalendarClock,
  Check,
  CircleCheck,
  Clock,
  FileText,
  LoaderCircle,
  type LucideIcon,
  Play,
  Siren,
  ThumbsDown,
  ThumbsUp,
  X,
} from "lucide-react";
import type { NextStep, Step, TimelineEntry, TimelineKind, Tone } from "../lib/cases";
import { cn } from "../lib/cn";
import { RelativeTime } from "./Misc";

/** The five steps of a case, left to right, with when and by whom each was done. */
export function Stepper({ steps, className }: { steps: Step[]; className?: string }) {
  return (
    <ol className={cn("grid grid-cols-5", className)} aria-label="Progress">
      {steps.map((step, i) => {
        const next = steps[i + 1];
        const reachedNext = next && (next.state === "done" || next.state === "current" || next.state === "stopped");
        return (
          <li key={step.key} className="relative flex min-w-0 flex-col items-center px-1 text-center" aria-current={step.state === "current" ? "step" : undefined}>
            {next && (
              <span
                aria-hidden
                className={cn(
                  "absolute top-3.5 left-[calc(50%+18px)] right-[calc(-50%+18px)] h-0.5 rounded-full",
                  step.state === "done" && reachedNext ? "bg-accent" : "bg-border",
                  step.state === "done" && next.state === "current" && "bg-gradient-to-r from-accent to-border",
                )}
              />
            )}
            <StepMarker state={step.state} />
            <span className={cn("mt-2 max-w-full truncate text-xs font-medium", step.state === "upcoming" ? "text-fg-subtle" : "text-fg")}>
              {step.label}
            </span>
            <span className="mt-0.5 h-4 max-w-full truncate text-[11px] text-fg-muted">
              {step.state === "done" || step.state === "stopped" ? (step.at ? <RelativeTime iso={step.at} /> : "") : step.state === "current" ? step.caption : ""}
            </span>
            {(step.state === "done" || step.state === "stopped") && step.caption && (
              <span className="h-4 max-w-full truncate text-[11px] text-fg-subtle">{step.caption}</span>
            )}
            <span className="sr-only">{step.state === "done" ? "done" : step.state === "current" ? "in progress" : step.state === "stopped" ? "stopped" : "not reached"}</span>
          </li>
        );
      })}
    </ol>
  );
}

function StepMarker({ state }: { state: Step["state"] }) {
  if (state === "done") {
    return (
      <span className="relative z-10 grid size-7 place-items-center rounded-full bg-accent text-accent-fg shadow-xs ring-4 ring-surface">
        <Check className="size-4" strokeWidth={2.5} aria-hidden />
      </span>
    );
  }
  if (state === "current") {
    return (
      <span className="relative z-10 grid size-7 place-items-center rounded-full bg-surface text-accent ring-2 ring-accent ring-offset-4 ring-offset-surface">
        <span className="size-2.5 rounded-full bg-accent animate-pulse-ring" aria-hidden />
      </span>
    );
  }
  if (state === "stopped") {
    return (
      <span className="relative z-10 grid size-7 place-items-center rounded-full bg-surface-3 text-fg-muted ring-4 ring-surface">
        <X className="size-4" strokeWidth={2.5} aria-hidden />
      </span>
    );
  }
  return <span className="relative z-10 size-7 rounded-full border-2 border-dashed border-border-strong bg-surface ring-4 ring-surface" />;
}

/** The same five steps as a thin bar, for lists and cards. */
export function ProgressBar({ steps, className }: { steps: Step[]; className?: string }) {
  const done = steps.filter((s) => s.state === "done").length;
  const current = steps.find((s) => s.state === "current" || s.state === "stopped");
  const label = current ? `${done} of ${steps.length} steps done, ${current.state === "stopped" ? current.label.toLowerCase() : `next: ${current.label.toLowerCase()}`}` : "All steps done";
  return (
    <div className={cn("flex items-center gap-1", className)} role="img" aria-label={label} title={label}>
      {steps.map((s) => (
        <span
          key={s.key}
          className={cn(
            "h-1.5 flex-1 rounded-full",
            s.state === "done" && "bg-accent",
            s.state === "current" && "bg-accent/30",
            s.state === "upcoming" && "bg-surface-3",
            s.state === "stopped" && "bg-fg-subtle/50",
          )}
        />
      ))}
    </div>
  );
}

const KIND_ICON: Record<TimelineKind, LucideIcon> = {
  opened: Siren,
  approved: ThumbsUp,
  rejected: ThumbsDown,
  "work-order": FileText,
  scheduled: CalendarClock,
  rescheduled: CalendarClock,
  started: Play,
  completed: CircleCheck,
  cancelled: Ban,
};

const TONE_MARKER: Record<Tone, string> = {
  neutral: "bg-surface-2 text-fg-muted ring-border",
  info: "bg-info-subtle text-info-text ring-info/20",
  success: "bg-success-subtle text-success-text ring-success/25",
  warning: "bg-warning-subtle text-warning-text ring-warning/30",
  danger: "bg-danger-subtle text-danger-text ring-danger/25",
  progress: "bg-progress-subtle text-progress-text ring-progress/25",
  accent: "bg-accent-subtle text-accent-text ring-accent/25",
};

/** Everything that happened, oldest first, ending with what happens next. */
export function Timeline({ entries, next }: { entries: TimelineEntry[]; next?: NextStep }) {
  return (
    <ol className="relative">
      {entries.map((e, i) => {
        const Icon = KIND_ICON[e.kind];
        const last = i === entries.length - 1 && !next?.role;
        return (
          <li key={e.id} className="relative grid grid-cols-[28px_1fr] gap-x-3 pb-6 last:pb-0">
            {!last && <span aria-hidden className="absolute top-8 bottom-1 left-[13.5px] w-px bg-border" />}
            <span className={cn("relative grid size-7 place-items-center rounded-full ring-1 ring-inset", TONE_MARKER[e.tone])}>
              <Icon className="size-3.5" aria-hidden />
            </span>
            <div className="min-w-0 pt-0.5">
              <p className="text-sm font-medium text-fg">{e.title}</p>
              <p className="mt-0.5 text-xs text-fg-muted">
                {e.actor} · <RelativeTime iso={e.at} />
              </p>
              {e.detail && <p className="mt-1.5 text-[13px] leading-relaxed text-fg-muted">{e.detail}</p>}
              {e.note && (
                <blockquote className="mt-2 rounded-lg border-l-2 border-border-strong bg-surface-2 px-3 py-2 text-[13px] leading-relaxed text-fg">
                  {e.note}
                </blockquote>
              )}
            </div>
          </li>
        );
      })}
      {next?.role && (
        <li className="relative grid grid-cols-[28px_1fr] gap-x-3">
          <span className="grid size-7 place-items-center rounded-full border border-dashed border-border-strong bg-surface text-fg-muted">
            {next.role === "system" ? <LoaderCircle className="size-3.5 animate-spin" aria-hidden /> : <Clock className="size-3.5" aria-hidden />}
          </span>
          <div className="min-w-0 pt-0.5">
            <p className="text-sm font-medium text-fg-muted">Next: {next.title.toLowerCase()}</p>
            <p className="mt-0.5 text-xs text-fg-subtle">{next.role === "system" ? "Automatic" : next.role === "technician" ? "Technician" : "Maintenance planner"}</p>
          </div>
        </li>
      )}
    </ol>
  );
}
