import { CircleExclamationPoint, type LucideIcon, RefreshCw } from "lucide-react";
import type { ReactNode } from "react";
import { useAuth } from "react-oidc-context";
import { isApiError } from "../api/client";
import { cn } from "../lib/cn";
import { Button } from "./Button";

export function Skeleton({ className }: { className?: string }) {
  return <div className={cn("animate-pulse rounded-md bg-surface-3/70", className)} aria-hidden />;
}

/** Placeholder rows shaped like the content, so the page does not jump when data arrives. */
export function SkeletonRows({ rows = 5, className }: { rows?: number; className?: string }) {
  return (
    <div className={cn("space-y-3 p-5", className)} role="status" aria-label="Loading">
      {Array.from({ length: rows }, (_, i) => (
        <div key={i} className="flex items-center gap-4">
          <Skeleton className="h-4 w-24" />
          <Skeleton className="h-4 flex-1" />
          <Skeleton className="h-4 w-16" />
        </div>
      ))}
    </div>
  );
}

/** Nothing to show, and why: an empty list should explain how things get into it. */
export function EmptyState({
  icon: Icon,
  title,
  children,
  action,
  className,
}: {
  icon: LucideIcon;
  title: ReactNode;
  children?: ReactNode;
  action?: ReactNode;
  className?: string;
}) {
  return (
    <div className={cn("flex flex-col items-center px-6 py-10 text-center", className)}>
      <div className="mb-3 grid size-10 place-items-center rounded-xl bg-surface-2 text-fg-muted ring-1 ring-border">
        <Icon className="size-5" aria-hidden />
      </div>
      <p className="text-sm font-medium text-fg">{title}</p>
      {children && <div className="mt-1 max-w-sm text-sm text-fg-muted">{children}</div>}
      {action && <div className="mt-4">{action}</div>}
    </div>
  );
}

/** A failed load: the service's own message, and the way out (retry, or sign in again). */
export function ErrorState({ error, onRetry, className }: { error: unknown; onRetry?: () => void; className?: string }) {
  const auth = useAuth();
  const expired = isApiError(error, 401);
  const message = error instanceof Error ? error.message : "Something went wrong.";
  return (
    <div role="alert" className={cn("flex flex-col items-center px-6 py-10 text-center", className)}>
      <div className="mb-3 grid size-10 place-items-center rounded-xl bg-danger-subtle text-danger-text">
        <CircleExclamationPoint className="size-5" aria-hidden />
      </div>
      <p className="text-sm font-medium text-fg">{expired ? "Your session has ended" : "This could not be loaded"}</p>
      <p className="mt-1 max-w-md text-sm text-fg-muted">{message}</p>
      <div className="mt-4">
        {expired ? (
          <Button variant="primary" onClick={() => void auth.signinRedirect()}>
            Sign in again
          </Button>
        ) : (
          onRetry && (
            <Button onClick={onRetry}>
              <RefreshCw /> Try again
            </Button>
          )
        )}
      </div>
    </div>
  );
}

export function Callout({
  icon: Icon,
  tone = "info",
  title,
  children,
  action,
  className,
}: {
  icon: LucideIcon;
  tone?: "info" | "warning" | "neutral";
  title?: ReactNode;
  children: ReactNode;
  action?: ReactNode;
  className?: string;
}) {
  return (
    <div
      className={cn(
        "flex gap-3 rounded-xl border px-4 py-3 text-sm",
        tone === "info" && "border-info/20 bg-info-subtle/60",
        tone === "warning" && "border-warning/30 bg-warning-subtle/70",
        tone === "neutral" && "border-border bg-surface-2",
        className,
      )}
    >
      <Icon
        className={cn(
          "mt-0.5 size-4 shrink-0",
          tone === "info" && "text-info-text",
          tone === "warning" && "text-warning-text",
          tone === "neutral" && "text-fg-muted",
        )}
        aria-hidden
      />
      <div className="min-w-0 flex-1 text-fg-muted">
        {title && <p className="font-medium text-fg">{title}</p>}
        {children}
      </div>
      {action && <div className="shrink-0 self-center">{action}</div>}
    </div>
  );
}
