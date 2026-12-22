import { useMutation } from "@tanstack/react-query";
import {
  ArrowDownToLine,
  CircleExclamationPoint,
  ClipboardList,
  Package,
  PackageCheck,
  PackagePlus,
  Pencil,
  ScanBarcode,
  TriangleExclamationPoint,
  Undo2,
  Wrench,
} from "lucide-react";
import { type FormEvent, type ReactNode, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { isApiError } from "../../api/client";
import { useInvalidateStock, usePartMovements, useParts } from "../../api/queries";
import type { MovementKind, Part, StockMovement } from "../../api/types";
import { canKeepStore, useSession } from "../../auth";
import { cn } from "../../lib/cn";
import { formatActor, formatCount, formatDateTime } from "../../lib/format";
import { Button } from "../../ui/Button";
import { Card, CardBody, CardHeader, Fact, PageHeader } from "../../ui/Card";
import { Modal, Sheet } from "../../ui/Dialog";
import { Field, Input, SearchInput, Segmented, Textarea } from "../../ui/Form";
import { Mono, RelativeTime } from "../../ui/Misc";
import { Pill } from "../../ui/Pill";
import { Callout, EmptyState, ErrorState, SkeletonRows } from "../../ui/States";
import { useToast } from "../../ui/Toast";

type Filter = "ALL" | "LOW";
type Dialog = { kind: "new" } | { kind: "receive" | "count" | "edit"; part: Part };

/** Available stock against the reorder point: the bar is full at twice the reorder point. */
export function stockLevel(part: Pick<Part, "available" | "reorder_point">): { ratio: number; tone: "danger" | "warning" | "success" } {
  const scale = Math.max(part.reorder_point * 2, 1);
  const ratio = Math.min(Math.max(part.available / scale, 0), 1);
  const tone = part.available <= 0 ? "danger" : part.available <= part.reorder_point ? "warning" : "success";
  return { ratio, tone };
}

export function PartsPage() {
  const { roles } = useSession();
  const [params, setParams] = useSearchParams();
  const [text, setText] = useState("");
  const filter: Filter = params.get("low") === "1" ? "LOW" : "ALL";
  const parts = useParts(text, filter === "LOW");
  const all = useParts("", false);
  const keeper = canKeepStore(roles);
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const selected = params.get("part");
  const lowCount = all.data?.filter((p) => p.low_stock).length ?? 0;

  function setFilter(next: Filter) {
    const p = new URLSearchParams(params);
    if (next === "LOW") p.set("low", "1");
    else p.delete("low");
    setParams(p, { replace: true });
  }

  function select(partNumber: string | null) {
    const p = new URLSearchParams(params);
    if (partNumber) p.set("part", partNumber);
    else p.delete("part");
    setParams(p, { replace: true });
  }

  const rows = parts.data ?? [];
  const selectedPart = (all.data ?? []).find((p) => p.part_number === selected);

  return (
    <>
      <PageHeader
        title="Spare parts"
        description={
          <>
            Stock in the store, what is set aside for open work orders, and what needs reordering. Parts reserved for a work order are used when it is
            completed and returned to stock when it is cancelled.
            {!keeper && " Only storekeepers can receive or count stock."}
          </>
        }
        actions={
          keeper && (
            <Button variant="primary" onClick={() => setDialog({ kind: "new" })}>
              <PackagePlus /> New part
            </Button>
          )
        }
      />
      {lowCount > 0 && filter === "ALL" && (
        <Callout
          icon={TriangleExclamationPoint}
          tone="warning"
          className="mb-5"
          title={`${lowCount} part${lowCount === 1 ? " is" : "s are"} at or below the reorder point`}
          action={
            <Button size="sm" onClick={() => setFilter("LOW")}>
              Show them
            </Button>
          }
        >
          Planners and storekeepers were notified. Reorder before planned work runs out of parts.
        </Callout>
      )}
      <div className="mb-4 flex flex-wrap items-center gap-3">
        <Segmented<Filter>
          label="Stock"
          value={filter}
          onChange={setFilter}
          options={[
            { value: "ALL", label: "All parts", count: all.data?.length },
            { value: "LOW", label: "Low stock", count: lowCount },
          ]}
        />
        <SearchInput value={text} onChange={(e) => setText(e.target.value)} placeholder="Search part number or name" aria-label="Search parts" className="w-72 max-w-full" />
      </div>
      <Card className="overflow-hidden">
        {parts.error ? (
          <ErrorState error={parts.error} onRetry={() => void parts.refetch()} />
        ) : parts.isPending ? (
          <SkeletonRows rows={6} className="p-5" />
        ) : rows.length === 0 ? (
          <EmptyState
            icon={Package}
            title={filter === "LOW" ? "Nothing is low on stock" : text ? "No part matches" : "The store is empty"}
            action={
              keeper && !text && filter === "ALL" ? (
                <Button variant="primary" onClick={() => setDialog({ kind: "new" })}>
                  <PackagePlus /> Add the first part
                </Button>
              ) : undefined
            }
          >
            {filter === "LOW" ? "Every part has more available than its reorder point." : text ? "Try another search." : "Parts appear here once a storekeeper adds them."}
          </EmptyState>
        ) : (
          <div className="relative overflow-x-auto scrollbar-thin">
            <table className="w-full text-sm">
              <thead className="border-b border-border bg-surface-2/60 text-left text-xs font-medium text-fg-muted">
                <tr>
                  <th className="px-5 py-2.5 font-medium">Part</th>
                  <th className="px-3 py-2.5 font-medium">Location</th>
                  <th className="px-3 py-2.5 text-right font-medium">On hand</th>
                  <th className="px-3 py-2.5 text-right font-medium">Reserved</th>
                  <th className="px-3 py-2.5 font-medium">Available</th>
                  <th className="px-3 py-2.5 font-medium">Last change</th>
                  <th className="px-5 py-2.5">
                    <span className="sr-only">Actions</span>
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {rows.map((p) => (
                  <tr key={p.part_number} className="hover:bg-surface-2/50">
                    <td className="px-5 py-3">
                      <button type="button" onClick={() => select(p.part_number)} className="text-left font-semibold text-fg hover:underline">
                        <Mono>{p.part_number}</Mono>
                      </button>
                      <div className="text-xs text-fg-muted">{p.name}</div>
                    </td>
                    <td className="px-3 py-3 text-fg-muted">{p.location ?? <span className="text-fg-subtle">–</span>}</td>
                    <td className="tabular px-3 py-3 text-right">{formatCount(p.on_hand)}</td>
                    <td className="tabular px-3 py-3 text-right text-fg-muted">{p.reserved ? formatCount(p.reserved) : "–"}</td>
                    <td className="px-3 py-3">
                      <StockCell part={p} />
                    </td>
                    <td className="px-3 py-3 text-xs text-fg-muted">
                      <RelativeTime iso={p.updated_at} />
                      <div className="text-fg-subtle">by {formatActor(p.updated_by)}</div>
                    </td>
                    <td className="px-5 py-3">
                      <div className="flex justify-end gap-1.5">
                        {keeper && (
                          <>
                            <Button size="sm" variant={p.low_stock ? "primary" : "secondary"} onClick={() => setDialog({ kind: "receive", part: p })}>
                              <ArrowDownToLine className="size-3.5" aria-hidden /> Receive
                            </Button>
                            <Button size="sm" variant="ghost" onClick={() => setDialog({ kind: "count", part: p })}>
                              <ScanBarcode className="size-3.5" aria-hidden /> Count
                            </Button>
                          </>
                        )}
                        {!keeper && (
                          <Button size="sm" variant="ghost" onClick={() => select(p.part_number)}>
                            History
                          </Button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      {selectedPart && (
        <PartSheet
          key={selectedPart.part_number}
          part={selectedPart}
          canEdit={keeper}
          onAction={(kind) => setDialog({ kind, part: selectedPart })}
          onClose={() => select(null)}
        />
      )}
      {dialog?.kind === "new" && <NewPartDialog onClose={() => setDialog(null)} onCreated={(pn) => select(pn)} />}
      {dialog?.kind === "receive" && <ReceiveDialog part={dialog.part} onClose={() => setDialog(null)} />}
      {dialog?.kind === "count" && <CountDialog part={dialog.part} onClose={() => setDialog(null)} />}
      {dialog?.kind === "edit" && <EditPartDialog part={dialog.part} onClose={() => setDialog(null)} />}
    </>
  );
}

function StockCell({ part }: { part: Part }) {
  const { ratio, tone } = stockLevel(part);
  return (
    <div className="flex min-w-40 items-center gap-3">
      <div className="w-20">
        <div className="tabular text-sm font-medium text-fg">
          {formatCount(part.available)} <span className="text-xs font-normal text-fg-muted">{part.unit}</span>
        </div>
        <div
          className="mt-1 h-1.5 overflow-hidden rounded-full bg-surface-3"
          role="meter"
          aria-valuemin={0}
          aria-valuemax={Math.max(part.reorder_point * 2, 1)}
          aria-valuenow={part.available}
          aria-label={`${part.available} ${part.unit} available, reorder point ${part.reorder_point}`}
        >
          <div
            className={cn("h-full rounded-full", tone === "danger" ? "bg-danger" : tone === "warning" ? "bg-warning" : "bg-success")}
            style={{ width: `${Math.max(ratio * 100, part.available > 0 ? 4 : 0)}%` }}
          />
        </div>
      </div>
      {part.available <= 0 ? (
        <Pill tone="danger">Out of stock</Pill>
      ) : part.low_stock ? (
        <Pill tone="warning">Reorder · min {part.reorder_point}</Pill>
      ) : (
        <span className="text-xs text-fg-subtle">min {part.reorder_point}</span>
      )}
    </div>
  );
}

// ---- detail ------------------------------------------------------------------------------------

const MOVEMENT: Record<MovementKind, { label: string; icon: typeof Package; sign: "+" | "−" | "" }> = {
  RECEIVED: { label: "Received", icon: ArrowDownToLine, sign: "+" },
  ADJUSTED: { label: "Stock count", icon: ScanBarcode, sign: "" },
  RESERVED: { label: "Reserved for work", icon: ClipboardList, sign: "" },
  RELEASED: { label: "Reservation released", icon: Undo2, sign: "" },
  CONSUMED: { label: "Used in work", icon: Wrench, sign: "−" },
};

function PartSheet({ part, canEdit, onAction, onClose }: { part: Part; canEdit: boolean; onAction: (kind: "receive" | "count" | "edit") => void; onClose: () => void }) {
  const movements = usePartMovements(part.part_number);
  return (
    <Sheet
      onClose={onClose}
      title={
        <span className="flex items-center gap-2">
          <Mono>{part.part_number}</Mono> <span className="font-normal text-fg-muted">{part.name}</span>
        </span>
      }
      description={part.location ? `Stored at ${part.location}` : "No storage location recorded"}
      footer={
        canEdit && (
          <div className="flex flex-wrap justify-end gap-2">
            <Button onClick={() => onAction("edit")}>
              <Pencil /> Edit
            </Button>
            <Button onClick={() => onAction("count")}>
              <ScanBarcode /> Count
            </Button>
            <Button variant="primary" onClick={() => onAction("receive")}>
              <ArrowDownToLine /> Receive
            </Button>
          </div>
        )
      }
    >
      <div className="space-y-5 p-6">
        <Card>
          <CardBody className="pt-5">
            <dl className="grid grid-cols-2 gap-4 sm:grid-cols-4">
              <Fact label="On hand">
                <span className="tabular text-lg font-semibold">{formatCount(part.on_hand)}</span> <span className="text-fg-muted">{part.unit}</span>
              </Fact>
              <Fact label="Reserved">
                <span className="tabular text-lg font-semibold">{formatCount(part.reserved)}</span>
              </Fact>
              <Fact label="Available">
                <span className={cn("tabular text-lg font-semibold", part.low_stock && "text-warning-text")}>{formatCount(part.available)}</span>
              </Fact>
              <Fact label="Reorder point">
                <span className="tabular text-lg font-semibold">{formatCount(part.reorder_point)}</span>
              </Fact>
            </dl>
          </CardBody>
        </Card>
        <Card>
          <CardHeader title="Stock movements" description="Every change to this part, newest first, with who made it" />
          <CardBody>
            {movements.error ? (
              <ErrorState error={movements.error} onRetry={() => void movements.refetch()} />
            ) : movements.isPending ? (
              <SkeletonRows rows={4} />
            ) : movements.data.length === 0 ? (
              <p className="text-sm text-fg-muted">No movements yet.</p>
            ) : (
              <ol className="divide-y divide-border">
                {movements.data.map((m) => (
                  <MovementRow key={m.id} m={m} unit={part.unit} />
                ))}
              </ol>
            )}
          </CardBody>
        </Card>
      </div>
    </Sheet>
  );
}

function MovementRow({ m, unit }: { m: StockMovement; unit: string }) {
  const info = MOVEMENT[m.kind];
  return (
    <li className="flex items-start gap-3 py-3">
      <span className="mt-0.5 grid size-7 shrink-0 place-items-center rounded-lg bg-surface-2 text-fg-muted ring-1 ring-border">
        <info.icon className="size-3.5" aria-hidden />
      </span>
      <div className="min-w-0 flex-1">
        <p className="text-sm text-fg">
          <span className="font-medium">{info.label}</span>{" "}
          <span className="tabular text-fg-muted">
            {info.sign}
            {formatCount(m.quantity)} {unit}
          </span>
        </p>
        <p className="text-xs text-fg-muted">
          {formatActor(m.actor)} · {formatDateTime(m.occurred_at)}
          {m.note && <> · “{m.note}”</>}
        </p>
      </div>
      <div className="tabular shrink-0 text-right text-xs text-fg-muted">
        {formatCount(m.on_hand_after)} on hand
        <div className="text-fg-subtle">{formatCount(m.reserved_after)} reserved</div>
      </div>
    </li>
  );
}

// ---- dialogs -----------------------------------------------------------------------------------

function useStockMutation<T>(fn: (input: T) => Promise<unknown>, success: (input: T) => { title: string; description?: string }, onDone: () => void) {
  const invalidate = useInvalidateStock();
  const toast = useToast();
  return useMutation({
    mutationFn: fn,
    onSuccess: async (_result, input) => {
      await invalidate();
      toast({ tone: "success", ...success(input) });
      onDone();
    },
  });
}

function Refused({ error }: { error: unknown }) {
  if (!error) return null;
  const conflict = isApiError(error, 409);
  return (
    <Callout icon={CircleExclamationPoint} tone="warning" title={conflict ? "Not possible right now" : "The service refused this"}>
      {error instanceof Error ? error.message : String(error)}
    </Callout>
  );
}

function DialogFooter({ onClose, busy, form, children }: { onClose: () => void; busy: boolean; form: string; children: ReactNode }) {
  return (
    <>
      <Button onClick={onClose} disabled={busy}>
        Back
      </Button>
      <Button type="submit" form={form} variant="primary" loading={busy}>
        {children}
      </Button>
    </>
  );
}

const int = (form: FormData, name: string) => Number.parseInt(String(form.get(name) ?? ""), 10);
const str = (form: FormData, name: string) => String(form.get(name) ?? "").trim();

function NewPartDialog({ onClose, onCreated }: { onClose: () => void; onCreated: (partNumber: string) => void }) {
  const { api } = useSession();
  const mutation = useStockMutation(
    (form: FormData) =>
      api.createPart({
        part_number: str(form, "part_number").toUpperCase(),
        name: str(form, "name"),
        unit: str(form, "unit") || "pcs",
        location: str(form, "location") || null,
        reorder_point: int(form, "reorder_point"),
        on_hand: int(form, "on_hand"),
      }),
    (form) => ({ title: `${str(form, "part_number").toUpperCase()} added`, description: "It can now be reserved for work orders." }),
    onClose,
  );
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    mutation.mutate(form, { onSuccess: () => onCreated(str(form, "part_number").toUpperCase()) });
  }
  return (
    <Modal onClose={onClose} title="New spare part" description="Add a part the store keeps. Its starting stock is recorded as a receipt." footer={<DialogFooter onClose={onClose} busy={mutation.isPending} form="part-new"><PackagePlus /> Add part</DialogFooter>}>
      <form id="part-new" onSubmit={submit} className="space-y-4">
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Part number" hint="Capitals, digits, dot, dash or underscore.">
            {(p) => <Input {...p} name="part_number" required maxLength={40} pattern="[A-Za-z0-9][A-Za-z0-9._\-]{1,39}" autoFocus placeholder="BRG-6204" className="uppercase" />}
          </Field>
          <Field label="Unit">{(p) => <Input {...p} name="unit" required maxLength={10} defaultValue="pcs" />}</Field>
        </div>
        <Field label="Name">{(p) => <Input {...p} name="name" required maxLength={200} placeholder="Deep groove ball bearing 6204" />}</Field>
        <Field label="Storage location" optional>
          {(p) => <Input {...p} name="location" maxLength={100} placeholder="Aisle 3, shelf B" />}
        </Field>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Starting stock">{(p) => <Input {...p} name="on_hand" type="number" required min={0} max={100000} defaultValue={0} />}</Field>
          <Field label="Reorder point" hint="Notify when available stock falls to this.">
            {(p) => <Input {...p} name="reorder_point" type="number" required min={0} max={100000} defaultValue={2} />}
          </Field>
        </div>
        <Refused error={mutation.error} />
      </form>
    </Modal>
  );
}

function EditPartDialog({ part: live, onClose }: { part: Part; onClose: () => void }) {
  const [part] = useState(live); // the version the form was opened with: a stale save gets 409, not an overwrite
  const { api } = useSession();
  const mutation = useStockMutation(
    (form: FormData) =>
      api.updatePart(part, {
        name: str(form, "name"),
        unit: str(form, "unit"),
        location: str(form, "location") || null,
        reorder_point: int(form, "reorder_point"),
      }),
    () => ({ title: `${part.part_number} saved` }),
    onClose,
  );
  return (
    <Modal onClose={onClose} title={`Edit ${part.part_number}`} footer={<DialogFooter onClose={onClose} busy={mutation.isPending} form="part-edit">Save</DialogFooter>}>
      <form
        id="part-edit"
        onSubmit={(e) => {
          e.preventDefault();
          mutation.mutate(new FormData(e.currentTarget));
        }}
        className="space-y-4"
      >
        <Field label="Name">{(p) => <Input {...p} name="name" required maxLength={200} defaultValue={part.name} autoFocus />}</Field>
        <div className="grid gap-4 sm:grid-cols-3">
          <Field label="Unit">{(p) => <Input {...p} name="unit" required maxLength={10} defaultValue={part.unit} />}</Field>
          <Field label="Reorder point">{(p) => <Input {...p} name="reorder_point" type="number" required min={0} max={100000} defaultValue={part.reorder_point} />}</Field>
          <Field label="Location" optional>
            {(p) => <Input {...p} name="location" maxLength={100} defaultValue={part.location ?? ""} />}
          </Field>
        </div>
        <Refused error={mutation.error} />
      </form>
    </Modal>
  );
}

function ReceiveDialog({ part, onClose }: { part: Part; onClose: () => void }) {
  const { api } = useSession();
  const [quantity, setQuantity] = useState(Math.max(part.reorder_point * 2 - part.available, 1));
  const mutation = useStockMutation(
    (note: string) => api.receive(part.part_number, quantity, note),
    () => ({ title: `${quantity} ${part.unit} of ${part.part_number} received`, description: `${part.available + quantity} ${part.unit} now available.` }),
    onClose,
  );
  return (
    <Modal
      size="sm"
      onClose={onClose}
      title="Receive stock"
      description={
        <>
          <Mono className="text-fg">{part.part_number}</Mono> · {part.name} · {part.available} {part.unit} available
        </>
      }
      footer={<DialogFooter onClose={onClose} busy={mutation.isPending} form="part-receive"><PackageCheck /> Receive {quantity} {part.unit}</DialogFooter>}
    >
      <form
        id="part-receive"
        onSubmit={(e) => {
          e.preventDefault();
          mutation.mutate(str(new FormData(e.currentTarget), "note"));
        }}
        className="space-y-4"
      >
        <Field label={`Quantity (${part.unit})`}>
          {(p) => <Input {...p} type="number" required min={1} max={100000} value={quantity} onChange={(e) => setQuantity(Math.max(Number(e.target.value) || 0, 0))} autoFocus />}
        </Field>
        <Field label="Note" optional hint="Delivery note or purchase order number.">
          {(p) => <Input {...p} name="note" maxLength={500} placeholder="PO-2025-0142" />}
        </Field>
        <Refused error={mutation.error} />
      </form>
    </Modal>
  );
}

function CountDialog({ part, onClose }: { part: Part; onClose: () => void }) {
  const { api } = useSession();
  const [counted, setCounted] = useState(part.on_hand);
  const difference = counted - part.on_hand;
  const mutation = useStockMutation(
    (note: string) => api.adjust(part.part_number, counted, note),
    () => ({ title: `${part.part_number} counted`, description: difference === 0 ? "The count matched the records." : `Stock corrected by ${difference > 0 ? "+" : ""}${difference} ${part.unit}.` }),
    onClose,
  );
  return (
    <Modal
      size="sm"
      onClose={onClose}
      title="Stock count"
      description={
        <>
          Record what is physically on the shelf for <Mono className="text-fg">{part.part_number}</Mono>. The records say {part.on_hand} {part.unit}.
        </>
      }
      footer={<DialogFooter onClose={onClose} busy={mutation.isPending} form="part-count"><ScanBarcode /> Record count</DialogFooter>}
    >
      <form
        id="part-count"
        onSubmit={(e) => {
          e.preventDefault();
          mutation.mutate(str(new FormData(e.currentTarget), "note"));
        }}
        className="space-y-4"
      >
        <Field
          label={`Counted on hand (${part.unit})`}
          hint={
            counted < part.reserved
              ? `${part.reserved} ${part.unit} are reserved for work orders: release those first.`
              : difference === 0
                ? "Matches the records."
                : `${difference > 0 ? "+" : ""}${difference} ${part.unit} against the records.`
          }
          error={counted < part.reserved ? `At least ${part.reserved} ${part.unit} are reserved.` : undefined}
        >
          {(p) => <Input {...p} type="number" required min={0} max={100000} value={counted} onChange={(e) => setCounted(Math.max(Number(e.target.value) || 0, 0))} autoFocus />}
        </Field>
        <Field label="Reason">{(p) => <Textarea {...p} name="note" required maxLength={500} placeholder="Quarterly stocktake; two found damaged" className="min-h-20" />}</Field>
        <Refused error={mutation.error} />
      </form>
    </Modal>
  );
}

