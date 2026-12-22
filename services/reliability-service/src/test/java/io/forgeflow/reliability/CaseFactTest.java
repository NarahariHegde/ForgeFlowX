package io.forgeflow.reliability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.forgeflow.reliability.domain.CaseFact;
import io.forgeflow.reliability.domain.CaseUpdate;
import io.forgeflow.reliability.domain.Milestone;
import io.forgeflow.reliability.domain.Period;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CaseFactTest {

    private static final UUID REC = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID WO = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final Instant T0 = Instant.parse("2026-03-15T08:00:00Z");
    private static final LocalDate DAY = LocalDate.parse("2026-03-16");

    private static Instant h(int hours) {
        return T0.plusSeconds(hours * 3600L);
    }

    private static CaseUpdate opened() {
        return CaseUpdate.recommendation(REC, "M-1", "plant-1", h(0), "PENDING_APPROVAL", h(0), null, null, null);
    }

    private static CaseUpdate approved() {
        return CaseUpdate.recommendation(REC, "M-1", "plant-1", h(2), "APPROVED", h(0), "APPROVED", "p.planner", h(2));
    }

    private static CaseUpdate wo(int hours, String status, Milestone m, String assignee, LocalDate day) {
        return CaseUpdate.workOrder(REC, "M-1", "plant-1", h(hours), status, WO, "HIGH", assignee, day, m);
    }

    private static List<CaseUpdate> lifecycle() {
        return List.of(opened(), approved(),
                CaseUpdate.workOrder(REC, "M-1", "plant-1", h(2), "OPEN", WO, "HIGH", null, null, Milestone.NONE),
                wo(3, "SCHEDULED", Milestone.SCHEDULED, "t.one", DAY),
                wo(5, "SCHEDULED", Milestone.SCHEDULED, "t.two", DAY.plusDays(1)),
                wo(24, "IN_PROGRESS", Milestone.STARTED, "t.two", DAY.plusDays(1)),
                wo(28, "COMPLETED", Milestone.COMPLETED, "t.two", DAY.plusDays(1)));
    }

    private static CaseFact fold(List<CaseUpdate> updates) {
        CaseFact fact = null;
        for (CaseUpdate u : updates) {
            fact = fact == null ? CaseFact.from(u) : fact.merge(u);
        }
        return fact;
    }

    @Test
    void inOrderLifecycleRecordsEveryMilestone() {
        CaseFact f = fold(lifecycle());
        assertThat(f.alarmAt()).isEqualTo(h(0));
        assertThat(f.decision()).isEqualTo("APPROVED");
        assertThat(f.decidedBy()).isEqualTo("p.planner");
        assertThat(f.decidedAt()).isEqualTo(h(2));
        assertThat(f.workOrderId()).isEqualTo(WO);
        assertThat(f.firstScheduledAt()).isEqualTo(h(3)); // the reschedule does not move it
        assertThat(f.assignee()).isEqualTo("t.two");
        assertThat(f.scheduledFor()).isEqualTo(DAY.plusDays(1));
        assertThat(f.startedAt()).isEqualTo(h(24));
        assertThat(f.completedAt()).isEqualTo(h(28));
        assertThat(f.status()).isEqualTo("COMPLETED");
        assertThat(f.updatedAt()).isEqualTo(h(28));
        assertThat(f.facilityId()).isEqualTo("plant-1");
    }

    @Test
    void anyDeliveryOrderGivesTheSameFact() {
        CaseFact expected = fold(lifecycle());
        Random random = new Random(7);
        for (int i = 0; i < 50; i++) {
            List<CaseUpdate> shuffled = new ArrayList<>(lifecycle());
            Collections.shuffle(shuffled, random);
            assertThat(fold(shuffled)).as("order %s", shuffled).isEqualTo(expected);
        }
    }

    @Test
    void reapplyingAnUpdateChangesNothing() {
        CaseFact once = fold(lifecycle());
        CaseFact twice = once;
        for (CaseUpdate u : lifecycle()) {
            twice = twice.merge(u);
        }
        assertThat(twice).isEqualTo(once);
    }

    @Test
    void lateEventsNeitherEraseNorRewindWhatIsKnown() {
        CaseFact done = fold(lifecycle());
        // A stale scheduling event without assignee or date arrives after completion.
        CaseFact after = done.merge(CaseUpdate.workOrder(REC, "M-1", null, h(4), "SCHEDULED", WO, null, null, null,
                Milestone.SCHEDULED));
        assertThat(after.status()).isEqualTo("COMPLETED");
        assertThat(after.assignee()).isEqualTo("t.two");
        assertThat(after.scheduledFor()).isEqualTo(DAY.plusDays(1));
        assertThat(after.facilityId()).isEqualTo("plant-1");
        assertThat(after.firstScheduledAt()).isEqualTo(h(3));
        // A recommendation event never takes the state back from the work order, even a newer one.
        CaseFact updated = after.merge(CaseUpdate.recommendation(REC, "M-1", "plant-1", h(40), "APPROVED", h(0),
                "APPROVED", "p.planner", h(2)));
        assertThat(updated.status()).isEqualTo("COMPLETED");
        assertThat(updated.updatedAt()).isEqualTo(h(40));
    }

    @Test
    void workOrderSeenBeforeItsRecommendationIsCompletedLater() {
        CaseFact f = CaseFact.from(CaseUpdate.workOrder(REC, "M-1", "unknown", h(3), "SCHEDULED", WO, "HIGH",
                "t.one", DAY, Milestone.SCHEDULED));
        assertThat(f.facilityId()).isEqualTo("unknown");
        assertThat(f.alarmAt()).isNull();
        f = f.merge(opened()).merge(approved());
        assertThat(f.status()).isEqualTo("SCHEDULED");
        assertThat(f.alarmAt()).isEqualTo(h(0));
        assertThat(f.decision()).isEqualTo("APPROVED");
        assertThat(f.facilityId()).isEqualTo("plant-1");
    }

    @Test
    void rejectionIsADecisionWithoutWorkOrder() {
        CaseFact f = CaseFact.from(opened()).merge(CaseUpdate.recommendation(REC, "M-1", "plant-1", h(6),
                "REJECTED", h(0), "REJECTED", "p.planner", h(6)));
        assertThat(f.status()).isEqualTo("REJECTED");
        assertThat(f.decision()).isEqualTo("REJECTED");
        assertThat(f.workOrderId()).isNull();
        // the older "opened" event redelivered late does not reopen it
        assertThat(f.merge(opened()).status()).isEqualTo("REJECTED");
    }

    @Test
    void updatesAreValidated() {
        assertThatThrownBy(() -> CaseUpdate.recommendation(REC, " ", null, h(0), "APPROVED", null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CaseUpdate.recommendation(REC, "M-1", null, h(0), "X", null, "MAYBE", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        CaseUpdate other = CaseUpdate.recommendation(UUID.randomUUID(), "M-1", null, h(0), "OPEN", null, null, null,
                null);
        assertThatThrownBy(() -> CaseFact.from(opened()).merge(other)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void periodCoversWholeUtcDaysEndingToday() {
        Period p = Period.endingOn(LocalDate.parse("2026-03-20"), 7);
        assertThat(p.from()).isEqualTo(LocalDate.parse("2026-03-14"));
        assertThat(p.start()).isEqualTo(Instant.parse("2026-03-14T00:00:00Z"));
        assertThat(p.end()).isEqualTo(Instant.parse("2026-03-21T00:00:00Z"));
        assertThat(Period.endingOn(LocalDate.parse("2026-03-20"), 1).from()).isEqualTo(LocalDate.parse("2026-03-20"));
        assertThatThrownBy(() -> Period.endingOn(LocalDate.parse("2026-03-20"), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Period.endingOn(LocalDate.parse("2026-03-20"), 366))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
