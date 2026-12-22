package io.forgeflow.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.forgeflow.inventory.domain.Part;
import io.forgeflow.inventory.domain.Reservation;
import io.forgeflow.inventory.domain.ReservationStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PartTest {

    private static final Instant NOW = Instant.parse("2026-12-01T08:00:00Z");

    private static Part bearing(long onHand, long reorderPoint) {
        return Part.create("BRG-6204", new Part.Description("Bearing 6204", "pcs", "A-01", reorderPoint), onHand,
                "s.store", NOW);
    }

    @Test
    void availableIsWhatIsNotPromisedAndLowStockIsAtOrBelowTheReorderPoint() {
        Part part = bearing(10, 3);
        assertThat(part.available()).isEqualTo(10);
        assertThat(part.lowStock()).isFalse();

        Part reserved = part.reserve(7, "p.planner", NOW);
        assertThat(reserved.onHand()).isEqualTo(10);
        assertThat(reserved.reserved()).isEqualTo(7);
        assertThat(reserved.available()).isEqualTo(3);
        assertThat(reserved.lowStock()).isTrue();
        assertThat(reserved.updatedBy()).isEqualTo("p.planner");
    }

    @Test
    void reservingMoreThanIsAvailableIsRefusedWithTheAvailableQuantity() {
        Part part = bearing(5, 0).reserve(3, "p", NOW);
        assertThatThrownBy(() -> part.reserve(3, "p", NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("only 2 pcs of BRG-6204 available");
        assertThatThrownBy(() -> part.reserve(0, "p", NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void consumingTakesPartsOffTheShelfAndReleasingGivesThemBack() {
        Part part = bearing(10, 2).reserve(4, "p", NOW);
        Part consumed = part.consume(3, "t", NOW);
        assertThat(consumed.onHand()).isEqualTo(7);
        assertThat(consumed.reserved()).isEqualTo(1);

        Part released = consumed.release(1, "p", NOW);
        assertThat(released.onHand()).isEqualTo(7);
        assertThat(released.reserved()).isZero();
        assertThatThrownBy(() -> released.consume(1, "t", NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> released.release(1, "t", NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aCountMayNotGoBelowWhatIsReserved() {
        Part part = bearing(10, 2).reserve(4, "p", NOW).received(5, "s", NOW);
        assertThat(part.onHand()).isEqualTo(15);
        assertThat(part.counted(12, "s", NOW).onHand()).isEqualTo(12);
        assertThat(part.counted(4, "s", NOW).available()).isZero();
        assertThatThrownBy(() -> part.counted(3, "s", NOW)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("4 pcs are reserved");
        assertThatThrownBy(() -> part.received(0, "s", NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reservationIsClosedExactlyOnce() {
        Reservation open = Reservation.open(UUID.randomUUID(), "BRG-6204", 2, "p.planner", NOW);
        assertThat(open.isOpen()).isTrue();

        Reservation consumed = open.consumed("t.tech", NOW.plusSeconds(60));
        assertThat(consumed.status()).isEqualTo(ReservationStatus.CONSUMED);
        assertThat(consumed.closedBy()).isEqualTo("t.tech");
        assertThat(consumed.closedAt()).isEqualTo(NOW.plusSeconds(60));
        assertThatThrownBy(() -> consumed.released("p", NOW)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already consumed");

        assertThat(open.released("p", NOW).status()).isEqualTo(ReservationStatus.RELEASED);
        assertThatThrownBy(() -> Reservation.open(UUID.randomUUID(), "X", 0, "p", NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
