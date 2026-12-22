package io.forgeflow.assetregistry.domain;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A machine as the business knows it. Immutable; every change yields a new value. */
public record Asset(
        String machineId,
        String facilityId,
        @Nullable String name,
        Criticality criticality,
        Lifecycle lifecycle,
        Instant registeredAt,
        Instant updatedAt,
        String updatedBy,
        long version) {

    public static final String DISCOVERY_ACTOR = "system:discovery";

    /** A machine that showed up in the stream. Medium criticality until a person says otherwise. */
    public static Asset discovered(String machineId, String facilityId, Instant now) {
        if (machineId.isBlank()) {
            throw new IllegalArgumentException("machine id must not be blank");
        }
        return new Asset(machineId, facilityId, null, Criticality.MEDIUM, Lifecycle.DISCOVERED, now, now,
                DISCOVERY_ACTOR, 0);
    }

    /** What an asset administrator may change. */
    public record Description(String facilityId, @Nullable String name, Criticality criticality,
                              Lifecycle lifecycle) {
    }

    public Asset describedAs(Description description, String actor, Instant now) {
        if (lifecycle == Lifecycle.RETIRED) {
            throw new IllegalStateException("asset " + machineId + " is retired and can no longer be changed");
        }
        if (description.lifecycle() == Lifecycle.DISCOVERED && lifecycle != Lifecycle.DISCOVERED) {
            throw new IllegalStateException("a confirmed asset cannot go back to DISCOVERED");
        }
        return new Asset(machineId, description.facilityId(), description.name(), description.criticality(),
                description.lifecycle(), registeredAt, now, actor, version);
    }
}
