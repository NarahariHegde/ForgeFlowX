package io.forgeflow.reliability.application;

import io.forgeflow.reliability.application.port.ReliabilityQueries;
import io.forgeflow.reliability.domain.DailyCount;
import io.forgeflow.reliability.domain.MachineReliability;
import io.forgeflow.reliability.domain.Period;
import io.forgeflow.reliability.domain.ReliabilitySummary;
import io.forgeflow.reliability.domain.TechnicianPerformance;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side: KPIs over the last {@code days} UTC days, today included. */
@Service
@Transactional(readOnly = true)
public class ReliabilityReports {

    private final ReliabilityQueries queries;
    private final Clock clock;

    public ReliabilityReports(ReliabilityQueries queries, Clock clock) {
        this.queries = queries;
        this.clock = clock;
    }

    public ReliabilitySummary summary(int days) {
        return queries.summary(period(days));
    }

    public List<DailyCount> trend(int days) {
        return queries.trend(period(days));
    }

    public List<MachineReliability> machines(int days, int limit) {
        return queries.machines(period(days), limit);
    }

    public List<TechnicianPerformance> technicians(int days) {
        return queries.technicians(period(days));
    }

    private Period period(int days) {
        return Period.endingOn(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC), days);
    }
}
