import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Ban, CalendarClock, CircleCheck, CircleExclamationPoint, Play, ThumbsDown, ThumbsUp } from "lucide-react";
import { type FormEvent, useMemo, useState } from "react";
import { isApiError } from "../../api/client";
import { useInvalidateCases } from "../../api/queries";
import type { WorkOrder } from "../../api/types";
import { useSession } from "../../auth";
import { type Case, type CaseAction, headlineOf } from "../../lib/cases";
import { formatDay, todayUtc } from "../../lib/format";
import { Button } from "../../ui/Button";
import { Modal } from "../../ui/Dialog";
import { Field, Input, Textarea } from "../../ui/Form";
import { Mono } from "../../ui/Misc";
import { Callout } from "../../ui/States";
import { useToast } from "../../ui/Toast";

export const ACTION_LABEL: Record<CaseAction, string> = {
  approve: "Approve",
  reject: "Reject",
  schedule: "Schedule",
  start: "Start work",
  complete: "Complete",
  cancel: "Cancel work order",
};

export const ACTION_ICON = {
  approve: ThumbsUp,
  reject: ThumbsDown,
  schedule: CalendarClock,
  start: Play,
  complete: CircleCheck,
  cancel: Ban,
} as const;

/** The button for one action, styled by what it does. */
export function ActionButton({ action, c, onClick, size = "md" }: { action: CaseAction; c: Case; onClick: () => void; size?: "sm" | "md" }) {
  const Icon = ACTION_ICON[action];
  const variant = action === "approve" || action === "start" ? "primary" : action === "complete" ? "success" : action === "schedule" ? (c.stage === "TO_SCHEDULE" ? "primary" : "secondary") : action === "cancel" ? "danger-ghost" : "secondary";
  const label = action === "schedule" && c.workOrder?.status === "SCHEDULED" ? "Reschedule" : ACTION_LABEL[action];
  return (
    <Button variant={variant} size={size} onClick={onClick}>
      <Icon /> {label}
    </Button>
  );
}

function addDays(day: string, n: number): string {
  const d = new Date(`${day}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}

/** Technicians the planner has assigned before, offered as suggestions. */
function useKnownAssignees(): string[] {
  const queryClient = useQueryClient();
  return useMemo(() => {
    const names = new Set<string>();
    for (const [, data] of queryClient.getQueriesData<WorkOrder[] | WorkOrder | null>({ queryKey: ["work-orders"] })) {
      const list = Array.isArray(data) ? data : data ? [data] : [];
      for (const w of list) if (w && "assignee" in w && w.assignee) names.add(w.assignee);
    }
    return [...names].sort();
  }, [queryClient]);
}

/**
 * The form for one action on a case. It stays open and keeps what was typed when the service
 * refuses, and shows the service's reason (for example a change made by someone else meanwhile).
 */
export function CaseActionDialog({ action, c, onClose }: { action: CaseAction; c: Case; onClose: () => void }) {
  const { api, username } = useSession();
  const invalidate = useInvalidateCases();
  const toast = useToast();
  const today = todayUtc();
  const wo = c.workOrder;
  const [day, setDay] = useState(wo?.scheduled_for && wo.scheduled_for >= today ? wo.scheduled_for : addDays(today, 1));
  const assignees = useKnownAssignees();

  const mutation = useMutation({
    mutationFn: async (form: FormData) => {
      const note = String(form.get("note") ?? "");
      switch (action) {
        case "approve":
        case "reject":
          return api.decide(c.id, action, note);
        case "schedule":
          return api.schedule(wo!.id, String(form.get("assignee") ?? ""), String(form.get("scheduled_for") ?? ""));
        case "start":
          return api.start(wo!.id);
        case "complete":
        case "cancel":
          return api.close(wo!.id, action, note);
      }
    },
    onSuccess: async (_, form) => {
      // Only the message for this action is built: the others read fields this form does not have.
      const message = (): { title: string; description?: string } => {
        switch (action) {
          case "approve":
            return { title: "Recommendation approved", description: "The work order is being created; it appears here in a few seconds." };
          case "reject":
            return { title: "Recommendation rejected", description: "The case is closed. A new alarm on this machine opens a new recommendation." };
          case "schedule":
            return { title: `Scheduled for ${formatDay(String(form.get("scheduled_for") ?? ""))}`, description: `Assigned to ${String(form.get("assignee") ?? "")}.` };
          case "start":
            return { title: "Work started", description: "Complete it with a note on what was done when the job is finished." };
          case "complete":
            return { title: "Work order completed", description: `${c.machineId} is closed out.` };
          case "cancel":
            return { title: "Work order cancelled" };
        }
      };
      toast({ tone: "success", ...message() });
      onClose();
      // The change is done; refreshing the lists must not turn it into an error in this form.
      void invalidate();
    },
  });

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    mutation.mutate(new FormData(event.currentTarget));
  }

  const conflict = isApiError(mutation.error, 409);
  const titles: Record<CaseAction, string> = {
    approve: "Approve recommendation",
    reject: "Reject recommendation",
    schedule: wo?.status === "SCHEDULED" ? "Reschedule work" : "Schedule work",
    start: "Start work",
    complete: "Complete work order",
    cancel: "Cancel work order",
  };
  const confirm: Record<CaseAction, string> = {
    approve: "Approve and create work order",
    reject: "Reject recommendation",
    schedule: wo?.status === "SCHEDULED" ? "Reschedule" : "Schedule",
    start: "Start work now",
    complete: "Complete work order",
    cancel: "Cancel work order",
  };
  const danger = action === "reject" || action === "cancel";

  return (
    <Modal
      onClose={onClose}
      title={titles[action]}
      description={
        <>
          Machine <Mono className="text-fg">{c.machineId}</Mono> · {c.facilityId}
        </>
      }
      footer={
        <>
          <Button onClick={onClose} disabled={mutation.isPending}>
            Back
          </Button>
          <Button type="submit" form="case-action" variant={danger ? "danger" : action === "complete" ? "success" : "primary"} loading={mutation.isPending}>
            {confirm[action]}
          </Button>
        </>
      }
    >
      <form id="case-action" onSubmit={submit} className="space-y-5">
        <p className="rounded-lg bg-surface-2 px-3.5 py-2.5 text-sm text-fg">{headlineOf(c)}</p>

        {action === "approve" && (
          <>
            <Callout icon={ThumbsUp} tone="info" title="What happens next">
              A work order is created automatically, prioritised by the machine's criticality in the asset register. The decision is recorded under your
              name ({username}) and cannot be changed.
            </Callout>
            <Field label="Note for the team" optional hint="For example when or how the work should be done.">
              {(p) => <Textarea {...p} name="note" rows={3} maxLength={2000} autoFocus placeholder="Schedule for Friday's maintenance window" />}
            </Field>
          </>
        )}

        {action === "reject" && (
          <>
            <Callout icon={ThumbsDown} tone="neutral">
              Rejecting closes the case without work. The reason is recorded under your name and cannot be changed.
            </Callout>
            <Field label="Why is no work needed?" hint="Required, so others understand the decision later.">
              {(p) => <Textarea {...p} name="note" rows={3} maxLength={2000} required autoFocus placeholder="Known sensor drift, checked on site yesterday" />}
            </Field>
          </>
        )}

        {action === "schedule" && (
          <>
            <Field label="Technician" hint="The person who carries out the job.">
              {(p) => (
                <>
                  <Input {...p} name="assignee" required maxLength={120} defaultValue={wo?.assignee ?? ""} autoFocus list="known-assignees" placeholder="Name or user name" />
                  <datalist id="known-assignees">
                    {assignees.map((a) => (
                      <option key={a} value={a} />
                    ))}
                  </datalist>
                </>
              )}
            </Field>
            <Field label="Day" hint={`Planned as ${formatDay(day)}. Days are in UTC, like the service checks them.`}>
              {(p) => (
                <div className="space-y-2">
                  <Input {...p} name="scheduled_for" type="date" required min={today} value={day} onChange={(e) => setDay(e.target.value)} className="w-48" />
                  <div className="flex flex-wrap gap-1.5">
                    {[
                      { label: "Today", value: today },
                      { label: "Tomorrow", value: addDays(today, 1) },
                      { label: "In 3 days", value: addDays(today, 3) },
                      { label: "Next week", value: addDays(today, 7) },
                    ].map((option) => (
                      <Button key={option.label} size="xs" variant={day === option.value ? "primary" : "secondary"} onClick={() => setDay(option.value)}>
                        {option.label}
                      </Button>
                    ))}
                  </div>
                </div>
              )}
            </Field>
          </>
        )}

        {action === "start" && (
          <Callout icon={Play} tone="info">
            This records that the job is being worked on, under your name ({username}). Complete it with a note when the work is done.
          </Callout>
        )}

        {action === "complete" && (
          <Field label="What was done?" hint="Required. Shown in the machine's maintenance history.">
            {(p) => <Textarea {...p} name="note" rows={4} maxLength={2000} required autoFocus placeholder="Replaced the hydraulic seal, pressure back to 150 bar" />}
          </Field>
        )}

        {action === "cancel" && (
          <>
            <Callout icon={Ban} tone="warning">
              Cancelling closes the work order for good. The machine keeps being monitored; a new alarm opens a new recommendation.
            </Callout>
            <Field label="Reason for cancelling" hint="Required.">
              {(p) => <Textarea {...p} name="note" rows={3} maxLength={2000} required autoFocus />}
            </Field>
          </>
        )}

        {mutation.isError && (
          <Callout
            icon={CircleExclamationPoint}
            tone="warning"
            title={conflict ? "Someone else changed this case meanwhile" : "The service refused this"}
          >
            {mutation.error instanceof Error ? mutation.error.message : String(mutation.error)}
            {conflict && " Close this form to see the current state, then try again if it still applies."}
          </Callout>
        )}
      </form>
    </Modal>
  );
}
