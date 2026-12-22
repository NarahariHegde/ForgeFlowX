package io.forgeflow.machinehealth;

import static io.forgeflow.machinehealth.Fixtures.T0;
import static io.forgeflow.machinehealth.Fixtures.prediction;
import static io.forgeflow.machinehealth.Fixtures.reading;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.forgeflow.machinehealth.application.MachineHealthService;
import io.forgeflow.machinehealth.application.RecommendationService;
import io.forgeflow.machinehealth.domain.AlertState;
import io.forgeflow.machinehealth.domain.AssessmentSource;
import io.forgeflow.machinehealth.domain.HealthStatus;
import io.forgeflow.machinehealth.domain.MachineHealth;
import io.forgeflow.machinehealth.domain.MaintenanceRecommendation;
import io.forgeflow.machinehealth.domain.RecommendationStatus;
import io.forgeflow.machinehealth.domain.RuleBasedAssessor;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MachineHealthServiceTest {

    private final List<String> published = new ArrayList<>();
    private final RecommendationService recommendations = new RecommendationService(
            new InMemoryPorts.Recommendations(),
            (type, recommendation) -> published.add(type + ":" + recommendation.machineId()),
            Clock.fixed(T0, ZoneOffset.UTC));
    private final InMemoryPorts.History history = new InMemoryPorts.History();
    private final MachineHealthService service = new MachineHealthService(
            new InMemoryPorts.Predictions(), history, new InMemoryPorts.Telemetry(), recommendations,
            new MachineHealthProperties(Duration.ofMinutes(90),
                    Map.of("vibration_rms_mm_s", new RuleBasedAssessor.Limit(null, 6.0)),
                    new MachineHealthProperties.Topics("p", "t", "r"), Duration.ofDays(30)));

    @Test
    void alarmOpensExactlyOneRecommendationThatAwaitsApproval() {
        service.onPrediction(prediction("M-1", 0, AlertState.NORMAL));
        service.onPrediction(prediction("M-1", 1, AlertState.SUSPECT));
        assertThat(service.health("M-1").orElseThrow().status()).isEqualTo(HealthStatus.WATCH);
        assertThat(recommendations.list(null, 50, 0)).isEmpty();

        service.onPrediction(prediction("M-1", 2, AlertState.ALARM));
        service.onPrediction(prediction("M-1", 3, AlertState.ALARM));

        MachineHealth health = service.health("M-1").orElseThrow();
        assertThat(health.status()).isEqualTo(HealthStatus.AT_RISK);
        assertThat(health.source()).isEqualTo(AssessmentSource.MODEL);
        assertThat(health.modelVersion()).isEqualTo("v3");
        List<MaintenanceRecommendation> open = recommendations.list(null, 50, 0);
        assertThat(open).hasSize(1);
        assertThat(open.get(0).status()).isEqualTo(RecommendationStatus.PENDING_APPROVAL);
        assertThat(open.get(0).evidence().predictionEventId()).isEqualTo("M-1-2");
        assertThat(published).containsExactly("recommendation_opened:M-1");
    }

    @Test
    void scoreHistoryKeepsEveryAcceptedWindowOnceOldestFirst() {
        service.onPrediction(prediction("M-1", 0, AlertState.NORMAL));
        service.onPrediction(prediction("M-1", 1, AlertState.SUSPECT));
        service.onPrediction(prediction("M-1", 1, AlertState.SUSPECT)); // redelivery
        service.onPrediction(prediction("M-1", 2, AlertState.ALARM));
        service.onPrediction(prediction("M-1", 0, AlertState.NORMAL)); // late copy of an older window

        var points = service.scoreHistory("M-1", 10).orElseThrow();
        assertThat(points).extracting(p -> p.alertState())
                .containsExactly(AlertState.NORMAL, AlertState.SUSPECT, AlertState.ALARM);
        assertThat(points.getLast().score()).isEqualTo(9.5);
        assertThat(points.getLast().threshold()).isEqualTo(4.0);
        assertThat(service.scoreHistory("M-1", 2).orElseThrow()).extracting(p -> p.alertState())
                .containsExactly(AlertState.SUSPECT, AlertState.ALARM);
        assertThat(service.scoreHistory("nobody", 10)).isEmpty();

        service.onTelemetry(reading("M-2", T0, 1.0));
        assertThat(service.scoreHistory("M-2", 10)).hasValue(List.of()); // known, but never scored
    }

    @Test
    void newAlarmEpisodeRefreshesThePendingRecommendationInsteadOfAddingOne() {
        service.onPrediction(prediction("M-1", 0, AlertState.ALARM));
        service.onPrediction(prediction("M-1", 1, AlertState.NORMAL));
        service.onPrediction(prediction("M-1", 2, AlertState.ALARM));

        List<MaintenanceRecommendation> all = recommendations.list(null, 50, 0);
        assertThat(all).hasSize(1);
        assertThat(all.get(0).isPending()).isTrue();
        assertThat(all.get(0).evidence().predictionEventId()).isEqualTo("M-1-2");
        assertThat(all.get(0).evidence().baseline()).isEqualTo("machine");
        assertThat(published).containsExactly("recommendation_opened:M-1", "recommendation_updated:M-1");
    }

    @Test
    void replayedAndOutOfOrderPredictionsAreIgnored() {
        assertThat(service.onPrediction(prediction("M-1", 5, AlertState.NORMAL))).isTrue();
        assertThat(service.onPrediction(prediction("M-1", 5, AlertState.NORMAL))).isFalse();
        assertThat(service.onPrediction(prediction("M-1", 2, AlertState.ALARM))).isFalse();
        assertThat(service.health("M-1").orElseThrow().status()).isEqualTo(HealthStatus.HEALTHY);
        assertThat(recommendations.list(null, 50, 0)).isEmpty();
    }

    @Test
    void rejectedRecommendationIsNotReopenedWithinTheSameAlarmEpisode() {
        service.onPrediction(prediction("M-1", 0, AlertState.ALARM));
        UUID first = recommendations.list(null, 50, 0).get(0).id();
        recommendations.decide(first, false, "a.operator", "sensor was being recalibrated");
        service.onPrediction(prediction("M-1", 1, AlertState.ALARM));
        assertThat(recommendations.list(null, 50, 0)).hasSize(1);

        service.onPrediction(prediction("M-1", 2, AlertState.NORMAL));
        service.onPrediction(prediction("M-1", 3, AlertState.ALARM));
        assertThat(recommendations.list(RecommendationStatus.PENDING_APPROVAL, 50, 0)).hasSize(1);
        assertThat(recommendations.list(RecommendationStatus.REJECTED, 50, 0)).hasSize(1);
    }

    @Test
    void decisionsNeedANamedPersonAndCannotBeChanged() {
        service.onPrediction(prediction("M-1", 0, AlertState.ALARM));
        UUID id = recommendations.list(null, 50, 0).get(0).id();
        assertThatThrownBy(() -> recommendations.decide(id, true, " ", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> recommendations.decide(id, false, "a.operator", ""))
                .isInstanceOf(IllegalArgumentException.class);

        MaintenanceRecommendation approved = recommendations.decide(id, true, "a.operator", null);
        assertThat(approved.status()).isEqualTo(RecommendationStatus.APPROVED);
        assertThat(approved.decision().decidedBy()).isEqualTo("a.operator");
        assertThat(approved.decision().decidedAt()).isEqualTo(T0);
        assertThatThrownBy(() -> recommendations.decide(id, false, "b.operator", "changed my mind"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void fallsBackToStaticLimitsWhenThePredictionIsStaleAndNeverRecommendsFromRules() {
        var last = prediction("M-1", 0, AlertState.NORMAL);
        service.onPrediction(last);
        service.onTelemetry(reading("M-1", last.windowEnd().plus(Duration.ofMinutes(60)), 9.0));
        assertThat(service.health("M-1").orElseThrow().source()).isEqualTo(AssessmentSource.MODEL);

        service.onTelemetry(reading("M-1", last.windowEnd().plus(Duration.ofMinutes(120)), 9.0));
        MachineHealth stale = service.health("M-1").orElseThrow();
        assertThat(stale.source()).isEqualTo(AssessmentSource.RULES);
        assertThat(stale.status()).isEqualTo(HealthStatus.WATCH);
        assertThat(stale.reason()).contains("vibration_rms_mm_s=9.0");
        assertThat(recommendations.list(null, 50, 0)).isEmpty();

        service.onTelemetry(reading("M-1", last.windowEnd().plus(Duration.ofMinutes(121)), 2.0));
        assertThat(service.health("M-1").orElseThrow().status()).isEqualTo(HealthStatus.HEALTHY);
    }

    @Test
    void unknownMachineHasNoHealth() {
        assertThat(service.health("nope")).isEmpty();
        assertThat(service.fleet()).isEmpty();
    }
}
