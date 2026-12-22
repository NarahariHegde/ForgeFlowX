import { useIsFetching, useQueryClient } from "@tanstack/react-query";
import { RefreshCw, WifiOff } from "lucide-react";
import { useCallback, useSyncExternalStore } from "react";
import { cn } from "../lib/cn";
import { formatRelative } from "../lib/format";
import { useNow } from "../ui/Misc";
import { Tooltip } from "../ui/Tooltip";

function subscribeOnline(listener: () => void) {
  window.addEventListener("online", listener);
  window.addEventListener("offline", listener);
  return () => {
    window.removeEventListener("online", listener);
    window.removeEventListener("offline", listener);
  };
}

/**
 * How fresh the page is: when the shown data was last confirmed by the services, whether a
 * refresh is running, and whether anything failed. Click to refresh everything now.
 */
export function LiveStatus() {
  const queryClient = useQueryClient();
  const fetching = useIsFetching() > 0;
  const online = useSyncExternalStore(subscribeOnline, () => navigator.onLine, () => true);
  const now = useNow(5_000);

  // A primitive snapshot ("<last update>|<failing>") keeps useSyncExternalStore stable.
  const snapshot = useSyncExternalStore(
    useCallback((listener) => queryClient.getQueryCache().subscribe(listener), [queryClient]),
    () => {
      let last = 0;
      let failing = false;
      for (const q of queryClient.getQueryCache().getAll()) {
        if (q.getObserversCount() === 0) continue;
        last = Math.max(last, q.state.dataUpdatedAt);
        failing ||= q.state.status === "error";
      }
      return `${last}|${failing}`;
    },
  );
  const [lastText, failingText] = snapshot.split("|");
  const last = Number(lastText);
  const failing = failingText === "true";

  const state = !online ? "offline" : failing ? "degraded" : "live";
  const label = !online
    ? "Offline"
    : fetching
      ? "Refreshing…"
      : last
        ? `Updated ${formatRelative(new Date(last).toISOString(), now)}`
        : "Connecting…";

  return (
    <Tooltip
      content={
        state === "offline"
          ? "No network connection. The data shown may be out of date."
          : state === "degraded"
            ? "Some data could not be loaded; it is retried automatically. Click to retry now."
            : "Data refreshes every 15 seconds. Click to refresh now."
      }
      side="bottom"
    >
      <button
        type="button"
        onClick={() => void queryClient.refetchQueries({ type: "active" })}
        className="inline-flex h-8 items-center gap-2 rounded-lg px-2.5 text-xs font-medium text-fg-muted hover:bg-surface-2 hover:text-fg"
      >
        {state === "offline" ? (
          <WifiOff className="size-3.5 text-warning-text" aria-hidden />
        ) : fetching ? (
          <RefreshCw className="size-3.5 animate-spin" aria-hidden />
        ) : (
          <span
            className={cn("size-2 rounded-full", state === "live" ? "bg-success text-success animate-pulse-ring" : "bg-warning")}
            aria-hidden
          />
        )}
        <span className="hidden sm:inline">{state === "degraded" && !fetching ? "Some data unavailable" : label}</span>
      </button>
    </Tooltip>
  );
}
