import { Boxes, ChartColumn, CornerDownLeft, Factory, LayoutDashboard, type LucideIcon, Package, Search, SquareKanban, Wrench } from "lucide-react";
import { useMemo, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { useCases, useFleet } from "../api/queries";
import { STAGE_INFO } from "../lib/cases";
import { cn } from "../lib/cn";
import { useNativeDialog } from "../ui/Dialog";
import { Kbd } from "../ui/Misc";
import { STATUS } from "../ui/Pill";
import { caseHref } from "./navigation";

interface Item {
  id: string;
  group: "Go to" | "Machines" | "Open cases";
  label: string;
  hint?: string;
  keywords: string;
  icon: LucideIcon;
  href: string;
}

const PAGES: Item[] = [
  { id: "p-overview", group: "Go to", label: "Overview", hint: "What needs attention", keywords: "home dashboard overview", icon: LayoutDashboard, href: "/" },
  { id: "p-machines", group: "Go to", label: "Machines", hint: "Fleet health", keywords: "machines fleet health", icon: Factory, href: "/machines" },
  { id: "p-maintenance", group: "Go to", label: "Maintenance", hint: "Recommendations and work orders", keywords: "maintenance board recommendations work orders cases", icon: SquareKanban, href: "/maintenance" },
  { id: "p-assets", group: "Go to", label: "Assets", hint: "Machine register", keywords: "assets registry criticality", icon: Boxes, href: "/assets" },
  { id: "p-parts", group: "Go to", label: "Spare parts", hint: "Stock and reservations", keywords: "parts spare stock inventory store reorder", icon: Package, href: "/parts" },
  { id: "p-reports", group: "Go to", label: "Reports", hint: "Maintenance performance", keywords: "reports kpi mttr reliability performance technicians", icon: ChartColumn, href: "/reports" },
];

/** Jump anywhere by typing: pages, machines and open cases. Opened with Ctrl+K / ⌘K or "/". */
export function CommandPalette({ onClose }: { onClose: () => void }) {
  const { ref, handlers } = useNativeDialog(onClose);
  const navigate = useNavigate();
  const fleet = useFleet();
  const { activeCases } = useCases();
  const [text, setText] = useState("");
  const [index, setIndex] = useState(0);
  const list = useRef<HTMLUListElement>(null);

  const items = useMemo(() => {
    const machines: Item[] = (fleet.data ?? []).map((m) => ({
      id: `m-${m.machine_id}`,
      group: "Machines",
      label: m.machine_id,
      hint: `${STATUS[m.status]?.label ?? m.status} · ${m.facility_id}`,
      keywords: `${m.machine_id} ${m.facility_id} ${m.status}`.toLowerCase(),
      icon: Factory,
      href: `/machines/${encodeURIComponent(m.machine_id)}`,
    }));
    const cases: Item[] = activeCases.map((c) => ({
      id: `c-${c.id}`,
      group: "Open cases",
      label: `${c.machineId}: ${STAGE_INFO[c.stage].label}`,
      hint: c.workOrder?.assignee ?? c.summary,
      keywords: `${c.machineId} ${c.summary} ${c.workOrder?.assignee ?? ""} ${STAGE_INFO[c.stage].label}`.toLowerCase(),
      icon: Wrench,
      href: caseHref(c.id),
    }));
    const q = text.trim().toLowerCase();
    const all = [...PAGES, ...cases, ...machines];
    const matches = q ? all.filter((i) => q.split(/\s+/).every((word) => i.keywords.includes(word) || i.label.toLowerCase().includes(word))) : [...PAGES, ...cases.slice(0, 6)];
    return matches.slice(0, 40);
  }, [fleet.data, activeCases, text]);

  const selected = items[Math.min(index, items.length - 1)];

  function go(item: Item | undefined) {
    if (!item) return;
    onClose();
    navigate(item.href);
  }

  function move(delta: number) {
    const next = (index + delta + items.length) % Math.max(items.length, 1);
    setIndex(next);
    list.current?.querySelector(`[data-index="${next}"]`)?.scrollIntoView({ block: "nearest" });
  }

  let lastGroup = "";
  return (
    <dialog
      ref={ref}
      aria-label="Search"
      className="modal mx-auto mt-[12vh] w-[calc(100vw-2rem)] max-w-xl overflow-hidden rounded-2xl border border-border bg-surface p-0 shadow-pop"
      {...handlers}
    >
      <div className="flex items-center gap-3 border-b border-border px-4">
        <Search className="size-4 shrink-0 text-fg-subtle" aria-hidden />
        <input
          autoFocus
          value={text}
          onChange={(e) => {
            setText(e.target.value);
            setIndex(0);
          }}
          onKeyDown={(e) => {
            const keys: Record<string, (() => void) | undefined> = { ArrowDown: () => move(1), ArrowUp: () => move(-1), Enter: () => go(selected) };
            const action = keys[e.key];
            if (action) {
              e.preventDefault();
              action();
            }
          }}
          placeholder="Search machines, open cases or pages…"
          className="h-13 flex-1 bg-transparent text-[15px] text-fg outline-none placeholder:text-fg-subtle"
          role="combobox"
          aria-expanded
          aria-controls="palette-results"
          aria-activedescendant={selected ? `palette-${selected.id}` : undefined}
        />
        <Kbd>Esc</Kbd>
      </div>
      <ul ref={list} id="palette-results" role="listbox" className="max-h-[50vh] overflow-y-auto p-2 scrollbar-thin">
        {items.length === 0 && <li className="px-3 py-8 text-center text-sm text-fg-muted">Nothing matches “{text}”.</li>}
        {items.map((item, i) => {
          const header = item.group !== lastGroup ? item.group : null;
          lastGroup = item.group;
          return (
            <li key={item.id} role="presentation">
              {header && <div className="px-2 pt-2 pb-1 text-[11px] font-medium tracking-wide text-fg-subtle uppercase">{header}</div>}
              <div
                id={`palette-${item.id}`}
                role="option"
                aria-selected={item === selected}
                data-index={i}
                onPointerMove={() => setIndex(i)}
                onClick={() => go(item)}
                className={cn("flex cursor-pointer items-center gap-3 rounded-lg px-2.5 py-2", item === selected && "bg-surface-2")}
              >
                <item.icon className="size-4 shrink-0 text-fg-muted" aria-hidden />
                <span className={cn("truncate text-sm text-fg", item.group === "Machines" && "font-mono")}>{item.label}</span>
                {item.hint && <span className="truncate text-xs text-fg-subtle">{item.hint}</span>}
                {item === selected && <CornerDownLeft className="ml-auto size-3.5 shrink-0 text-fg-subtle" aria-hidden />}
              </div>
            </li>
          );
        })}
      </ul>
    </dialog>
  );
}
