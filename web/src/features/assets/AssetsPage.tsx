import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CircleExclamationPoint, Database, Pencil, ShieldCheck } from "lucide-react";
import { type FormEvent, useMemo, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { isApiError } from "../../api/client";
import { keys, useAssets, useFleet } from "../../api/queries";
import type { Asset, Criticality, Lifecycle } from "../../api/types";
import { PRIORITY_FOR, lifecycleOptions } from "../../lib/assets";
import { canEditAssets, useSession } from "../../auth";
import { cn } from "../../lib/cn";
import { formatActor } from "../../lib/format";
import { Button } from "../../ui/Button";
import { Card, PageHeader } from "../../ui/Card";
import { Modal } from "../../ui/Dialog";
import { Field, Input, SearchInput, Segmented, Select } from "../../ui/Form";
import { Mono, RelativeTime } from "../../ui/Misc";
import { CriticalityPill, PriorityLabel, StatusPill } from "../../ui/Pill";
import { Callout, EmptyState, ErrorState, SkeletonRows } from "../../ui/States";
import { useToast } from "../../ui/Toast";

const CRITICALITIES: { value: Criticality; label: string; meaning: string }[] = [
  { value: "LOW", label: "Low", meaning: "A breakdown is an inconvenience" },
  { value: "MEDIUM", label: "Medium", meaning: "A breakdown slows production" },
  { value: "HIGH", label: "High", meaning: "A breakdown stops a line" },
  { value: "CRITICAL", label: "Critical", meaning: "A breakdown stops the plant or is a safety risk" },
];

type Filter = "ALL" | Lifecycle;

export function AssetsPage() {
  const { roles } = useSession();
  const assets = useAssets();
  const fleet = useFleet();
  const [params, setParams] = useSearchParams();
  const [text, setText] = useState("");
  const [filter, setFilter] = useState<Filter>("ALL");
  const canEdit = canEditAssets(roles);
  const all = useMemo(() => assets.data ?? [], [assets.data]);
  const editingId = params.get("edit");
  const editing = canEdit ? all.find((a) => a.machine_id === editingId) : undefined;
  const health = useMemo(() => new Map((fleet.data ?? []).map((m) => [m.machine_id, m.status])), [fleet.data]);

  const count = (l: Lifecycle) => all.filter((a) => a.lifecycle === l).length;
  const q = text.trim().toLowerCase();
  const rows = all
    .filter((a) => filter === "ALL" || a.lifecycle === filter)
    .filter((a) => !q || [a.machine_id, a.name ?? "", a.facility_id].join(" ").toLowerCase().includes(q))
    // Unconfirmed machines first: they are the ones that need someone.
    .sort((a, b) => Number(b.lifecycle === "DISCOVERED") - Number(a.lifecycle === "DISCOVERED") || a.machine_id.localeCompare(b.machine_id));

  function edit(id: string | null) {
    const next = new URLSearchParams(params);
    if (id) next.set("edit", id);
    else next.delete("edit");
    setParams(next, { replace: true });
  }

  return (
    <>
      <PageHeader
        title="Asset register"
        description={
          <>
            Machines are registered automatically the first time their telemetry arrives. Criticality decides the priority of their work orders.
            {!canEdit && " Only asset administrators can change entries."}
          </>
        }
      />
      {canEdit && count("DISCOVERED") > 0 && (
        <Callout icon={ShieldCheck} tone="warning" className="mb-5" title={`${count("DISCOVERED")} machine${count("DISCOVERED") === 1 ? "" : "s"} waiting for confirmation`}>
          Until a machine is confirmed its criticality is a guess, so its work may get the wrong priority. Open it, check its name and facility and set its
          criticality.
        </Callout>
      )}
      <div className="mb-4 flex flex-wrap items-center gap-3">
        <Segmented<Filter>
          label="Lifecycle"
          value={filter}
          onChange={setFilter}
          options={[
            { value: "ALL", label: "All", count: all.length },
            { value: "DISCOVERED", label: "Needs confirmation", count: count("DISCOVERED") },
            { value: "ACTIVE", label: "Active", count: count("ACTIVE") },
            { value: "RETIRED", label: "Retired", count: count("RETIRED") },
          ]}
        />
        <SearchInput value={text} onChange={(e) => setText(e.target.value)} placeholder="Search machine, name or facility" aria-label="Search assets" className="w-72 max-w-full" />
      </div>
      <Card className="overflow-hidden">
        {assets.error ? (
          <ErrorState error={assets.error} onRetry={() => void assets.refetch()} />
        ) : assets.isPending ? (
          <SkeletonRows rows={6} className="p-5" />
        ) : rows.length === 0 ? (
          <EmptyState icon={Database} title={all.length === 0 ? "No machine has been registered yet" : "No machine matches"}>
            {all.length === 0 ? "Machines appear here the first time their telemetry reaches the platform." : "Try another search or filter."}
          </EmptyState>
        ) : (
          <div className="relative overflow-x-auto scrollbar-thin">
            <table className="w-full text-sm">
              <thead className="border-b border-border bg-surface-2/60 text-left text-xs font-medium text-fg-muted">
                <tr>
                  <th className="px-5 py-2.5 font-medium">Machine</th>
                  <th className="px-3 py-2.5 font-medium">Facility</th>
                  <th className="px-3 py-2.5 font-medium">Criticality</th>
                  <th className="px-3 py-2.5 font-medium">Work priority</th>
                  <th className="px-3 py-2.5 font-medium">Lifecycle</th>
                  <th className="px-3 py-2.5 font-medium">Health</th>
                  <th className="px-3 py-2.5 font-medium">Last change</th>
                  <th className="px-5 py-2.5">
                    <span className="sr-only">Actions</span>
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {rows.map((a) => (
                  <tr key={a.machine_id} className={cn("hover:bg-surface-2/50", a.lifecycle === "RETIRED" && "text-fg-muted")}>
                    <td className="px-5 py-3">
                      <Link to={`/machines/${encodeURIComponent(a.machine_id)}`} className="font-semibold text-fg hover:underline">
                        <Mono>{a.machine_id}</Mono>
                      </Link>
                      <div className="text-xs text-fg-muted">{a.name ?? "No name yet"}</div>
                    </td>
                    <td className="px-3 py-3 text-fg-muted">{a.facility_id}</td>
                    <td className="px-3 py-3">
                      <CriticalityPill value={a.criticality} />
                    </td>
                    <td className="px-3 py-3">
                      <PriorityLabel priority={PRIORITY_FOR[a.criticality]} />
                    </td>
                    <td className="px-3 py-3">
                      <StatusPill value={a.lifecycle} />
                    </td>
                    <td className="px-3 py-3">{health.has(a.machine_id) ? <StatusPill value={health.get(a.machine_id)!} /> : <span className="text-xs text-fg-subtle">–</span>}</td>
                    <td className="px-3 py-3 text-xs text-fg-muted">
                      <RelativeTime iso={a.updated_at} />
                      <div className="text-fg-subtle">by {formatActor(a.updated_by)}</div>
                    </td>
                    <td className="px-5 py-3 text-right">
                      {canEdit && a.lifecycle !== "RETIRED" && (
                        <Button size="sm" variant={a.lifecycle === "DISCOVERED" ? "primary" : "secondary"} onClick={() => edit(a.machine_id)}>
                          {a.lifecycle === "DISCOVERED" ? (
                            <>
                              <ShieldCheck className="size-3.5" aria-hidden /> Confirm
                            </>
                          ) : (
                            <>
                              <Pencil className="size-3.5" aria-hidden /> Edit
                            </>
                          )}
                        </Button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>
      {editing && <AssetDialog key={editing.machine_id} asset={editing} onClose={() => edit(null)} />}
    </>
  );
}

function AssetDialog({ asset: live, onClose }: { asset: Asset; onClose: () => void }) {
  // The version the form was opened with: a background refresh must not turn someone else's
  // change into a silent overwrite (the service answers 409 instead).
  const [asset] = useState(live);
  const { api } = useSession();
  const queryClient = useQueryClient();
  const toast = useToast();
  const [criticality, setCriticality] = useState<Criticality>(asset.criticality);
  const [lifecycle, setLifecycle] = useState<Lifecycle>(asset.lifecycle === "DISCOVERED" ? "ACTIVE" : asset.lifecycle);
  const mutation = useMutation({
    mutationFn: (form: FormData) =>
      api.updateAsset(asset, {
        facility_id: String(form.get("facility_id") ?? "").trim(),
        name: String(form.get("name") ?? "").trim() || null,
        criticality,
        lifecycle,
      }),
    onSuccess: async (saved) => {
      await queryClient.invalidateQueries({ queryKey: keys.assets });
      toast({
        tone: "success",
        title: asset.lifecycle === "DISCOVERED" && saved.lifecycle === "ACTIVE" ? `${saved.machine_id} confirmed` : `${saved.machine_id} saved`,
        description: `New work orders get ${PRIORITY_FOR[saved.criticality].toLowerCase()} priority.`,
      });
      onClose();
    },
  });
  const conflict = isApiError(mutation.error, 409);

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    mutation.mutate(new FormData(event.currentTarget));
  }

  return (
    <Modal
      onClose={onClose}
      title={asset.lifecycle === "DISCOVERED" ? "Confirm machine" : "Edit machine"}
      description={
        <>
          <Mono className="text-fg">{asset.machine_id}</Mono> · registered <RelativeTime iso={asset.registered_at} plain />
        </>
      }
      footer={
        <>
          <Button onClick={onClose} disabled={mutation.isPending}>
            Back
          </Button>
          <Button type="submit" form="asset-edit" variant={lifecycle === "RETIRED" ? "danger" : "primary"} loading={mutation.isPending}>
            {lifecycle === "RETIRED" ? "Retire machine" : asset.lifecycle === "DISCOVERED" && lifecycle === "ACTIVE" ? "Confirm machine" : "Save"}
          </Button>
        </>
      }
    >
      <form id="asset-edit" onSubmit={submit} className="space-y-5">
        <Field label="Name" optional hint="How people on the floor call it.">
          {(p) => <Input {...p} name="name" maxLength={200} defaultValue={asset.name ?? ""} autoFocus placeholder="Press line 3, hydraulic unit" />}
        </Field>
        <Field label="Facility">{(p) => <Input {...p} name="facility_id" required maxLength={100} defaultValue={asset.facility_id} />}</Field>
        <fieldset>
          <legend className="text-sm font-medium text-fg">Criticality</legend>
          <p className="mt-0.5 text-xs text-fg-muted">What a breakdown would mean. It sets the priority of new work orders for this machine.</p>
          <div className="mt-2 grid gap-2 sm:grid-cols-2">
            {CRITICALITIES.map((c) => (
              <label
                key={c.value}
                className={cn(
                  "flex cursor-pointer items-start gap-2.5 rounded-lg border px-3 py-2.5 text-sm transition-colors",
                  criticality === c.value ? "border-accent bg-accent-subtle/50 ring-1 ring-accent" : "border-border hover:bg-surface-2",
                )}
              >
                <input type="radio" name="criticality" value={c.value} checked={criticality === c.value} onChange={() => setCriticality(c.value)} className="mt-0.5 accent-accent" />
                <span className="min-w-0">
                  <span className="flex items-center gap-2 font-medium text-fg">
                    {c.label}
                    <PriorityLabel priority={PRIORITY_FOR[c.value]} className="font-normal" />
                  </span>
                  <span className="block text-xs text-fg-muted">{c.meaning}</span>
                </span>
              </label>
            ))}
          </div>
        </fieldset>
        <Field label="Lifecycle" hint={lifecycle === "RETIRED" ? "Retiring is final: the machine can no longer be edited." : asset.lifecycle === "DISCOVERED" ? "Active confirms the machine." : undefined}>
          {(p) => (
            <Select {...p} value={lifecycle} onChange={(e) => setLifecycle(e.target.value as Lifecycle)} className="w-56">
              {lifecycleOptions(asset.lifecycle).map((l) => (
                <option key={l} value={l}>
                  {l === "DISCOVERED" ? "Needs confirmation" : l === "ACTIVE" ? "Active" : "Retired"}
                </option>
              ))}
            </Select>
          )}
        </Field>
        {mutation.isError && (
          <Callout icon={CircleExclamationPoint} tone="warning" title={conflict ? "Someone else changed this machine meanwhile" : "The service refused this"}>
            {mutation.error instanceof Error ? mutation.error.message : String(mutation.error)}
            {conflict && " Close this form to load the current values, then try again."}
          </Callout>
        )}
      </form>
    </Modal>
  );
}
