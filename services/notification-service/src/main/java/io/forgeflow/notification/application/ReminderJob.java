package io.forgeflow.notification.application;

import io.forgeflow.notification.NotificationProperties;
import io.forgeflow.notification.application.port.CaseProjections;
import io.forgeflow.notification.application.port.NotificationRepository;
import io.forgeflow.notification.domain.NotificationRules;
import io.forgeflow.notification.domain.PendingDecision;
import io.forgeflow.notification.domain.ScheduledWork;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Chases what nobody has acted on: decisions waiting too long and scheduled work whose day has
 * passed. Every reminder is sent once (its dedup key and the projection flag both say so), so
 * running this on several instances at once is harmless.
 */
@Component
public class ReminderJob {

    private static final Logger log = LoggerFactory.getLogger(ReminderJob.class);

    private final CaseProjections projections;
    private final NotificationService service;
    private final NotificationRepository notifications;
    private final NotificationProperties properties;
    private final Clock clock;

    public ReminderJob(CaseProjections projections, NotificationService service,
                       NotificationRepository notifications, NotificationProperties properties, Clock clock) {
        this.projections = projections;
        this.service = service;
        this.notifications = notifications;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${notification.check-interval:5m}",
            initialDelayString = "${notification.check-interval:5m}")
    @Transactional
    public void check() {
        Instant now = clock.instant();
        int sent = 0;
        for (PendingDecision d : projections.undecidedAndNotRemindedSince(now.minus(properties.decisionOverdueAfter()))) {
            sent += service.publish(NotificationRules.decisionWaiting(d, now));
            projections.reminded(d.id());
        }
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        for (ScheduledWork w : projections.scheduledBeforeAndNotFlagged(today)) {
            sent += service.publish(NotificationRules.workOverdue(w, today, now));
            projections.flaggedOverdue(w.workOrderId(), w.scheduledFor());
        }
        if (sent > 0) {
            log.info("sent {} reminders", sent);
        }
    }

    @Scheduled(fixedDelayString = "6h", initialDelayString = "10m")
    @Transactional
    public void purgeExpired() {
        int removed = notifications.purgeCreatedBefore(clock.instant().minus(properties.retention()));
        if (removed > 0) {
            log.info("purged {} notifications older than {}", removed, properties.retention());
        }
    }
}
