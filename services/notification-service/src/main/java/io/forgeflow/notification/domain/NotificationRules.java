package io.forgeflow.notification.domain;

import io.forgeflow.platform.security.Roles;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Who is told what, for every event and reminder. Pure functions: the same input always gives
 * the same notifications with the same dedup keys, which is what makes redelivery harmless.
 */
public final class NotificationRules {

    private NotificationRules() {
    }

    public static List<Notification> forRecommendation(RecommendationFact r, Instant now) {
        if (!RecommendationFact.OPENED.equals(r.eventType())) {
            return List.of();
        }
        String body = r.summary() != null && !r.summary().isBlank()
                ? r.summary() + ". Approve or reject the inspection."
                : "A persistent anomaly was detected on " + r.machineId() + ". Approve or reject the inspection.";
        return List.of(notification(NotificationKind.DECISION_NEEDED, Severity.WARNING,
                "Decision needed on " + r.machineId(), body, r.machineId(), r.id(), Roles.MAINTENANCE_PLANNER, null,
                "rec-opened:" + r.id(), now));
    }

    public static List<Notification> forWorkOrder(WorkOrderFact w, Instant now) {
        String what = w.summary() != null && !w.summary().isBlank() ? w.summary() : "Inspect " + w.machineId();
        return switch (w.eventType()) {
            case WorkOrderFact.OPENED -> {
                String priority = w.priority() == null ? "NORMAL" : w.priority().toUpperCase(Locale.ROOT);
                Severity severity = switch (priority) {
                    case "URGENT" -> Severity.CRITICAL;
                    case "HIGH" -> Severity.WARNING;
                    default -> Severity.INFO;
                };
                yield List.of(notification(NotificationKind.SCHEDULE_NEEDED, severity,
                        "Schedule work on " + w.machineId(),
                        "Priority " + priority + ": " + what + ". Assign a technician and a day.",
                        w.machineId(), w.recommendationId(), Roles.MAINTENANCE_PLANNER, null,
                        "wo-opened:" + w.id(), now));
            }
            case WorkOrderFact.SCHEDULED -> {
                if (w.assignee() == null || w.assignee().isBlank() || w.scheduledFor() == null) {
                    yield List.of();
                }
                String by = w.updatedBy() == null ? "" : " Scheduled by " + w.updatedBy() + ".";
                yield List.of(notification(NotificationKind.WORK_SCHEDULED, Severity.INFO,
                        "Work on " + w.machineId() + " on " + w.scheduledFor(), what + "." + by,
                        w.machineId(), w.recommendationId(), Roles.TECHNICIAN, w.assignee(),
                        "wo-scheduled:" + w.id() + ":" + w.version(), now));
            }
            case WorkOrderFact.COMPLETED -> {
                String note = w.closingNote() == null || w.closingNote().isBlank() ? what : w.closingNote();
                String by = w.updatedBy() == null ? "" : " by " + w.updatedBy();
                yield List.of(notification(NotificationKind.WORK_COMPLETED, Severity.INFO,
                        "Work on " + w.machineId() + " completed" + by, note,
                        w.machineId(), w.recommendationId(), Roles.MAINTENANCE_PLANNER, null,
                        "wo-completed:" + w.id(), now));
            }
            case WorkOrderFact.CANCELLED -> {
                String reason = w.closingNote() == null || w.closingNote().isBlank()
                        ? what : "Reason: " + w.closingNote();
                List<Notification> out = new ArrayList<>(2);
                out.add(notification(NotificationKind.WORK_CANCELLED, Severity.INFO,
                        "Work on " + w.machineId() + " cancelled", reason, w.machineId(), w.recommendationId(),
                        Roles.MAINTENANCE_PLANNER, null, "wo-cancelled:" + w.id(), now));
                if (w.assignee() != null && !w.assignee().isBlank()) {
                    out.add(notification(NotificationKind.WORK_CANCELLED, Severity.INFO,
                            "Your work on " + w.machineId() + " was cancelled", reason, w.machineId(),
                            w.recommendationId(), Roles.TECHNICIAN, w.assignee(),
                            "wo-cancelled:" + w.id() + ":assignee", now));
                }
                yield List.copyOf(out);
            }
            default -> List.of();
        };
    }

    public static List<Notification> machineDiscovered(String machineId, @Nullable String facilityId, Instant now) {
        String where = facilityId == null ? "" : " at " + facilityId;
        return List.of(notification(NotificationKind.MACHINE_DISCOVERED, Severity.INFO,
                "Confirm new machine " + machineId,
                "Machine " + machineId + where + " started sending readings. Confirm its name and criticality.",
                machineId, null, Roles.ASSET_ADMIN, null, "asset-discovered:" + machineId, now));
    }

    public static List<Notification> forPart(PartFact p, Instant now) {
        if (!PartFact.LOW_STOCK.equals(p.eventType())) {
            return List.of();
        }
        String unit = p.unit() == null || p.unit().isBlank() ? "" : " " + p.unit();
        String body = plain(p.available()) + unit + " of " + p.name() + " (" + p.partNumber() + ") available"
                + (p.reorderPoint() == null ? "" : ", reorder point " + plain(p.reorderPoint()) + unit) + ".";
        String title = "Low stock: " + p.name();
        return List.of(
                notification(NotificationKind.LOW_STOCK, Severity.WARNING, title, body + " Reorder it.", null, null,
                        Roles.STOREKEEPER, null, lowStockKey(p, Roles.STOREKEEPER), now),
                notification(NotificationKind.LOW_STOCK, Severity.WARNING, title,
                        body + " Planned work may wait for it.", null, null, Roles.MAINTENANCE_PLANNER, null,
                        lowStockKey(p, Roles.MAINTENANCE_PLANNER), now));
    }

    public static List<Notification> decisionWaiting(PendingDecision d, Instant now) {
        long hours = Duration.between(d.createdAt(), now).toHours();
        return List.of(notification(NotificationKind.DECISION_WAITING, Severity.WARNING,
                "Decision on " + d.machineId() + " waiting " + hours + "h",
                "A recommendation for " + d.machineId() + " has waited " + hours
                        + " hours for a decision. Approve or reject it.",
                d.machineId(), d.id(), Roles.MAINTENANCE_PLANNER, null, "rec-waiting:" + d.id(), now));
    }

    public static List<Notification> workOverdue(ScheduledWork w, LocalDate today, Instant now) {
        long days = ChronoUnit.DAYS.between(w.scheduledFor(), today);
        String late = days == 1 ? "1 day" : days + " days";
        String who = w.assignee() == null ? "" : " (" + w.assignee() + ")";
        List<Notification> out = new ArrayList<>(2);
        out.add(notification(NotificationKind.WORK_OVERDUE, Severity.CRITICAL, "Work on " + w.machineId() + " is overdue",
                "Work scheduled for " + w.scheduledFor() + who + " has not started, " + late + " late.",
                w.machineId(), w.recommendationId(), Roles.MAINTENANCE_PLANNER, null,
                "wo-overdue:" + w.workOrderId() + ":" + w.scheduledFor(), now));
        if (w.assignee() != null && !w.assignee().isBlank()) {
            out.add(notification(NotificationKind.WORK_OVERDUE, Severity.CRITICAL,
                    "Your work on " + w.machineId() + " is overdue",
                    "It was scheduled for " + w.scheduledFor() + ". Start it or tell your planner.",
                    w.machineId(), w.recommendationId(), Roles.TECHNICIAN, w.assignee(),
                    "wo-overdue:" + w.workOrderId() + ":" + w.scheduledFor() + ":assignee", now));
        }
        return List.copyOf(out);
    }

    private static String lowStockKey(PartFact p, String audience) {
        return "low-stock:" + p.partNumber() + ":" + p.occurrence() + ":" + audience;
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static Notification notification(NotificationKind kind, Severity severity, String title, String body,
                                             @Nullable String machineId, @Nullable UUID caseId, String audience,
                                             @Nullable String recipient, String dedupKey, Instant now) {
        return new Notification(UUID.randomUUID(), kind, severity, title, body, machineId, caseId, audience,
                recipient, dedupKey, now);
    }
}
