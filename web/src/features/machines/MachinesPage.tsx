import { ArrowRight, Factory } from "lucide-react";
import { useMemo, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { useAssets, useCases, useFleet } from "../../api/queries";
import type { HealthStatus, MachineHealth } from "../../api/types";
import { ScoreMeter } from "../../charts/Figures";
import { type Case, STAGE_INFO } from "../../lib/cases";
import { describeFeature, formatSigma } from "../../lib/format";
import { useOpenCase } from "../../layout/navigation";
import { Card, PageHeader } from "../../ui/Card";
import { SearchInput, Segmented, Select } from "../../ui/Form";
import { Mono, RelativeTime } from "../../ui/Misc";
import { Pill, StatusPill } from "../../ui/Pill";
import { EmptyState, ErrorState, SkeletonRows } from "../../ui/States";

type Filter = "ALL" | HealthStatus;
const FILTERS: Filter[] = ["ALL", "AT_RISK", "WATCH", "HEALTHY", "UNKNOWN"];
const LABEL: Record<Filter, string> = { ALL: "All", AT_RISK: "At risk", WATCH: "Watch", HEALTHY: "Healthy", UNKNOWN: "No data" };
const SEVERITY: Record<HealthStatus, number> = { AT_RISK: 0, WATCH: 1, UNKNOWN: 2, HEALTHY: 3 };

/** Worst first, and within a status the machine closest to (or furthest past) its threshold first. */
export function byConcern(a: MachineHealth, b: MachineHealth): number {
  const ratio = (m: MachineHealth) => (m.score != null && m.threshold ? m.score / m.threshold : -1);
  return SEVERITY[a.status] - SEVERITY[b.status] || ratio(b) - ratio(a) || a.machine_id.localeCompare(b.machine_id);
}

export function MachinesPage() {
  const fleet = useFleet();
  const assets = useAssets();
  const { activeCases } = useCases();
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const openCase = useOpenCase();
  const [text, setText] = useState("");
  const requested = params.get("status") as Filter | null;
  const filter: Filter = requested && FILTERS.includes(requested) ? requested : "ALL";
  const facility = params.get("facility") ?? "";

  const machines = useMemo(() => fleet.data ?? [], [fleet.data]);
  const names = useMemo(() => new Map((assets.data ?? []).map((a) => [a.machine_id, a.name])), [assets.data]);
  const openCaseFor = useMemo(() => {
    const map = new Map<string, Case>();
    for (const c of activeCases) if (!map.has(c.machineId)) map.set(c.machineId, c);
    return map;
  }, [activeCases]);
  const facilities = [...new Set(machines.map((m) => m.facility_id))].sort();

  function setParam(key: string, value: string) {
    const next = new URLSearchParams(params);
    if (value && value !== "ALL") next.set(key, value);
    else next.delete(key);
    setParams(next, { replace: true });
  }

  const inFacility = machines.filter((m) => !facility || m.facility_id === facility);
  const q = text.trim().toLowerCase();
  const rows = inFacility
    .filter((m) => filter === "ALL" || m.status === filter)
    .filter((m) => !q || [m.machine_id, names.get(m.machine_id) ?? "", m.facility_id, m.reason].join(" ").toLowerCase().includes(q))
    .sort(byConcern);

  return (
    <>
      <PageHeader
        title="Machines"
        description="Health of every machine, as judged by the anomaly model (or by static limits when no model has seen it yet). Open one to see how it got there."
      />
      <div className="mb-4 flex flex-wrap items-center gap-3">
        <Segmented<Filter>
          label="Health"
          value={filter}
          onChange={(v) => setParam("status", v)}
          options={FILTERS.map((f) => ({ value: f, label: LABEL[f], count: f === "ALL" ? inFacility.length : inFacility.filter((m) => m.status === f).length }))}
        />
        {facilities.length > 1 && (
          <Select value={facility} onChange={(e) => setParam("facility", e.target.value)} aria-label="Facility" className="w-48">
            <option value="">All facilities</option>
            {facilities.map((f) => (
              <option key={f} value={f}>
                {f}
              </option>
            ))}
          </Select>
        )}
        <SearchInput value={text} onChange={(e) => setText(e.target.value)} placeholder="Search machine, name or reason" aria-label="Search machines" className="w-72 max-w-full" />
      </div>
      <Card className="overflow-hidden">
        {fleet.error ? (
          <ErrorState error={fleet.error} onRetry={() => void fleet.refetch()} />
        ) : fleet.isPending ? (
          <SkeletonRows rows={8} className="p-5" />
        ) : rows.length === 0 ? (
          <EmptyState icon={Factory} title={machines.length === 0 ? "No machine has reported yet" : "No machine matches"}>
            {machines.length === 0 ? "Machines appear here as soon as their telemetry arrives." : "Try another filter or search."}
          </EmptyState>
        ) : (
          <div className="relative overflow-x-auto scrollbar-thin">
            <table className="w-full text-sm">
              <thead className="border-b border-border bg-surface-2/60 text-left text-xs text-fg-muted">
                <tr>
                  <th className="px-5 py-2.5 font-medium">Machine</th>
                  <th className="px-3 py-2.5 font-medium">Health</th>
                  <th className="px-3 py-2.5 font-medium">Anomaly score</th>
                  <th className="px-3 py-2.5 font-medium">Biggest deviation</th>
                  <th className="px-3 py-2.5 font-medium">Open case</th>
                  <th className="px-3 py-2.5 font-medium">Assessed</th>
                  <th className="px-5 py-2.5">
                    <span className="sr-only">Open</span>
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {rows.map((m) => {
                  const href = `/machines/${encodeURIComponent(m.machine_id)}`;
                  const top = m.top_contributors[0];
                  const c = openCaseFor.get(m.machine_id);
                  return (
                    <tr key={m.machine_id} onClick={() => navigate(href)} className="group cursor-pointer hover:bg-surface-2/50">
                      <td className="px-5 py-3">
                        <Link to={href} onClick={(e) => e.stopPropagation()} className="font-semibold text-fg hover:underline">
                          <Mono>{m.machine_id}</Mono>
                        </Link>
                        <div className="max-w-56 truncate text-xs text-fg-muted">{[names.get(m.machine_id), m.facility_id].filter(Boolean).join(" · ")}</div>
                      </td>
                      <td className="px-3 py-3">
                        <StatusPill value={m.status} />
                        <div className="mt-1 text-xs text-fg-subtle" title={m.model_version ? `Model version ${m.model_version}` : undefined}>
                          {m.source === "MODEL" ? "Anomaly model" : m.source === "RULES" ? "Static limits" : "No assessment"}
                        </div>
                      </td>
                      <td className="px-3 py-3">
                        <ScoreMeter score={m.score} threshold={m.threshold} />
                      </td>
                      <td className="max-w-64 px-3 py-3">
                        {top ? (
                          <>
                            <div className="truncate text-[13px] text-fg">{describeFeature(top.feature).name}</div>
                            <div className="tabular text-xs text-fg-muted">{formatSigma(top.robust_z)} from normal</div>
                          </>
                        ) : (
                          <span className="line-clamp-2 text-xs text-fg-muted">{m.reason}</span>
                        )}
                      </td>
                      <td className="px-3 py-3">
                        {c ? (
                          <button
                            type="button"
                            onClick={(e) => {
                              e.stopPropagation();
                              openCase(c.id);
                            }}
                            className="rounded-md"
                          >
                            <Pill tone={STAGE_INFO[c.stage].tone} dot className="hover:ring-border-strong">
                              {STAGE_INFO[c.stage].label}
                            </Pill>
                          </button>
                        ) : (
                          <span className="text-xs text-fg-subtle">None</span>
                        )}
                      </td>
                      <td className="px-3 py-3 text-xs text-fg-muted">
                        <RelativeTime iso={m.assessed_at} plain />
                      </td>
                      <td className="px-5 py-3 text-right">
                        <ArrowRight className="ml-auto size-4 text-fg-subtle transition-transform group-hover:translate-x-0.5 group-hover:text-fg-muted" aria-hidden />
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </Card>
    </>
  );
}
