package io.forgeflow.notification.adapter.delivery;

import io.forgeflow.notification.NotificationProperties;
import io.forgeflow.notification.application.port.EmailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
class JavaMailEmailSender implements EmailSender {

    private final JavaMailSender mail;
    private final String from;

    JavaMailEmailSender(JavaMailSender mail, NotificationProperties properties) {
        this.mail = mail;
        this.from = properties.delivery().email().from();
    }

    @Override
    public void send(String to, String subject, String body) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body + "\n\n-- \nForgeFlow X");
        mail.send(message);
    }
}
