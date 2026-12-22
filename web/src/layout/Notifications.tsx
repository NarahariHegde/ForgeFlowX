import * as Dropdown from "@radix-ui/react-dropdown-menu";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Bell, BellOff, CheckCheck, CircleExclamationPoint, Info, type LucideIcon, TriangleExclamationPoint } from "lucide-react";
import { useState } from "react";
import { useNavigate } from "react-router-dom";
import { keys, useNotifications, useUnreadCount } from "../api/queries";
import type { AppNotification, NotificationSeverity } from "../api/types";
import { useSession } from "../auth";
import { cn } from "../lib/cn";
import { Button } from "../ui/Button";
import { usePortalContainer } from "../ui/Dialog";
import { RelativeTime } from "../ui/Misc";
import { Skeleton } from "../ui/States";
import { Tooltip } from "../ui/Tooltip";
import { useOpenCase } from "./navigation";

const SEVERITY: Record<NotificationSeverity, { icon: LucideIcon; className: string; label: string }> = {
  CRITICAL: { icon: CircleExclamationPoint, className: "bg-danger-subtle text-danger-text", label: "Critical" },
  WARNING: { icon: TriangleExclamationPoint, className: "bg-warning-subtle text-warning-text", label: "Needs action" },
  INFO: { icon: Info, className: "bg-info-subtle text-info-text", label: "For information" },
};

/** Where a notification leads: its case if it has one, otherwise the page about its subject. */
export function targetOf(n: AppNotification): { kind: "case"; id: string } | { kind: "page"; path: string } | null {
  if (n.case_id) return { kind: "case", id: n.case_id };
  if (n.kind === "LOW_STOCK") return { kind: "page", path: "/parts?low=1" };
  if (n.kind === "MACHINE_DISCOVERED" && n.machine_id) return { kind: "page", path: `/assets?edit=${encodeURIComponent(n.machine_id)}` };
  if (n.machine_id) return { kind: "page", path: `/machines/${encodeURIComponent(n.machine_id)}` };
  return null;
}

/**
 * The bell in the header. notification-service decides who hears about what (by role, or by name for
 * the assigned technician); this lists what reached the signed-in person, unread first.
 */
export function NotificationsMenu() {
  const container = usePortalContainer();
  const [open, setOpen] = useState(false);
  const [unreadOnly, setUnreadOnly] = useState(true);
  const unread = useUnreadCount();
  const list = useNotifications(unreadOnly, open);
  const { api } = useSession();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const openCase = useOpenCase();
  const count = unread.data?.count ?? 0;

  const refresh = () => queryClient.invalidateQueries({ queryKey: ["notifications"] });
  const markRead = useMutation({ mutationFn: (id: string) => api.markRead(id), onSettled: refresh });
  const markAll = useMutation({
    mutationFn: () => api.markAllRead(),
    onMutate: () => queryClient.setQueryData(keys.unreadCount, { count: 0 }),
    onSettled: refresh,
  });

  function follow(n: AppNotification) {
    if (!n.read) markRead.mutate(n.id);
    const target = targetOf(n);
    if (target?.kind === "case") openCase(target.id, "/maintenance");
    else if (target?.kind === "page") navigate(target.path);
  }

  const label = count ? `Notifications, ${count} unread` : "Notifications";
  return (
    <Dropdown.Root modal={false} open={open} onOpenChange={setOpen}>
      <Tooltip content={label} side="bottom">
        <Dropdown.Trigger asChild>
          <Button variant="ghost" size="icon-sm" aria-label={label} className="relative">
            <Bell />
            {count > 0 && (
              <span className="tabular absolute -top-0.5 -right-0.5 grid h-4 min-w-4 place-items-center rounded-full bg-danger px-1 text-[10px] font-semibold text-white ring-2 ring-bg">
                {count > 99 ? "99+" : count}
              </span>
            )}
          </Button>
        </Dropdown.Trigger>
      </Tooltip>
      <Dropdown.Portal container={container}>
        <Dropdown.Content
          align="end"
          sideOffset={8}
          collisionPadding={8}
          className="z-50 flex max-h-[min(560px,calc(100dvh-5rem))] w-[min(400px,calc(100vw-1rem))] flex-col rounded-xl border border-border bg-surface text-sm shadow-pop animate-fade-in"
        >
          <div className="flex items-center justify-between gap-2 border-b border-border px-4 py-3">
            <p className="font-semibold text-fg">Notifications</p>
            <div className="flex items-center gap-1">
              <div role="group" aria-label="Show" className="flex rounded-md bg-surface-2 p-0.5 text-xs">
                {[
                  { value: true, text: "Unread" },
                  { value: false, text: "All" },
                ].map((o) => (
                  <button
                    key={o.text}
                    type="button"
                    aria-pressed={unreadOnly === o.value}
                    onClick={() => setUnreadOnly(o.value)}
                    className={cn("rounded px-2 py-1 font-medium text-fg-muted", unreadOnly === o.value && "bg-surface text-fg shadow-xs")}
                  >
                    {o.text}
                  </button>
                ))}
              </div>
              <Tooltip content="Mark all as read" side="bottom">
                <Button variant="ghost" size="icon-sm" aria-label="Mark all as read" disabled={count === 0} onClick={() => markAll.mutate()}>
                  <CheckCheck />
                </Button>
              </Tooltip>
            </div>
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto p-1.5 scrollbar-thin">
            {list.isPending ? (
              <div className="space-y-2 p-2.5">
                <Skeleton className="h-12 w-full" />
                <Skeleton className="h-12 w-full" />
              </div>
            ) : list.isError ? (
              <p className="px-3 py-6 text-center text-fg-muted">Notifications could not be loaded. {list.error.message}</p>
            ) : list.data.length === 0 ? (
              <div className="flex flex-col items-center px-6 py-8 text-center">
                <BellOff className="mb-2 size-5 text-fg-subtle" aria-hidden />
                <p className="font-medium text-fg">{unreadOnly ? "You are all caught up" : "Nothing yet"}</p>
                <p className="mt-0.5 text-xs text-fg-muted">Decisions, scheduled work, overdue jobs and low stock for your role appear here.</p>
              </div>
            ) : (
              list.data.map((n) => {
                const s = SEVERITY[n.severity] ?? SEVERITY.INFO;
                return (
                  <Dropdown.Item
                    key={n.id}
                    onSelect={() => follow(n)}
                    className="flex cursor-default gap-3 rounded-lg px-2.5 py-2.5 outline-none data-[highlighted]:bg-surface-2"
                  >
                    <span className={cn("mt-0.5 grid size-7 shrink-0 place-items-center rounded-lg", s.className)}>
                      <s.icon className="size-3.5" aria-hidden />
                      <span className="sr-only">{s.label}</span>
                    </span>
                    <span className="min-w-0 flex-1">
                      <span className={cn("block text-fg", !n.read && "font-semibold")}>{n.title}</span>
                      <span className="mt-0.5 line-clamp-2 block text-xs text-fg-muted">{n.body}</span>
                      <span className="mt-1 block text-[11px] text-fg-subtle">
                        <RelativeTime iso={n.created_at} plain />
                      </span>
                    </span>
                    {!n.read && <span className="mt-2 size-2 shrink-0 rounded-full bg-accent" aria-label="Unread" />}
                  </Dropdown.Item>
                );
              })
            )}
          </div>
        </Dropdown.Content>
      </Dropdown.Portal>
    </Dropdown.Root>
  );
}
