import { type ReactNode, useEffect, useState } from "react";
import { cn } from "../lib/cn";
import { formatDateTime, formatRelative, initials } from "../lib/format";
import { Tooltip } from "./Tooltip";

const tickers = new Map<number, { now: number; listeners: Set<(now: number) => void>; timer: number }>();

/** The current time, updated every `intervalMs`; one shared timer per interval for the whole page. */
export function useNow(intervalMs = 30_000): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    let ticker = tickers.get(intervalMs);
    if (!ticker) {
      const created = { now: Date.now(), listeners: new Set<(now: number) => void>(), timer: 0 };
      created.timer = window.setInterval(() => {
        created.now = Date.now();
        created.listeners.forEach((listener) => listener(created.now));
      }, intervalMs);
      tickers.set(intervalMs, created);
      ticker = created;
    }
    const current = ticker;
    current.listeners.add(setNow);
    return () => {
      current.listeners.delete(setNow);
      if (current.listeners.size === 0) {
        window.clearInterval(current.timer);
        tickers.delete(intervalMs);
      }
    };
  }, [intervalMs]);
  return now;
}

/** "5 min ago", with the exact time on hover and for screen readers. */
export function RelativeTime({ iso, className, plain = false }: { iso: string | null | undefined; className?: string; plain?: boolean }) {
  const now = useNow();
  if (!iso) return <span className={className}>–</span>;
  if (plain) {
    // Inside a clickable card or row: no focusable tooltip, the exact time as a title instead.
    return (
      <time dateTime={iso} title={formatDateTime(iso)} className={cn("whitespace-nowrap", className)}>
        {formatRelative(iso, now)}
      </time>
    );
  }
  return (
    <Tooltip content={formatDateTime(iso)}>
      <time dateTime={iso} className={cn("whitespace-nowrap", className)} tabIndex={0}>
        {formatRelative(iso, now)}
      </time>
    </Tooltip>
  );
}

const AVATAR_COLORS = [
  "bg-[#dbe8fd] text-[#1d4ea8] dark:bg-[#1b2c4a] dark:text-[#9cc0fb]",
  "bg-[#e6f4ea] text-[#17652d] dark:bg-[#15301e] dark:text-[#7fd793]",
  "bg-[#f3ebfd] text-[#5b36b8] dark:bg-[#291f43] dark:text-[#c0b0f6]",
  "bg-[#fdefe3] text-[#9a4710] dark:bg-[#3a2516] dark:text-[#f5b583]",
  "bg-[#e3f4f4] text-[#0f6464] dark:bg-[#123132] dark:text-[#7fd4d4]",
];

export function Avatar({ name, size = "md", className }: { name: string; size?: "sm" | "md"; className?: string }) {
  let hash = 0;
  for (const char of name) hash = (hash * 31 + char.charCodeAt(0)) >>> 0;
  return (
    <span
      aria-hidden
      className={cn(
        "inline-grid shrink-0 place-items-center rounded-full font-semibold",
        size === "sm" ? "size-6 text-[10px]" : "size-8 text-xs",
        AVATAR_COLORS[hash % AVATAR_COLORS.length],
        className,
      )}
    >
      {initials(name)}
    </span>
  );
}

export function Kbd({ children, className }: { children: ReactNode; className?: string }) {
  return (
    <kbd
      className={cn(
        "inline-flex h-5 min-w-5 items-center justify-center rounded border border-border bg-surface px-1 font-sans text-[11px] font-medium text-fg-muted shadow-xs",
        className,
      )}
    >
      {children}
    </kbd>
  );
}

export function Mono({ children, className }: { children: ReactNode; className?: string }) {
  return <span className={cn("font-mono text-[0.92em] tracking-tight", className)}>{children}</span>;
}

export const isMac = typeof navigator !== "undefined" && /Mac|iPhone|iPad/.test(navigator.platform || navigator.userAgent);
