import { useSyncExternalStore } from "react";

export type ThemePreference = "light" | "dark" | "system";

const STORAGE_KEY = "forgeflow.theme";
const media = typeof window !== "undefined" ? window.matchMedia("(prefers-color-scheme: dark)") : null;
const listeners = new Set<() => void>();

function stored(): ThemePreference {
  try {
    const value = localStorage.getItem(STORAGE_KEY);
    return value === "light" || value === "dark" ? value : "system";
  } catch {
    return "system";
  }
}

let preference: ThemePreference = typeof window !== "undefined" ? stored() : "system";

function resolved(): "light" | "dark" {
  return preference === "system" ? (media?.matches ? "dark" : "light") : preference;
}

function apply() {
  document.documentElement.dataset.theme = resolved();
  listeners.forEach((listener) => listener());
}

/** Called once before the first render, so the page never flashes in the wrong theme. */
export function initTheme() {
  apply();
  media?.addEventListener("change", () => preference === "system" && apply());
}

export function setTheme(next: ThemePreference) {
  preference = next;
  try {
    if (next === "system") localStorage.removeItem(STORAGE_KEY);
    else localStorage.setItem(STORAGE_KEY, next);
  } catch {
    // storage may be unavailable (private mode); the choice then lasts for this page only
  }
  apply();
}

export function useTheme(): { preference: ThemePreference; resolved: "light" | "dark" } {
  const subscribe = (listener: () => void) => {
    listeners.add(listener);
    return () => listeners.delete(listener);
  };
  const pref = useSyncExternalStore(subscribe, () => preference, () => "system" as const);
  const res = useSyncExternalStore(subscribe, resolved, () => "light" as const);
  return { preference: pref, resolved: res };
}
