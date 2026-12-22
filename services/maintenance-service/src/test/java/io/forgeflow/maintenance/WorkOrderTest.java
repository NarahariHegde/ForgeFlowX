package io.forgeflow.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.forgeflow.maintenance.domain.Criticality;
import io.forgeflow.maintenance.domain.Priority;
import io.forgeflow.maintenance.domain.PriorityPolicy;
import io.forgeflow.maintenance.domain.WorkOrder;
import io.forgeflow.maintenance.domain.WorkOrderActivity;
import io.forgeflow.maintenance.domain.WorkOrderCommand.Cancel;
import io.forgeflow.maintenance.domain.WorkOrderCommand.Complete;
import io.forgeflow.maintenance.domain.WorkOrderCommand.Schedule;
import io.forgeflow.maintenance.domain.WorkOrderCommand.Start;
import io.forgeflow.maintenance.domain.WorkOrderStatus;
import io.forgeflow.maintenance.domain.WorkOrderSummary;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkOrderTest {

    private static final Instant NOW = Instant.parse("2026-03-02T08:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 2);

    private static WorkOrder open() {
        return WorkOrder.open(UUID.randomUUID(), UUID.randomUUID(), "M-1", "plant-1", "Inspect machine M-1",
                "m.planner", PriorityPolicy.BY_CRITICALITY.assess(Optional.of(Criticality.CRITICAL)), NOW);
    }

    @Test
    void priorityFollowsCriticalityAndDefaultsWhenItIsUnknown() {
        assertThat(open().priority()).isEqualTo(Priority.URGENT);
        assertThat(open().priorityBasis()).isEqualTo("asset criticality CRITICAL");
        var fallback = PriorityPolicy.BY_CRITICALITY.assess(Optional.empty());
        assertThat(fallback.priority()).isEqualTo(Priority.NORMAL);
        assertThat(fallback.basis()).contains("unavailable");
    }

    @Test
    void happyPathRecordsWhoDidEachStep() {
        WorkOrder scheduled = open().apply(new Schedule("t.tech", TODAY.plusDays(2)), "m.planner", NOW);
        assertThat(scheduled.status()).isEqualTo(WorkOrderStatus.SCHEDULED);
        WorkOrder rescheduled = scheduled.apply(new Schedule("u.tech", TODAY.plusDays(3)), "m.planner", NOW);
        assertThat(rescheduled.assignee()).isEqualTo("u.tech");

        WorkOrder started = rescheduled.apply(new Start(), "u.tech", NOW);
        WorkOrder done = started.apply(new Complete("replaced hydraulic seal"), "u.tech", NOW.plusSeconds(3600));
        assertThat(done.status()).isEqualTo(WorkOrderStatus.COMPLETED);
        assertThat(done.closingNote()).isEqualTo("replaced hydraulic seal");
        assertThat(done.updatedBy()).isEqualTo("u.tech");
        assertThat(done.approvedBy()).isEqualTo("m.planner");
    }

    @Test
    void transitionsThatSkipAStepOrReviveAClosedOrderAreRejected() {
        WorkOrder open = open();
        assertThatThrownBy(() -> open.apply(new Start(), "t.tech", NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> open.apply(new Complete("done"), "t.tech", NOW))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> open.apply(new Schedule("t.tech", TODAY.minusDays(1)), "m.planner", NOW))
                .isInstanceOf(IllegalArgumentException.class);

        WorkOrder cancelled = open.apply(new Cancel("machine was replaced"), "m.planner", NOW);
        assertThat(cancelled.status()).isEqualTo(WorkOrderStatus.CANCELLED);
        assertThatThrownBy(() -> cancelled.apply(new Schedule("t.tech", TODAY), "m.planner", NOW))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cancelled.apply(new Cancel("again"), "m.planner", NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void everyStepBecomesAnActivityThatSaysWhatHappenedAndWho() {
        WorkOrder open = open();
        WorkOrderActivity opened = WorkOrderActivity.opened(open);
        assertThat(opened.kind()).isEqualTo(WorkOrderActivity.Kind.OPENED);
        assertThat(opened.sequence()).isZero();
        assertThat(opened.actor()).isEqualTo(WorkOrder.INTAKE_ACTOR);

        Schedule schedule = new Schedule("t.tech", TODAY.plusDays(1));
        WorkOrder scheduled = stored(open.apply(schedule, "m.planner", NOW));
        assertThat(WorkOrderActivity.of(open, schedule, scheduled))
                .returns(WorkOrderActivity.Kind.SCHEDULED, WorkOrderActivity::kind)
                .returns(1L, WorkOrderActivity::sequence)
                .returns("m.planner", WorkOrderActivity::actor)
                .returns("t.tech", WorkOrderActivity::assignee)
                .returns(TODAY.plusDays(1), WorkOrderActivity::scheduledFor);

        Schedule again = new Schedule("u.tech", TODAY.plusDays(2));
        WorkOrder rescheduled = stored(scheduled.apply(again, "m.planner", NOW));
        assertThat(WorkOrderActivity.of(scheduled, again, rescheduled).kind())
                .isEqualTo(WorkOrderActivity.Kind.RESCHEDULED);

        WorkOrder started = stored(rescheduled.apply(new Start(), "u.tech", NOW));
        assertThat(WorkOrderActivity.of(rescheduled, new Start(), started).kind())
                .isEqualTo(WorkOrderActivity.Kind.STARTED);

        Complete complete = new Complete("replaced hydraulic seal");
        WorkOrder done = stored(started.apply(complete, "u.tech", NOW.plusSeconds(600)));
        WorkOrderActivity completed = WorkOrderActivity.of(started, complete, done);
        assertThat(completed.kind()).isEqualTo(WorkOrderActivity.Kind.COMPLETED);
        assertThat(completed.note()).isEqualTo("replaced hydraulic seal");
        assertThat(completed.occurredAt()).isEqualTo(NOW.plusSeconds(600));
        assertThat(completed.sequence()).isEqualTo(4);

        Cancel cancel = new Cancel("machine was replaced");
        assertThat(WorkOrderActivity.of(open, cancel, stored(open.apply(cancel, "m.planner", NOW))))
                .returns(WorkOrderActivity.Kind.CANCELLED, WorkOrderActivity::kind)
                .returns("machine was replaced", WorkOrderActivity::note);
    }

    @Test
    void summaryAlwaysNamesEveryStatusAndPriority() {
        var summary = new WorkOrderSummary(Map.of(WorkOrderStatus.OPEN, 2L), Map.of(Priority.URGENT, 2L), 0);
        assertThat(summary.byStatus()).containsOnlyKeys(WorkOrderStatus.values());
        assertThat(summary.byStatus()).containsEntry(WorkOrderStatus.OPEN, 2L).containsEntry(WorkOrderStatus.CANCELLED, 0L);
        assertThat(summary.activeByPriority()).containsOnlyKeys(Priority.values());
        assertThat(summary.byStatus().keySet()).containsExactly(WorkOrderStatus.values());
    }

    /** What the repository returns after an update: the same state, one version further. */
    private static WorkOrder stored(WorkOrder w) {
        return new WorkOrder(w.id(), w.recommendationId(), w.machineId(), w.facilityId(), w.summary(), w.priority(),
                w.priorityBasis(), w.status(), w.approvedBy(), w.assignee(), w.scheduledFor(), w.closingNote(),
                w.createdAt(), w.updatedAt(), w.updatedBy(), w.version() + 1);
    }

    @Test
    void commandsValidateTheirOwnInput() {
        assertThatThrownBy(() -> new Schedule(" ", TODAY)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Complete("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cancel(" ")).isInstanceOf(IllegalArgumentException.class);
    }
}
