package io.forgeflow.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.forgeflow.notification.domain.Notification;
import io.forgeflow.notification.domain.NotificationKind;
import io.forgeflow.notification.domain.NotificationRules;
import io.forgeflow.notification.domain.PartFact;
import io.forgeflow.notification.domain.PendingDecision;
import io.forgeflow.notification.domain.RecommendationFact;
import io.forgeflow.notification.domain.RetryPolicy;
import io.forgeflow.notification.domain.ScheduledWork;
import io.forgeflow.notification.domain.Severity;
import io.forgeflow.notification.domain.WorkOrderFact;
import io.forgeflow.platform.security.Roles;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class NotificationRulesTest {

    private static final Instant NOW = Instant.parse("2026-03-10T08:00:00Z");
    private static final UUID REC = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID WO = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private static WorkOrderFact workOrder(String type, @Nullable String priority, @Nullable String assignee,
                                           long version) {
        return new WorkOrderFact(type, WO, REC, "M-1", "Inspect M-1", priority, "OPEN", assignee,
                LocalDate.parse("2026-03-11"), "replaced the seal", "p.planner", version);
    }

    @Test
    void openedRecommendationAsksPlannersForADecisionAboutTheCase() {
        List<Notification> out = NotificationRules.forRecommendation(
                new RecommendationFact(RecommendationFact.OPENED, REC, "M-1", "plant-1", "Inspect M-1", NOW), NOW);
        assertThat(out).singleElement().satisfies(n -> {
            assertThat(n.kind()).isEqualTo(NotificationKind.DECISION_NEEDED);
            assertThat(n.severity()).isEqualTo(Severity.WARNING);
            assertThat(n.audience()).isEqualTo(Roles.MAINTENANCE_PLANNER);
            assertThat(n.recipient()).isNull();
            assertThat(n.caseId()).isEqualTo(REC);
            assertThat(n.title()).isEqualTo("Decision needed on M-1");
            assertThat(n.dedupKey()).isEqualTo("rec-opened:" + REC);
        });
        assertThat(NotificationRules.forRecommendation(
                new RecommendationFact(RecommendationFact.APPROVED, REC, "M-1", null, null, null), NOW)).isEmpty();
    }

    @Test
    void severityOfANewWorkOrderFollowsItsPriority() {
        assertThat(NotificationRules.forWorkOrder(workOrder(WorkOrderFact.OPENED, "URGENT", null, 0), NOW))
                .singleElement().satisfies(n -> {
                    assertThat(n.severity()).isEqualTo(Severity.CRITICAL);
                    assertThat(n.kind()).isEqualTo(NotificationKind.SCHEDULE_NEEDED);
                    assertThat(n.body()).contains("URGENT");
                    assertThat(n.caseId()).isEqualTo(REC);
                    assertThat(n.dedupKey()).isEqualTo("wo-opened:" + WO);
                });
        assertThat(NotificationRules.forWorkOrder(workOrder(WorkOrderFact.OPENED, "HIGH", null, 0), NOW).getFirst()
                .severity()).isEqualTo(Severity.WARNING);
        assertThat(NotificationRules.forWorkOrder(workOrder(WorkOrderFact.OPENED, "NORMAL", null, 0), NOW).getFirst()
                .severity()).isEqualTo(Severity.INFO);
        assertThat(NotificationRules.forWorkOrder(workOrder(WorkOrderFact.OPENED, null, null, 0), NOW).getFirst()
                .severity()).isEqualTo(Severity.INFO);
    }

    @Test
    void schedulingTellsTheAssigneeOnlyAndEachRescheduleIsNew() {
        Notification n = NotificationRules.forWorkOrder(workOrder(WorkOrderFact.SCHEDULED, "HIGH", "t.tech", 1), NOW)
                .getFirst();
        assertThat(n.audience()).isEqualTo(Roles.TECHNICIAN);
        assertThat(n.recipient()).isEqualTo("t.tech");
        assertThat(n.title()).isEqualTo("Work on M-1 on 2026-03-11");
        assertThat(NotificationRules.forWorkOrder(workOrder(WorkOrderFact.SCHEDULED, "HIGH", "t.tech", 2), NOW)
                .getFirst().dedupKey()).isNotEqualTo(n.dedupKey());
        assertThat(NotificationRules.forWorkOrder(workOrder(WorkOrderFact.SCHEDULED, "HIGH", null, 1), NOW)).isEmpty();
    }

    @Test
    void cancellationTellsThePlannersAndTheAssignee() {
        List<Notification> out = NotificationRules.forWorkOrder(
                workOrder(WorkOrderFact.CANCELLED, "HIGH", "t.tech", 3), NOW);
        assertThat(out).extracting(Notification::audience)
                .containsExactly(Roles.MAINTENANCE_PLANNER, Roles.TECHNICIAN);
        assertThat(out.get(1).recipient()).isEqualTo("t.tech");
        assertThat(out).extracting(Notification::dedupKey).doesNotHaveDuplicates();
        assertThat(out.getFirst().body()).contains("replaced the seal");

        assertThat(NotificationRules.forWorkOrder(workOrder(WorkOrderFact.COMPLETED, "HIGH", "t.tech", 3), NOW))
                .singleElement().satisfies(c -> {
                    assertThat(c.kind()).isEqualTo(NotificationKind.WORK_COMPLETED);
                    assertThat(c.audience()).isEqualTo(Roles.MAINTENANCE_PLANNER);
                });
        assertThat(NotificationRules.forWorkOrder(workOrder("work_order_in_progress", "HIGH", "t.tech", 3), NOW))
                .isEmpty();
    }

    @Test
    void discoveredMachineAsksAssetAdminsToConfirmIt() {
        assertThat(NotificationRules.machineDiscovered("M-9", "plant-2", NOW)).singleElement().satisfies(n -> {
            assertThat(n.audience()).isEqualTo(Roles.ASSET_ADMIN);
            assertThat(n.caseId()).isNull();
            assertThat(n.body()).contains("plant-2");
            assertThat(n.dedupKey()).isEqualTo("asset-discovered:M-9");
        });
    }

    @Test
    void lowStockGoesToStorekeepersAndPlannersOncePerOccurrence() {
        PartFact part = new PartFact(PartFact.LOW_STOCK, "SEAL-40", "Hydraulic seal 40 mm", "pcs",
                new BigDecimal("2.000"), new BigDecimal("5"), "evt-1");
        List<Notification> out = NotificationRules.forPart(part, NOW);
        assertThat(out).extracting(Notification::audience)
                .containsExactly(Roles.STOREKEEPER, Roles.MAINTENANCE_PLANNER);
        assertThat(out).allSatisfy(n -> {
            assertThat(n.severity()).isEqualTo(Severity.WARNING);
            assertThat(n.title()).isEqualTo("Low stock: Hydraulic seal 40 mm");
            assertThat(n.body()).startsWith("2 pcs of Hydraulic seal 40 mm (SEAL-40) available, reorder point 5 pcs.");
        });
        assertThat(out).extracting(Notification::dedupKey).doesNotHaveDuplicates();
        assertThat(NotificationRules.forPart(new PartFact("part_restocked", "SEAL-40", "Seal", null,
                BigDecimal.TEN, null, "evt-2"), NOW)).isEmpty();
    }

    @Test
    void remindersSayHowLongSomethingHasWaited() {
        Notification waiting = NotificationRules.decisionWaiting(
                new PendingDecision(REC, "M-1", NOW.minus(Duration.ofHours(5))), NOW).getFirst();
        assertThat(waiting.kind()).isEqualTo(NotificationKind.DECISION_WAITING);
        assertThat(waiting.title()).isEqualTo("Decision on M-1 waiting 5h");

        List<Notification> overdue = NotificationRules.workOverdue(
                new ScheduledWork(WO, REC, "M-1", "t.tech", LocalDate.parse("2026-03-08")),
                LocalDate.parse("2026-03-10"), NOW);
        assertThat(overdue).extracting(Notification::severity).containsOnly(Severity.CRITICAL);
        assertThat(overdue).extracting(Notification::recipient).containsExactly(null, "t.tech");
        assertThat(overdue.getFirst().body()).contains("2 days late");
    }

    @Test
    void backoffDoublesUpToTheCapAndStopsAtMaxAttempts() {
        RetryPolicy policy = new RetryPolicy(5, Duration.ofSeconds(30), Duration.ofMinutes(2));
        assertThat(policy.nextAttempt(1, NOW)).contains(NOW.plusSeconds(30));
        assertThat(policy.nextAttempt(2, NOW)).contains(NOW.plusSeconds(60));
        assertThat(policy.nextAttempt(3, NOW)).contains(NOW.plusSeconds(120));
        assertThat(policy.nextAttempt(4, NOW)).contains(NOW.plusSeconds(120));
        assertThat(policy.nextAttempt(5, NOW)).isEmpty();
        assertThatThrownBy(() -> new RetryPolicy(0, Duration.ofSeconds(1), Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
