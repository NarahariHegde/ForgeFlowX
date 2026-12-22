package io.forgeflow.notification.application.port;

import io.forgeflow.notification.domain.Channel;
import io.forgeflow.notification.domain.Severity;

/** A delivery claimed for sending, with what is to be sent. */
public record DueDelivery(long id, Channel channel, String target, int attempts, Severity severity, String title,
                          String body) {
}
