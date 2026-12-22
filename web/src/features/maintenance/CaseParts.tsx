import { useMutation } from "@tanstack/react-query";
import { CircleExclamationPoint, Package, Undo2 } from "lucide-react";
import { type FormEvent, useState } from "react";
import { Link } from "react-router-dom";
import { useInvalidateStock, useParts, useReservations } from "../../api/queries";
import type { ReservationStatus, WorkOrder } from "../../api/types";
import { canReserveParts, useSession } from "../../auth";
import { formatActor } from "../../lib/format";
import { Button } from "../../ui/Button";
import { Card, CardBody, CardHeader } from "../../ui/Card";
import { Input, Select } from "../../ui/Form";
import { Mono, RelativeTime } from "../../ui/Misc";
import { Pill } from "../../ui/Pill";
import { Callout, ErrorState, SkeletonRows } from "../../ui/States";
import { useToast } from "../../ui/Toast";

const STATUS: Record<ReservationStatus, { label: string; tone: "info" | "success" | "neutral" }> = {
  RESERVED: { label: "Set aside", tone: "info" },
  CONSUMED: { label: "Used", tone: "success" },
  RELEASED: { label: "Returned", tone: "neutral" },
};

const ACTIVE = new Set(["OPEN", "SCHEDULED", "IN_PROGRESS"]);

/**
 * Spare parts for one work order (inventory-service). Parts set aside here are taken out of stock when the
 * work is completed and go back on the shelf if it is cancelled.
 */
export function CaseParts({ workOrder }: { workOrder: WorkOrder }) {
  const { api, roles } = useSession();
  const reservations = useReservations(workOrder.id);
  const active = ACTIVE.has(workOrder.status);
  const canReserve = canReserveParts(roles) && active;
  const parts = useParts("", false, canReserve);
  const invalidate = useInvalidateStock();
  const toast = useToast();
  const [partNumber, setPartNumber] = useState("");
  const [quantity, setQuantity] = useState(1);
  const chosen = parts.data?.find((p) => p.part_number === partNumber);

  const reserve = useMutation({
    mutationFn: () => api.reserve(workOrder.id, partNumber, quantity),
    onSuccess: async (r) => {
      await invalidate();
      toast({ tone: "success", title: `${r.quantity} ${r.unit} of ${r.part_number} set aside`, description: "They are taken from stock when the work is completed." });
      setPartNumber("");
      setQuantity(1);
    },
  });
  const release = useMutation({
    mutationFn: (id: string) => api.release(id),
    onSuccess: async () => {
      await invalidate();
      toast({ tone: "success", title: "Parts returned to stock" });
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (partNumber && quantity > 0) reserve.mutate();
  }

  const list = reservations.data ?? [];
  const error = reserve.error ?? release.error;
  return (
    <Card>
      <CardHeader
        title="Spare parts"
        description={active ? "Set parts aside so they are on the shelf when the work starts" : "Parts this work order reserved"}
        actions={
          <Link to="/parts" className="text-xs font-medium text-accent-text hover:underline">
            Store
          </Link>
        }
      />
      <CardBody className="space-y-4">
        {reservations.error ? (
          <ErrorState error={reservations.error} onRetry={() => void reservations.refetch()} />
        ) : reservations.isPending ? (
          <SkeletonRows rows={2} />
        ) : list.length === 0 ? (
          <p className="flex items-center gap-2 text-sm text-fg-muted">
            <Package className="size-4 text-fg-subtle" aria-hidden />
            No parts reserved.
          </p>
        ) : (
          <ul className="divide-y divide-border rounded-lg border border-border">
            {list.map((r) => (
              <li key={r.id} className="flex flex-wrap items-center gap-x-3 gap-y-1 px-3 py-2.5">
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm text-fg">
                    <span className="tabular font-medium">
                      {r.quantity} {r.unit}
                    </span>{" "}
                    {r.part_name} <Mono className="text-xs text-fg-muted">{r.part_number}</Mono>
                  </p>
                  <p className="text-xs text-fg-muted">
                    by {formatActor(r.reserved_by)} <RelativeTime iso={r.reserved_at} />
                  </p>
                </div>
                <Pill tone={STATUS[r.status].tone}>{STATUS[r.status].label}</Pill>
                {canReserve && r.status === "RESERVED" && (
                  <Button size="sm" variant="ghost" loading={release.isPending && release.variables === r.id} onClick={() => release.mutate(r.id)}>
                    <Undo2 className="size-3.5" aria-hidden /> Return
                  </Button>
                )}
              </li>
            ))}
          </ul>
        )}

        {canReserve && (
          <form onSubmit={submit} className="flex flex-wrap items-end gap-2">
            <label className="min-w-0 flex-[2_1_14rem]">
              <span className="mb-1 block text-xs font-medium text-fg-muted">Part</span>
              <Select value={partNumber} onChange={(e) => setPartNumber(e.target.value)} required aria-label="Part to reserve">
                <option value="">{parts.isPending ? "Loading parts…" : "Choose a part"}</option>
                {(parts.data ?? []).map((p) => (
                  <option key={p.part_number} value={p.part_number} disabled={p.available <= 0}>
                    {p.part_number} · {p.name} ({p.available} {p.unit} available)
                  </option>
                ))}
              </Select>
            </label>
            <label className="w-24">
              <span className="mb-1 block text-xs font-medium text-fg-muted">Quantity</span>
              <Input
                type="number"
                min={1}
                max={chosen?.available ?? 100000}
                value={quantity}
                onChange={(e) => setQuantity(Math.max(Number(e.target.value) || 0, 0))}
                aria-label="Quantity to reserve"
              />
            </label>
            <Button type="submit" variant="primary" loading={reserve.isPending} disabled={!partNumber || quantity < 1}>
              Reserve
            </Button>
          </form>
        )}
        {error && (
          <Callout icon={CircleExclamationPoint} tone="warning" title="The store refused this">
            {error instanceof Error ? error.message : String(error)}
          </Callout>
        )}
      </CardBody>
    </Card>
  );
}
