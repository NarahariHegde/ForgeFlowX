package io.forgeflow.maintenance.application.port;

import io.forgeflow.maintenance.domain.Criticality;
import java.util.Optional;

/** Outbound port to the system of record for machines. */
public interface AssetCatalog {

    /**
     * Never throws: an unknown machine and an unreachable registry both yield empty,
     * because a work order must still be created when master data is missing.
     */
    Optional<Criticality> criticalityOf(String machineId);
}
