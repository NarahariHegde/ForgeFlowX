package io.forgeflow.reliability.application.port;

import io.forgeflow.reliability.domain.DailyCount;
import io.forgeflow.reliability.domain.MachineReliability;
import io.forgeflow.reliability.domain.Period;
import io.forgeflow.reliability.domain.ReliabilitySummary;
import io.forgeflow.reliability.domain.TechnicianPerformance;
import java.util.List;

public interface ReliabilityQueries {

    ReliabilitySummary summary(Period period);

    /** One entry per day of the period, oldest first, days without activity included. */
    List<DailyCount> trend(Period period);

    List<MachineReliability> machines(Period period, int limit);

    List<TechnicianPerformance> technicians(Period period);
}
