// Formatting for people: times, numbers, enum values, model features and actors.

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" });
const dayFormat = new Intl.DateTimeFormat(undefined, { weekday: "short", day: "numeric", month: "short" });
const shortDateTime = new Intl.DateTimeFormat(undefined, { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
const relative = new Intl.RelativeTimeFormat(undefined, { numeric: "auto", style: "short" });
const integer = new Intl.NumberFormat(undefined, { maximumFractionDigits: 0 });

/** Formatting must never throw: a malformed value shows as a dash instead of breaking the screen. */
function safe(format: Intl.DateTimeFormat, date: Date): string {
  return Number.isNaN(date.getTime()) ? "–" : format.format(date);
}

export function formatDateTime(iso: string | null | undefined): string {
  return iso ? safe(dateTime, new Date(iso)) : "–";
}

export function formatShortDateTime(iso: string | null | undefined): string {
  return iso ? safe(shortDateTime, new Date(iso)) : "–";
}

/** A calendar day sent as YYYY-MM-DD; read as that day wherever the browser is, not as UTC midnight. */
export function parseDay(day: string): Date {
  const [y, m, d] = day.split("-").map(Number);
  return new Date(y ?? 1970, (m ?? 1) - 1, d ?? 1);
}

export function formatDay(day: string | null | undefined): string {
  return day ? safe(dayFormat, parseDay(day)) : "–";
}

/** Today as YYYY-MM-DD in UTC: the day the services use to decide what is "in the past". */
export function todayUtc(now = new Date()): string {
  return now.toISOString().slice(0, 10);
}

export function isOverdue(day: string | null | undefined, now = new Date()): boolean {
  return !!day && day < todayUtc(now);
}

const UNITS: [Intl.RelativeTimeFormatUnit, number][] = [
  ["year", 365 * 24 * 3600],
  ["month", 30 * 24 * 3600],
  ["week", 7 * 24 * 3600],
  ["day", 24 * 3600],
  ["hour", 3600],
  ["minute", 60],
];

/** "just now", "5 min. ago", "in 2 days". */
export function formatRelative(iso: string | null | undefined, now = Date.now()): string {
  if (!iso) return "–";
  const seconds = (new Date(iso).getTime() - now) / 1000;
  if (Number.isNaN(seconds)) return "–";
  const abs = Math.abs(seconds);
  if (abs < 45) return "just now";
  for (const [unit, size] of UNITS) {
    if (abs >= size || unit === "minute") {
      return relative.format(Math.round(seconds / size), unit);
    }
  }
  return "just now";
}

/** "2 h 14 min", "3 d 4 h", "45 s". */
export function formatDuration(ms: number): string {
  const s = Math.max(0, Math.round(ms / 1000));
  const d = Math.floor(s / 86400);
  const h = Math.floor((s % 86400) / 3600);
  const m = Math.floor((s % 3600) / 60);
  if (d > 0) return h > 0 ? `${d} d ${h} h` : `${d} d`;
  if (h > 0) return m > 0 ? `${h} h ${m} min` : `${h} h`;
  if (m > 0) return `${m} min`;
  return `${s} s`;
}

export function formatCount(n: number | null | undefined): string {
  return n == null ? "–" : integer.format(n);
}

export function formatScore(n: number | null | undefined): string {
  return n == null ? "–" : n.toFixed(2);
}

/** PENDING_APPROVAL -> "Pending approval". */
export function humanizeEnum(value: string): string {
  const text = value.replaceAll("_", " ").toLowerCase();
  return text.charAt(0).toUpperCase() + text.slice(1);
}

const SENSORS: Record<string, { name: string; unit: string }> = {
  vibration_rms_mm_s: { name: "Vibration", unit: "mm/s RMS" },
  bearing_temp_c: { name: "Bearing temperature", unit: "°C" },
  motor_current_a: { name: "Motor current", unit: "A" },
  hydraulic_pressure_bar: { name: "Hydraulic pressure", unit: "bar" },
  spindle_rpm: { name: "Spindle speed", unit: "rpm" },
};

const STATISTICS: Record<string, string> = {
  median_early: "median, first half of window",
  median_late: "median, second half of window",
  p10: "low end (10th percentile)",
  p90: "high end (90th percentile)",
  mean: "average",
  max: "maximum",
  min: "minimum",
};

const OTHER_FEATURES: Record<string, string> = {
  hour_sin: "Time of day",
  hour_cos: "Time of day",
  missing_fraction: "Missing readings",
};

export interface FeatureDescription {
  name: string;
  detail: string | null;
}

/** "bearing_temp_c__p90" -> { name: "Bearing temperature (°C)", detail: "high end (90th percentile)" }. */
export function describeFeature(feature: string): FeatureDescription {
  const [sensorKey, statKey] = feature.split("__");
  const sensor = sensorKey ? SENSORS[sensorKey] : undefined;
  if (sensor) {
    return {
      name: `${sensor.name} (${sensor.unit})`,
      detail: statKey ? (STATISTICS[statKey] ?? humanizeEnum(statKey).toLowerCase()) : null,
    };
  }
  return { name: OTHER_FEATURES[feature] ?? humanizeEnum(feature), detail: null };
}

export function sensorName(feature: string): string {
  const key = feature.split("__")[0] ?? feature;
  return SENSORS[key]?.name ?? describeFeature(feature).name;
}

/** Robust z-score as people read it: "+6.3σ". */
export function formatSigma(z: number): string {
  return `${z > 0 ? "+" : z < 0 ? "−" : ""}${Math.abs(z).toFixed(1)}σ`;
}

/** Service accounts are recorded as "system:<what>". */
export function formatActor(actor: string | null | undefined): string {
  if (!actor) return "–";
  if (actor.startsWith("system:")) return "ForgeFlow (automatic)";
  return actor;
}

export function initials(name: string): string {
  const parts = name.replace(/[^\p{L}\p{N}]+/gu, " ").trim().split(/\s+/);
  const letters = parts.length > 1 ? `${parts[0]?.[0] ?? ""}${parts[1]?.[0] ?? ""}` : (parts[0] ?? "").slice(0, 2);
  return letters.toUpperCase() || "?";
}

export function greeting(now = new Date()): string {
  const h = now.getHours();
  return h < 5 ? "Good evening" : h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening";
}

/** Hours from the reports (already rounded by the service): "–", "45 min", "6.5 h", "3.2 d". */
export function formatHours(hours: number | null | undefined): string {
  if (hours == null || !Number.isFinite(hours)) return "–";
  if (hours < 1) return `${Math.max(1, Math.round(hours * 60))} min`;
  if (hours < 48) return `${hours.toFixed(1).replace(/\.0$/, "")} h`;
  return `${(hours / 24).toFixed(1).replace(/\.0$/, "")} d`;
}

/** A 0..1 rate as a whole percentage; "–" when there was nothing to measure. */
export function formatRate(rate: number | null | undefined): string {
  return rate == null || !Number.isFinite(rate) ? "–" : `${Math.round(rate * 100)}%`;
}
