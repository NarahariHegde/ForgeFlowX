package io.forgeflow.notification.application.port;

/** Sends a plain-text e-mail. Throws when the mail server does not accept it. */
public interface EmailSender {

    void send(String to, String subject, String body);
}
