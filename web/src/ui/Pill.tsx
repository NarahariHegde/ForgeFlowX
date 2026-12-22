import {
  ChevronDown,
  ChevronUp,
  ChevronsUp,
  CircleCheck,
  CircleQuestionMark,
  Eye,
  Minus,
  TriangleExclamationPoint,
  type LucideIcon,
} from "lucide-react";
import type { ReactNode } from "react";
import type { Priority } from "../api/types";
import type { Tone } from "../lib/cases";
import { cn } from "../lib/cn";

const TONE: Record<Tone, string> = {
  neutral: "bg-surface-2 text-fg-muted ring-border",
  info: "bg-info-subtle text-info-text ring-info/20",
  success: "bg-success-subtle text-success-text ring-success/25",
  warning: "bg-warning-subtle text-warning-text ring-warning/30",
  danger: "bg-danger-subtle text-danger-text ring-danger/25",
  progress: "bg-progress-subtle text-progress-text ring-progress/25",
  accent: "bg-accent-subtle text-accent-text ring-accent/25",
};

export const DOT: Record<Tone, string> = {
  neutral: "bg-fg-subtle",
  info: "bg-info",
  success: "bg-success",
  warning: "bg-warning",
  danger: "bg-danger",
  progress: "bg-progress",
  accent: "bg-accent",
};

export function Pill({
  tone = "neutral",
  icon: Icon,
  dot = false,
  pulse = false,
  className,
  children,
}: {
  tone?: Tone;
  icon?: LucideIcon;
  dot?: boolean;
  pulse?: boolean;
  className?: string;
  children: ReactNode;
}) {
  return (
    <span
      className={cn(
        "inline-flex h-6 items-center gap-1.5 whitespace-nowrap rounded-md px-2 text-xs font-medium ring-1 ring-inset",
        TONE[tone],
        className,
      )}
    >
      {Icon && <Icon className="size-3.5 shrink-0" aria-hidden />}
      {dot && !Icon && (
        <span className={cn("size-1.5 shrink-0 rounded-full", DOT[tone], pulse && "animate-pulse-ring")} aria-hidden />
      )}
      {children}
    </span>
  );
}

interface StatusInfo {
  label: string;
  tone: Tone;
  icon?: LucideIcon;
}

/** Every status the services send, as people read it. The text carries the meaning; colour and icon support it. */
export const STATUS: Record<string, StatusInfo> = {
  // machine health
  HEALTHY: { label: "Healthy", tone: "success", icon: CircleCheck },
  WATCH: { label: "Watch", tone: "warning", icon: Eye },
  AT_RISK: { label: "At risk", tone: "danger", icon: TriangleExclamationPoint },
  UNKNOWN: { label: "No data", tone: "neutral", icon: CircleQuestionMark },
  // recommendations
  PENDING_APPROVAL: { label: "Awaiting decision", tone: "warning" },
  APPROVED: { label: "Approved", tone: "success" },
  REJECTED: { label: "Rejected", tone: "neutral" },
  // work orders
  OPEN: { label: "To schedule", tone: "info" },
  SCHEDULED: { label: "Scheduled", tone: "info" },
  IN_PROGRESS: { label: "In progress", tone: "progress" },
  COMPLETED: { label: "Completed", tone: "success" },
  CANCELLED: { label: "Cancelled", tone: "neutral" },
  // asset lifecycle
  DISCOVERED: { label: "Needs confirmation", tone: "warning" },
  ACTIVE: { label: "Active", tone: "success" },
  RETIRED: { label: "Retired", tone: "neutral" },
};

export function StatusPill({ value, className }: { value: string; className?: string }) {
  const info = STATUS[value] ?? { label: value.replaceAll("_", " ").toLowerCase(), tone: "neutral" as const };
  return (
    <Pill tone={info.tone} icon={info.icon} dot={!info.icon} className={className}>
      {info.label}
    </Pill>
  );
}

const PRIORITY: Record<Priority, { label: string; icon: LucideIcon; className: string }> = {
  URGENT: { label: "Urgent", icon: ChevronsUp, className: "text-danger-text" },
  HIGH: { label: "High", icon: ChevronUp, className: "text-warning-text" },
  NORMAL: { label: "Normal", icon: Minus, className: "text-fg-muted" },
  LOW: { label: "Low", icon: ChevronDown, className: "text-fg-subtle" },
};

/** Priority as an arrow and a word, quieter than a status pill. */
export function PriorityLabel({ priority, className }: { priority: Priority; className?: string }) {
  const p = PRIORITY[priority];
  return (
    <span className={cn("inline-flex items-center gap-1 text-xs font-medium", p.className, className)}>
      <p.icon className="size-3.5" aria-hidden />
      {p.label}
    </span>
  );
}

const CRITICALITY_TONE: Record<string, Tone> = { CRITICAL: "danger", HIGH: "warning", MEDIUM: "neutral", LOW: "neutral" };

export function CriticalityPill({ value }: { value: string }) {
  const label = value.charAt(0) + value.slice(1).toLowerCase();
  return (
    <Pill tone={CRITICALITY_TONE[value] ?? "neutral"} dot>
      {label}
    </Pill>
  );
}
