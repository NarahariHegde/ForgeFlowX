package io.forgeflow.notification.application;

import io.forgeflow.notification.NotificationProperties;
import io.forgeflow.notification.application.port.DeliveryRepository;
import io.forgeflow.notification.application.port.DueDelivery;
import io.forgeflow.notification.application.port.EmailSender;
import io.forgeflow.notification.application.port.WebhookSender;
import io.forgeflow.notification.domain.RetryPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends the outbound copies. Deliveries are claimed with a lease (so instances never send the
 * same one at once) and sent outside any transaction: a slow receiver holds no locks. A failed
 * send is retried with exponential backoff and given up after the configured attempts.
 */
@Component
public class DeliveryDispatcher {

    private static final Logger log = LoggerFactory.getLogger(DeliveryDispatcher.class);
    /** Longer than a whole batch can take to send (timeouts included). */
    static final Duration LEASE = Duration.ofMinutes(10);
    private static final int MAX_ERROR_LENGTH = 500;

    private final DeliveryRepository deliveries;
    private final DeliveryRouting routing;
    private final WebhookSender webhooks;
    private final EmailSender email;
    private final RetryPolicy retryPolicy;
    private final int batchSize;
    private final MeterRegistry metrics;
    private final Clock clock;

    public DeliveryDispatcher(DeliveryRepository deliveries, DeliveryRouting routing, WebhookSender webhooks,
                              EmailSender email, NotificationProperties properties, MeterRegistry metrics,
                              Clock clock) {
        this.deliveries = deliveries;
        this.routing = routing;
        this.webhooks = webhooks;
        this.email = email;
        NotificationProperties.Delivery delivery = properties.delivery();
        this.retryPolicy = new RetryPolicy(delivery.maxAttempts(), delivery.initialBackoff(), delivery.maxBackoff());
        this.batchSize = delivery.batchSize();
        this.metrics = metrics;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${notification.delivery.dispatch-interval:10s}",
            initialDelayString = "${notification.delivery.dispatch-interval:10s}")
    public void dispatch() {
        try {
            int claimed;
            do {
                claimed = dispatchBatch();
            } while (claimed == batchSize);
        } catch (RuntimeException e) {
            log.warn("delivery dispatch will retry: {}", e.toString());
        }
    }

    /** @return how many deliveries were due and attempted */
    public int dispatchBatch() {
        List<DueDelivery> due = deliveries.claimDue(clock.instant(), LEASE, batchSize);
        for (DueDelivery d : due) {
            int attempts = d.attempts() + 1;
            try {
                send(d);
                deliveries.sent(d.id(), attempts, clock.instant());
                count(d, "sent");
            } catch (RuntimeException e) {
                Instant now = clock.instant();
                String error = describe(e);
                Optional<Instant> next = retryPolicy.nextAttempt(attempts, now);
                if (next.isPresent()) {
                    deliveries.retryAt(d.id(), attempts, next.get(), error, now);
                    count(d, "retry");
                } else {
                    deliveries.failed(d.id(), attempts, error, now);
                    count(d, "failed");
                    log.warn("gave up delivering notification to {} {} after {} attempts: {}", d.channel(),
                            d.target(), attempts, error);
                }
            }
        }
        return due.size();
    }

    private void send(DueDelivery d) {
        switch (d.channel()) {
            case WEBHOOK -> {
                URI url = routing.webhookUrl(d.target())
                        .orElseThrow(() -> new IllegalStateException("webhook " + d.target() + " is not configured"));
                webhooks.post(url, d.title() + "\n" + d.body());
            }
            case EMAIL -> email.send(d.target(), "[ForgeFlow] " + d.title(), d.body());
        }
    }

    private void count(DueDelivery d, String outcome) {
        metrics.counter("notification.deliveries", "channel", d.channel().name(), "outcome", outcome).increment();
    }

    private static String describe(RuntimeException e) {
        String message = Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
        return message.length() <= MAX_ERROR_LENGTH ? message : message.substring(0, MAX_ERROR_LENGTH);
    }
}
