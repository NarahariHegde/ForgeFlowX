import { CircleCheck, CircleExclamationPoint, Info, X } from "lucide-react";
import { type ReactNode, createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import { cn } from "../lib/cn";

type ToastTone = "success" | "error" | "info";

interface ToastItem {
  id: number;
  tone: ToastTone;
  title: string;
  description?: ReactNode;
}

type ShowToast = (toast: Omit<ToastItem, "id">) => void;

const ToastContext = createContext<ShowToast>(() => {});

export function useToast(): ShowToast {
  return useContext(ToastContext);
}

const ICON = { success: CircleCheck, error: CircleExclamationPoint, info: Info };
const ICON_CLASS = { success: "text-success", error: "text-danger", info: "text-info" };

/** Confirms what just happened; announced politely to screen readers. */
export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const dismiss = useCallback((id: number) => setToasts((all) => all.filter((t) => t.id !== id)), []);
  const show = useCallback<ShowToast>(
    (toast) => {
      const id = Date.now() + Math.random();
      setToasts((all) => [...all.slice(-3), { ...toast, id }]);
      window.setTimeout(() => dismiss(id), toast.tone === "error" ? 9000 : 5500);
    },
    [dismiss],
  );
  const value = useMemo(() => show, [show]);

  // The viewport is a manual popover: it lives in the top layer, and showing it again puts it
  // above any dialog opened since, so a confirmation is never hidden behind the drawer it came from.
  const viewport = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const element = viewport.current;
    if (!element || typeof element.showPopover !== "function") return;
    if (element.matches(":popover-open")) element.hidePopover();
    if (toasts.length > 0) element.showPopover();
  }, [toasts]);

  return (
    <ToastContext.Provider value={value}>
      {children}
      <div
        ref={viewport}
        popover="manual"
        aria-live="polite"
        className="pointer-events-none fixed inset-auto right-4 bottom-4 m-0 hidden w-[min(380px,calc(100vw-2rem))] flex-col [&:popover-open]:flex gap-2 overflow-visible border-0 bg-transparent p-0"
      >
        {toasts.map((t) => {
          const Icon = ICON[t.tone];
          return (
            <div
              key={t.id}
              role={t.tone === "error" ? "alert" : "status"}
              className="pointer-events-auto flex items-start gap-3 rounded-xl border border-border bg-surface p-3.5 shadow-pop animate-fade-in"
            >
              <Icon className={cn("mt-0.5 size-4 shrink-0", ICON_CLASS[t.tone])} aria-hidden />
              <div className="min-w-0 flex-1">
                <p className="text-sm font-medium text-fg">{t.title}</p>
                {t.description && <div className="mt-0.5 text-[13px] text-fg-muted">{t.description}</div>}
              </div>
              <button onClick={() => dismiss(t.id)} className="-m-1 rounded p-1 text-fg-subtle hover:bg-surface-2 hover:text-fg" aria-label="Dismiss">
                <X className="size-3.5" />
              </button>
            </div>
          );
        })}
      </div>
    </ToastContext.Provider>
  );
}
