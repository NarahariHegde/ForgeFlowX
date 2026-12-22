import { X } from "lucide-react";
import { type ReactNode, createContext, useContext, useEffect, useId, useRef, useState } from "react";
import { cn } from "../lib/cn";
import { Button } from "./Button";

/**
 * Overlays are native <dialog> elements: the browser gives them the top layer, a focus trap,
 * Escape to close and an inert page behind, with no script-injected styles (the gateway's
 * Content-Security-Policy allows none). Popups opened inside one (tooltips, menus) must be
 * portalled into it, or they would sit below the top layer: this context says where.
 */
const PortalContainer = createContext<HTMLElement | null>(null);

export function usePortalContainer(): HTMLElement | undefined {
  return useContext(PortalContainer) ?? undefined;
}

interface OverlayProps {
  onClose: () => void;
  title: ReactNode;
  description?: ReactNode;
  children: ReactNode;
  footer?: ReactNode;
  className?: string;
}

export function useNativeDialog(onClose: () => void) {
  const ref = useRef<HTMLDialogElement>(null);
  const [element, setElement] = useState<HTMLDialogElement | null>(null);
  const pressedOnBackdrop = useRef(false);

  useEffect(() => {
    const dialog = ref.current;
    if (dialog && !dialog.open) dialog.showModal();
    setElement(dialog);
    return () => dialog?.close();
  }, []);

  return {
    ref,
    element,
    handlers: {
      onCancel: (event: React.SyntheticEvent) => {
        event.preventDefault(); // the parent decides; it unmounts the dialog
        onClose();
      },
      // Close on a click on the backdrop only, not when a text selection ends outside the panel.
      onPointerDown: (event: React.PointerEvent) => {
        pressedOnBackdrop.current = event.target === event.currentTarget;
      },
      onClick: (event: React.MouseEvent) => {
        if (pressedOnBackdrop.current && event.target === event.currentTarget) onClose();
        pressedOnBackdrop.current = false;
      },
    },
  };
}

/** A centred dialog for one decision or one form. Rendered while open; unmount it to close. */
export function Modal({ onClose, title, description, children, footer, className, size = "md" }: OverlayProps & { size?: "sm" | "md" | "lg" }) {
  const { ref, element, handlers } = useNativeDialog(onClose);
  const titleId = useId();
  const descriptionId = useId();
  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      aria-describedby={description ? descriptionId : undefined}
      className={cn(
        "modal m-auto w-[calc(100vw-2rem)] rounded-2xl border border-border bg-surface p-0 shadow-pop",
        size === "sm" && "max-w-md",
        size === "md" && "max-w-lg",
        size === "lg" && "max-w-2xl",
        className,
      )}
      {...handlers}
    >
      <PortalContainer.Provider value={element}>
        <div className="flex max-h-[calc(100dvh-4rem)] flex-col">
          <header className="flex items-start justify-between gap-4 border-b border-border px-6 pt-5 pb-4">
            <div className="min-w-0">
              <h2 id={titleId} className="text-base font-semibold text-fg">
                {title}
              </h2>
              {description && (
                <p id={descriptionId} className="mt-1 text-sm text-fg-muted">
                  {description}
                </p>
              )}
            </div>
            <Button variant="ghost" size="icon-sm" onClick={onClose} aria-label="Close" className="-mr-2 -mt-1">
              <X />
            </Button>
          </header>
          <div className="min-h-0 flex-1 overflow-y-auto px-6 py-5 scrollbar-thin">{children}</div>
          {footer && <footer className="flex flex-wrap items-center justify-end gap-2 border-t border-border bg-surface-2/60 px-6 py-3.5">{footer}</footer>}
        </div>
      </PortalContainer.Provider>
    </dialog>
  );
}

/** A panel from the right edge, for looking at one thing in detail without leaving the list. */
export function Sheet({ onClose, title, description, children, footer, className, headerExtra }: OverlayProps & { headerExtra?: ReactNode }) {
  const { ref, element, handlers } = useNativeDialog(onClose);
  const titleId = useId();
  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      className={cn(
        "sheet fixed inset-y-0 right-0 left-auto m-0 h-dvh max-h-dvh w-[min(760px,100vw)] border-l border-border bg-bg p-0 shadow-pop",
        className,
      )}
      {...handlers}
    >
      <PortalContainer.Provider value={element}>
        <div className="flex h-full flex-col">
          <header className="border-b border-border bg-surface px-6 pt-5 pb-4">
            <div className="flex items-start justify-between gap-4">
              <div className="min-w-0 flex-1">
                <h2 id={titleId} className="text-base font-semibold text-fg">
                  {title}
                </h2>
                {description && <div className="mt-1 text-sm text-fg-muted">{description}</div>}
              </div>
              <Button variant="ghost" size="icon-sm" onClick={onClose} aria-label="Close" className="-mr-2 -mt-1">
                <X />
              </Button>
            </div>
            {headerExtra}
          </header>
          <div className="min-h-0 flex-1 overflow-y-auto scrollbar-thin">{children}</div>
          {footer && <footer className="border-t border-border bg-surface px-6 py-3.5">{footer}</footer>}
        </div>
      </PortalContainer.Provider>
    </dialog>
  );
}
