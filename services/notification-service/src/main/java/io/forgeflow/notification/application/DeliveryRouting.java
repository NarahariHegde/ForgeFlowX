package io.forgeflow.notification.application;

import io.forgeflow.notification.NotificationProperties;
import io.forgeflow.notification.domain.Channel;
import io.forgeflow.notification.domain.Notification;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Which outbound copies a notification gets, from configuration. */
@Component
public class DeliveryRouting {

    public record Target(Channel channel, String target) {
    }

    private final NotificationProperties.Delivery delivery;

    public DeliveryRouting(NotificationProperties properties) {
        this.delivery = properties.delivery();
    }

    /**
     * E-mail goes to the addresses configured for the recipient, or for the audience when the
     * notification is for a whole role (a personal notification is never mailed to the whole
     * role). Webhooks get every notification for the roles they are configured for; the target
     * of a webhook is its name, so its URL (which often carries a secret) is never stored.
     */
    public List<Target> targetsFor(Notification n) {
        List<Target> targets = new ArrayList<>();
        if (delivery.email().enabled()) {
            String key = n.recipient() != null ? n.recipient() : n.audience();
            for (String address : delivery.email().recipients().getOrDefault(key, List.of())) {
                if (!address.isBlank()) {
                    targets.add(new Target(Channel.EMAIL, address.strip()));
                }
            }
        }
        for (NotificationProperties.Webhook webhook : delivery.webhooks()) {
            if (webhook.roles().isEmpty() || webhook.roles().contains(n.audience())) {
                targets.add(new Target(Channel.WEBHOOK, webhook.name()));
            }
        }
        return List.copyOf(targets);
    }

    public Optional<URI> webhookUrl(String name) {
        return delivery.webhooks().stream().filter(w -> w.name().equals(name)).map(NotificationProperties.Webhook::url)
                .findFirst();
    }
}
