import * as Dropdown from "@radix-ui/react-dropdown-menu";
import { Check, type LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { cn } from "../lib/cn";
import { usePortalContainer } from "./Dialog";

/**
 * Dropdown menu. Non-modal on purpose: the modal variant locks scrolling by injecting a
 * <style> element, which the gateway's Content-Security-Policy does not allow.
 */
export function Menu({ trigger, children, align = "end" }: { trigger: ReactNode; children: ReactNode; align?: "start" | "end" }) {
  const container = usePortalContainer();
  return (
    <Dropdown.Root modal={false}>
      <Dropdown.Trigger asChild>{trigger}</Dropdown.Trigger>
      <Dropdown.Portal container={container}>
        <Dropdown.Content
          align={align}
          sideOffset={6}
          collisionPadding={8}
          className="z-50 min-w-56 rounded-xl border border-border bg-surface p-1.5 text-sm shadow-pop animate-fade-in"
        >
          {children}
        </Dropdown.Content>
      </Dropdown.Portal>
    </Dropdown.Root>
  );
}

const itemClass =
  "flex h-8 cursor-default select-none items-center gap-2.5 rounded-md px-2 text-fg outline-none data-[highlighted]:bg-surface-2 data-[disabled]:opacity-50 [&_svg]:size-4 [&_svg]:text-fg-muted";

export function MenuItem({ icon: Icon, children, onSelect, danger }: { icon?: LucideIcon; children: ReactNode; onSelect: () => void; danger?: boolean }) {
  return (
    <Dropdown.Item className={cn(itemClass, danger && "text-danger-text [&_svg]:text-danger-text")} onSelect={onSelect}>
      {Icon && <Icon aria-hidden />}
      {children}
    </Dropdown.Item>
  );
}

export function MenuRadioGroup({ value, onValueChange, children }: { value: string; onValueChange: (value: string) => void; children: ReactNode }) {
  return (
    <Dropdown.RadioGroup value={value} onValueChange={onValueChange}>
      {children}
    </Dropdown.RadioGroup>
  );
}

export function MenuRadioItem({ value, icon: Icon, children }: { value: string; icon?: LucideIcon; children: ReactNode }) {
  return (
    <Dropdown.RadioItem value={value} className={itemClass}>
      {Icon && <Icon aria-hidden />}
      <span className="flex-1">{children}</span>
      <Dropdown.ItemIndicator>
        <Check className="text-accent!" aria-hidden />
      </Dropdown.ItemIndicator>
    </Dropdown.RadioItem>
  );
}

export function MenuLabel({ children }: { children: ReactNode }) {
  return <Dropdown.Label className="px-2 pt-1.5 pb-1 text-xs font-medium text-fg-subtle">{children}</Dropdown.Label>;
}

export function MenuSeparator() {
  return <Dropdown.Separator className="-mx-1.5 my-1.5 h-px bg-border" />;
}
