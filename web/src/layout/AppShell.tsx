import {
  Boxes,
  ChartColumn,
  ChevronsUpDown,
  Factory,
  LayoutDashboard,
  LogOut,
  type LucideIcon,
  Menu as MenuIcon,
  Monitor,
  Moon,
  Package,
  Search,
  SquareKanban,
  Sun,
  X,
} from "lucide-react";
import { type ReactNode, useEffect, useState } from "react";
import { NavLink, useLocation, useSearchParams } from "react-router-dom";
import { useAssets, useFleet, useParts, useRecommendationSummary } from "../api/queries";
import { ROLE_INFO, VIEWER_INFO, platformRoles, useSession } from "../auth";
import { CaseDrawer } from "../features/maintenance/CaseDrawer";
import { cn } from "../lib/cn";
import { type ThemePreference, setTheme, useTheme } from "../lib/theme";
import { Button } from "../ui/Button";
import { Menu, MenuItem, MenuLabel, MenuRadioGroup, MenuRadioItem, MenuSeparator } from "../ui/Menu";
import { Avatar, Kbd, isMac } from "../ui/Misc";
import { Tooltip } from "../ui/Tooltip";
import { CommandPalette } from "./CommandPalette";
import { LiveStatus } from "./LiveStatus";
import { NotificationsMenu } from "./Notifications";
import { CASE_PARAM } from "./navigation";

interface NavItem {
  to: string;
  label: string;
  icon: LucideIcon;
  description: string;
  badge?: { count: number; tone: "warning" | "danger"; label: string };
}

function useNavItems(): NavItem[] {
  const fleet = useFleet();
  const recommendations = useRecommendationSummary();
  const assets = useAssets();
  const atRisk = fleet.data?.filter((m) => m.status === "AT_RISK").length ?? 0;
  const pending = recommendations.data?.by_status.PENDING_APPROVAL ?? 0;
  const discovered = assets.data?.filter((a) => a.lifecycle === "DISCOVERED").length ?? 0;
  const lowStock = useParts("", true).data?.length ?? 0;
  return [
    { to: "/", label: "Overview", icon: LayoutDashboard, description: "What needs attention now" },
    {
      to: "/machines",
      label: "Machines",
      icon: Factory,
      description: "Health of every machine",
      badge: atRisk ? { count: atRisk, tone: "danger", label: `${atRisk} at risk` } : undefined,
    },
    {
      to: "/maintenance",
      label: "Maintenance",
      icon: SquareKanban,
      description: "Recommendations and work orders",
      badge: pending ? { count: pending, tone: "warning", label: `${pending} awaiting a decision` } : undefined,
    },
    {
      to: "/assets",
      label: "Assets",
      icon: Boxes,
      description: "Machine register and criticality",
      badge: discovered ? { count: discovered, tone: "warning", label: `${discovered} to confirm` } : undefined,
    },
    {
      to: "/parts",
      label: "Spare parts",
      icon: Package,
      description: "Stock, reservations and reorders",
      badge: lowStock ? { count: lowStock, tone: "warning", label: `${lowStock} low on stock` } : undefined,
    },
    { to: "/reports", label: "Reports", icon: ChartColumn, description: "Maintenance performance over time" },
  ];
}

function Brand() {
  return (
    <div className="flex items-center gap-2.5 px-2">
      <span className="grid size-8 place-items-center rounded-lg bg-gradient-to-br from-accent to-[#7c5cf0] text-white shadow-xs" aria-hidden>
        <svg viewBox="0 0 24 24" className="size-4.5" fill="none" stroke="currentColor" strokeWidth={2.2} strokeLinecap="round" strokeLinejoin="round">
          <path d="M4 17l5-5 4 4 7-8" />
          <path d="M15 8h5v5" />
        </svg>
      </span>
      <div className="leading-tight">
        <p className="text-sm font-semibold tracking-tight text-fg">ForgeFlow</p>
        <p className="text-[11px] text-fg-subtle">Predictive maintenance</p>
      </div>
    </div>
  );
}

function Sidebar({ onNavigate }: { onNavigate?: () => void }) {
  const items = useNavItems();
  return (
    <div className="flex h-full flex-col">
      <div className="flex h-16 items-center px-3">
        <Brand />
      </div>
      <nav aria-label="Main" className="flex-1 space-y-0.5 px-3 py-2">
        {items.map((item) => (
          <NavLink
            key={item.to}
            to={item.to}
            end={item.to === "/"}
            onClick={onNavigate}
            className={({ isActive }) =>
              cn(
                "group flex h-9 items-center gap-3 rounded-lg px-2.5 text-sm font-medium text-fg-muted transition-colors hover:bg-surface-2 hover:text-fg",
                isActive && "bg-surface text-fg shadow-xs ring-1 ring-border hover:bg-surface",
              )
            }
          >
            {({ isActive }) => (
              <>
                <item.icon className={cn("size-4 shrink-0", isActive ? "text-accent" : "text-fg-subtle group-hover:text-fg-muted")} aria-hidden />
                <span className="flex-1 truncate">{item.label}</span>
                {item.badge && (
                  <Tooltip content={item.badge.label} side="right">
                    <span
                      className={cn(
                        "tabular grid h-5 min-w-5 place-items-center rounded-full px-1.5 text-[11px] font-semibold",
                        item.badge.tone === "danger" ? "bg-danger-subtle text-danger-text" : "bg-warning-subtle text-warning-text",
                      )}
                    >
                      {item.badge.count}
                      <span className="sr-only"> ({item.badge.label})</span>
                    </span>
                  </Tooltip>
                )}
              </>
            )}
          </NavLink>
        ))}
      </nav>
      <div className="border-t border-border p-3">
        <UserMenu />
      </div>
    </div>
  );
}

const THEMES: { value: ThemePreference; label: string; icon: LucideIcon }[] = [
  { value: "light", label: "Light", icon: Sun },
  { value: "dark", label: "Dark", icon: Moon },
  { value: "system", label: "Match system", icon: Monitor },
];

function UserMenu() {
  const { displayName, username, roles, signOut } = useSession();
  const { preference } = useTheme();
  const mine = platformRoles(roles);
  const roleLabel = mine.length ? mine.map((r) => ROLE_INFO[r].label).join(", ") : VIEWER_INFO.label;
  return (
    <Menu
      align="start"
      trigger={
        <button type="button" className="flex w-full items-center gap-2.5 rounded-lg p-1.5 text-left hover:bg-surface-2" aria-label="Account and settings">
          <Avatar name={displayName} />
          <span className="min-w-0 flex-1">
            <span className="block truncate text-sm font-medium text-fg">{displayName}</span>
            <span className="block truncate text-xs text-fg-muted">{roleLabel}</span>
          </span>
          <ChevronsUpDown className="size-4 shrink-0 text-fg-subtle" aria-hidden />
        </button>
      }
    >
      <div className="px-2 pt-1.5 pb-2">
        <p className="text-sm font-medium text-fg">{displayName}</p>
        <p className="text-xs text-fg-muted">Signed in as {username}</p>
        <ul className="mt-2 space-y-1">
          {(mine.length ? mine.map((r) => ROLE_INFO[r]) : [VIEWER_INFO]).map((info) => (
            <li key={info.label} className="text-xs text-fg-muted">
              <span className="font-medium text-fg">{info.label}</span>: {info.duty}
            </li>
          ))}
        </ul>
      </div>
      <MenuSeparator />
      <MenuLabel>Appearance</MenuLabel>
      <MenuRadioGroup value={preference} onValueChange={(v) => setTheme(v as ThemePreference)}>
        {THEMES.map((t) => (
          <MenuRadioItem key={t.value} value={t.value} icon={t.icon}>
            {t.label}
          </MenuRadioItem>
        ))}
      </MenuRadioGroup>
      <MenuSeparator />
      <MenuItem icon={LogOut} onSelect={() => void signOut()}>
        Sign out
      </MenuItem>
    </Menu>
  );
}

function ThemeButton() {
  const { resolved } = useTheme();
  const next = resolved === "dark" ? "light" : "dark";
  return (
    <Tooltip content={`Switch to ${next} theme`} side="bottom">
      <Button variant="ghost" size="icon-sm" onClick={() => setTheme(next)} aria-label={`Switch to ${next} theme`}>
        {resolved === "dark" ? <Sun /> : <Moon />}
      </Button>
    </Tooltip>
  );
}

/** The frame of every page: navigation, search, live status, and the case drawer that can open over any page. */
export function AppShell({ children }: { children: ReactNode }) {
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [navOpen, setNavOpen] = useState(false);
  const [params, setParams] = useSearchParams();
  const location = useLocation();
  const openCase = params.get(CASE_PARAM);

  useEffect(() => {
    function onKey(event: KeyboardEvent) {
      const target = event.target as HTMLElement | null;
      const typing = target?.closest("input, textarea, select, [contenteditable=true]");
      if ((event.key === "k" && (event.metaKey || event.ctrlKey)) || (event.key === "/" && !typing)) {
        event.preventDefault();
        setPaletteOpen(true);
      }
      if (event.key === "Escape") setNavOpen(false);
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  useEffect(() => setNavOpen(false), [location.pathname]);

  function closeCase() {
    const next = new URLSearchParams(params);
    next.delete(CASE_PARAM);
    setParams(next, { replace: true });
  }

  return (
    <div className="min-h-dvh lg:grid lg:grid-cols-[248px_minmax(0,1fr)]">
      <a href="#main" className="sr-only focus:not-sr-only focus:fixed focus:top-3 focus:left-3 focus:z-50 focus:rounded-md focus:bg-surface focus:px-3 focus:py-2 focus:shadow-pop">
        Skip to content
      </a>
      <aside className="sticky top-0 hidden h-dvh border-r border-border bg-bg lg:block">
        <Sidebar />
      </aside>

      {navOpen && (
        <div className="fixed inset-0 z-40 lg:hidden">
          <button className="absolute inset-0 bg-[rgb(8_11_16/0.42)]" aria-label="Close navigation" onClick={() => setNavOpen(false)} />
          <aside className="absolute inset-y-0 left-0 w-72 border-r border-border bg-bg shadow-pop animate-fade-in">
            <Button variant="ghost" size="icon-sm" className="absolute top-4 right-3" onClick={() => setNavOpen(false)} aria-label="Close navigation">
              <X />
            </Button>
            <Sidebar onNavigate={() => setNavOpen(false)} />
          </aside>
        </div>
      )}

      <div className="flex min-w-0 flex-col">
        <header className="sticky top-0 z-30 flex h-16 items-center gap-3 border-b border-border bg-bg/85 px-4 backdrop-blur-md sm:px-6 lg:px-8">
          <Button variant="ghost" size="icon-sm" className="lg:hidden" onClick={() => setNavOpen(true)} aria-label="Open navigation">
            <MenuIcon />
          </Button>
          <button
            type="button"
            onClick={() => setPaletteOpen(true)}
            className="flex h-9 w-full min-w-0 max-w-md items-center gap-2.5 rounded-lg border border-border bg-surface px-3 text-sm text-fg-subtle shadow-xs transition-colors hover:border-border-strong hover:text-fg-muted"
          >
            <Search className="size-4" aria-hidden />
            <span className="flex-1 truncate text-left">Search machines, cases, pages…</span>
            <span className="hidden items-center gap-1 sm:flex">
              <Kbd>{isMac ? "⌘" : "Ctrl"}</Kbd>
              <Kbd>K</Kbd>
            </span>
          </button>
          <div className="ml-auto flex items-center gap-1">
            <LiveStatus />
            <NotificationsMenu />
            <ThemeButton />
          </div>
        </header>
        <main id="main" className="mx-auto w-full max-w-[1400px] flex-1 px-4 py-6 sm:px-6 lg:px-8 lg:py-8">
          {children}
        </main>
      </div>

      {paletteOpen && <CommandPalette onClose={() => setPaletteOpen(false)} />}
      {openCase && <CaseDrawer key={openCase} caseId={openCase} onClose={closeCase} />}
    </div>
  );
}
