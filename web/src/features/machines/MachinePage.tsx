import { ArrowLeft, ArrowRight, ClipboardList, Pencil, SearchX } from "lucide-react";
import { useMemo } from "react";
import { Link, useParams, useSearchParams } from "react-router-dom";
import { isApiError } from "../../api/client";
import { useAssets, useFleet, useRecommendations, useScores, useWorkOrders } from "../../api/queries";
import type { MachineHealth } from "../../api/types";
import { canEditAssets, useSession } from "../../auth";
import { ContributorBars, ScoreMeter } from "../../charts/Figures";
import { ScoreTrend } from "../../charts/ScoreTrend";
import { ACTIVE_STAGES, type Case, STAGE_INFO, headlineOf, mergeCases, nextStepOf, progressOf } from "../../lib/cases";
import { PRIORITY_FOR } from "../../lib/assets";
import { formatActor, formatDateTime } from "../../lib/format";
import { useOpenCase } from "../../layout/navigation";
import { Button, buttonVariants } from "../../ui/Button";
import { Card, CardBody, CardHeader, Fact } from "../../ui/Card";
import { Segmented } from "../../ui/Form";
import { Mono, RelativeTime } from "../../ui/Misc";
import { CriticalityPill, Pill, PriorityLabel, StatusPill } from "../../ui/Pill";
import { ProgressBar } from "../../ui/Progress";
import { EmptyState, ErrorState, Skeleton, SkeletonRows } from "../../ui/States";

/** Windows are 30 minutes of machine time, so a range is a number of windows. */
const RANGES = [
  { value: "1d", label: "1 day", limit: 48 },
  { value: "3d", label: "3 days", limit: 144 },
  { value: "7d", label: "7 days", limit: 336 },
  { value: "30d", label: "30 days", limit: 1440 },
] as const;
type Range = (typeof RANGES)[number]["value"];

export function MachinePage() {
  const { machineId = "" } = useParams();
  const fleet = useFleet();
  const machine = fleet.data?.find((m) => m.machine_id === machineId);

  if (fleet.error) return <ErrorState error={fleet.error} onRetry={() => void fleet.refetch()} />;
  if (fleet.isPending) {
    return (
      <>
        <Skeleton className="mb-2 h-4 w-24" />
        <Skeleton className="mb-6 h-7 w-64" />
        <Skeleton className="h-80 w-full" />
      </>
    );
  }
  if (!machine) {
    return (
      <Card>
        <EmptyState
          icon={SearchX}
          title={<>No machine called <Mono>{machineId}</Mono></>}
          action={
            <Link to="/machines" className={buttonVariants({ variant: "secondary" })}>
              <ArrowLeft className="size-4" aria-hidden /> All machines
            </Link>
          }
        >
          It has not reported any telemetry, or the link is mistyped.
        </EmptyState>
      </Card>
    );
  }
  return <MachineDetail machine={machine} />;
}

function MachineDetail({ machine }: { machine: MachineHealth }) {
  const id = machine.machine_id;
  const [params, setParams] = useSearchParams();
  const range: Range = RANGES.find((r) => r.value === params.get("range"))?.value ?? "3d";
  const limit = RANGES.find((r) => r.value === range)!.limit;
  const scores = useScores(id, limit);
  const asset = useAssets().data?.find((a) => a.machine_id === id);
  const recommendations = useRecommendations({ machineId: id, limit: 100 });
  const workOrders = useWorkOrders({ machineId: id, sort: "RECENT", limit: 100 });
  const { roles } = useSession();
  const openCase = useOpenCase();

  const cases = useMemo(
    () => mergeCases(recommendations.data ?? [], workOrders.data ?? []).sort((a, b) => b.openedAt.localeCompare(a.openedAt)),
    [recommendations.data, workOrders.data],
  );
  const open = cases.find((c) => ACTIVE_STAGES.includes(c.stage));

  function setRange(next: Range) {
    const p = new URLSearchParams(params);
    p.set("range", next);
    setParams(p, { replace: true });
  }

  return (
    <>
      <Link to="/machines" className="mb-3 inline-flex items-center gap-1 text-xs font-medium text-fg-muted hover:text-fg">
        <ArrowLeft className="size-3.5" aria-hidden /> Machines
      </Link>
      <div className="mb-6 flex flex-wrap items-start justify-between gap-4">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-3">
            <h1 className="font-mono text-xl font-semibold tracking-tight text-fg">{id}</h1>
            <StatusPill value={machine.status} />
          </div>
          <p className="mt-1 text-sm text-fg-muted">
            {[asset?.name, machine.facility_id].filter(Boolean).join(" · ")} · assessed <RelativeTime iso={machine.assessed_at} /> by{" "}
            {machine.source === "MODEL" ? `anomaly model ${machine.model_version ?? ""}` : machine.source === "RULES" ? "static sensor limits" : "nothing yet"}
          </p>
        </div>
      </div>

      {open && <OpenCaseBanner c={open} onOpen={() => openCase(open.id)} />}

      <div className="grid grid-cols-1 gap-6 xl:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]">
        <Card>
          <CardHeader
            title="Anomaly score over time"
            description="One point per 30-minute window. Above the dashed threshold the window counts as anomalous; a lasting pattern raises an alarm."
            actions={<Segmented<Range> label="Time range" value={range} onChange={setRange} options={RANGES.map((r) => ({ value: r.value, label: r.label }))} />}
          />
          <CardBody>
            {isApiError(scores.error, 404) ? (
              <EmptyState icon={SearchX} title="No score history">
                This machine has not been scored by the anomaly model yet.
              </EmptyState>
            ) : scores.error ? (
              <ErrorState error={scores.error} onRetry={() => void scores.refetch()} />
            ) : (
              <ScoreTrend points={scores.data ?? []} loading={scores.isPending || scores.isPlaceholderData} />
            )}
          </CardBody>
        </Card>

        <div className="space-y-6">
          <Card>
            <CardHeader title="Current assessment" description={machine.assessed_at ? formatDateTime(machine.assessed_at) : undefined} />
            <CardBody className="space-y-4">
              <ScoreMeter score={machine.score} threshold={machine.threshold} />
              <p className="text-sm text-fg">{machine.reason}</p>
              <div>
                <p className="mb-2 text-xs font-medium text-fg-muted">What deviates from normal</p>
                <ContributorBars contributors={machine.top_contributors} />
              </div>
            </CardBody>
          </Card>

          <Card>
            <CardHeader
              title="Asset"
              actions={
                asset &&
                canEditAssets(roles) &&
                asset.lifecycle !== "RETIRED" && (
                  <Link to={`/assets?edit=${encodeURIComponent(id)}`} className={buttonVariants({ variant: "ghost", size: "sm" })}>
                    <Pencil className="size-3.5" aria-hidden /> {asset.lifecycle === "DISCOVERED" ? "Confirm" : "Edit"}
                  </Link>
                )
              }
            />
            <CardBody>
              {asset ? (
                <dl className="grid grid-cols-2 gap-x-4 gap-y-3">
                  <Fact label="Name">{asset.name ?? "–"}</Fact>
                  <Fact label="Facility">{asset.facility_id}</Fact>
                  <Fact label="Criticality">
                    <CriticalityPill value={asset.criticality} />
                  </Fact>
                  <Fact label="New work gets">
                    <PriorityLabel priority={PRIORITY_FOR[asset.criticality]} /> <span className="text-xs text-fg-muted">priority</span>
                  </Fact>
                  <Fact label="Lifecycle">
                    <StatusPill value={asset.lifecycle} />
                  </Fact>
                  <Fact label="Changed">
                    <RelativeTime iso={asset.updated_at} />
                    <span className="block truncate text-xs text-fg-muted">by {formatActor(asset.updated_by)}</span>
                  </Fact>
                </dl>
              ) : (
                <p className="text-sm text-fg-muted">Not in the asset register yet; it is added when the registry sees the machine's first telemetry.</p>
              )}
            </CardBody>
          </Card>
        </div>
      </div>

      <Card className="mt-6">
        <CardHeader title="Maintenance history" description="Every recommendation for this machine and what came of it, newest first" />
        {recommendations.error || workOrders.error ? (
          <ErrorState
            error={recommendations.error ?? workOrders.error}
            onRetry={() => {
              void recommendations.refetch();
              void workOrders.refetch();
            }}
          />
        ) : recommendations.isPending || workOrders.isPending ? (
          <SkeletonRows rows={3} className="px-5 pb-5" />
        ) : cases.length === 0 ? (
          <EmptyState icon={ClipboardList} title="No maintenance yet">
            A case opens here when the anomaly model raises an alarm for this machine.
          </EmptyState>
        ) : (
          <ul className="divide-y divide-border border-t border-border">
            {cases.map((c) => (
              <li key={c.id}>
                <button type="button" onClick={() => openCase(c.id)} className="grid w-full grid-cols-1 gap-x-6 gap-y-2 px-5 py-3.5 text-left hover:bg-surface-2/60 md:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)_auto] md:items-center">
                  <span className="min-w-0">
                    <span className="flex items-center gap-2">
                      <Pill tone={STAGE_INFO[c.stage].tone} dot>
                        {STAGE_INFO[c.stage].label}
                      </Pill>
                      {c.priority && <PriorityLabel priority={c.priority} />}
                    </span>
                    <span className="mt-1 block truncate text-sm text-fg">{headlineOf(c)}</span>
                    <span className="block truncate text-xs text-fg-muted">
                      {c.workOrder?.closing_note ?? c.recommendation?.decision?.note ?? `Opened ${formatDateTime(c.openedAt)}`}
                    </span>
                  </span>
                  <ProgressBar steps={progressOf(c)} />
                  <span className="text-xs text-fg-muted md:text-right">
                    <RelativeTime iso={c.updatedAt} plain />
                  </span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </Card>
    </>
  );
}

function OpenCaseBanner({ c, onOpen }: { c: Case; onOpen: () => void }) {
  const next = nextStepOf(c);
  return (
    <Card className="mb-6 flex flex-wrap items-center gap-x-6 gap-y-3 border-warning/40 px-5 py-4">
      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-2">
          <span className="text-xs font-medium text-fg-muted">Open maintenance case</span>
          <Pill tone={STAGE_INFO[c.stage].tone} dot>
            {STAGE_INFO[c.stage].label}
          </Pill>
        </div>
        <p className="mt-1 text-sm font-medium text-fg">
          {headlineOf(c)} · next: {next.title.toLowerCase()}
        </p>
      </div>
      <ProgressBar steps={progressOf(c)} className="w-56" />
      <Button variant="primary" onClick={onOpen}>
        Open case <ArrowRight className="size-4" aria-hidden />
      </Button>
    </Card>
  );
}
