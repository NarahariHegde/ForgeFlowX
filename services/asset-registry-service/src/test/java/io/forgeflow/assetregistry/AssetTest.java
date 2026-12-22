package io.forgeflow.assetregistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.forgeflow.assetregistry.domain.Asset;
import io.forgeflow.assetregistry.domain.Criticality;
import io.forgeflow.assetregistry.domain.Lifecycle;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AssetTest {

    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    @Test
    void discoveredMachineIsUnconfirmedWithMediumCriticality() {
        Asset asset = Asset.discovered("M-1", "plant-1", T0);
        assertThat(asset.lifecycle()).isEqualTo(Lifecycle.DISCOVERED);
        assertThat(asset.criticality()).isEqualTo(Criticality.MEDIUM);
        assertThat(asset.updatedBy()).isEqualTo(Asset.DISCOVERY_ACTOR);
        assertThatThrownBy(() -> Asset.discovered(" ", "plant-1", T0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void lifecycleOnlyMovesForwardAndRetirementIsFinal() {
        Asset active = Asset.discovered("M-1", "plant-1", T0).describedAs(
                new Asset.Description("plant-2", "Press 4", Criticality.CRITICAL, Lifecycle.ACTIVE),
                "a.admin", T0.plusSeconds(60));
        assertThat(active.facilityId()).isEqualTo("plant-2");
        assertThat(active.updatedBy()).isEqualTo("a.admin");
        assertThat(active.registeredAt()).isEqualTo(T0);

        assertThatThrownBy(() -> active.describedAs(
                new Asset.Description("plant-2", null, Criticality.LOW, Lifecycle.DISCOVERED), "a.admin", T0))
                .isInstanceOf(IllegalStateException.class);

        Asset retired = active.describedAs(
                new Asset.Description("plant-2", "Press 4", Criticality.CRITICAL, Lifecycle.RETIRED), "a.admin", T0);
        assertThatThrownBy(() -> retired.describedAs(
                new Asset.Description("plant-2", "Press 4", Criticality.CRITICAL, Lifecycle.ACTIVE), "a.admin", T0))
                .isInstanceOf(IllegalStateException.class);
    }
}
