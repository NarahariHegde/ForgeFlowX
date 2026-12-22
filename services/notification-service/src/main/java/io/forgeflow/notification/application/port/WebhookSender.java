package io.forgeflow.notification.application.port;

import java.net.URI;

/** Posts a message to a chat incoming webhook. Throws when the receiver does not accept it. */
public interface WebhookSender {

    void post(URI url, String text);
}
