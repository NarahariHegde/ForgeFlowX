package io.forgeflow.notification;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * @param decisionOverdueAfter how long a recommendation may wait for a decision before planners are reminded
 * @param checkInterval        how often reminders (waiting decisions, overdue work) are looked for
 * @param retention            how long notifications are kept
 */
@Validated
@ConfigurationProperties("notification")
public record NotificationProperties(@NotNull @Valid Topics topics,
                                     @DefaultValue("4h") @NotNull Duration decisionOverdueAfter,
                                     @DefaultValue("5m") @NotNull Duration checkInterval,
                                     @DefaultValue("90d") @NotNull Duration retention,
                                     @DefaultValue @NotNull @Valid Delivery delivery) {

    public record Topics(@NotBlank String recommendations, @NotBlank String workOrders, @NotBlank String assets,
                         @NotBlank String parts) {
    }

    /**
     * Outbound channels. A delivery is retried with exponential backoff, starting at
     * {@code initialBackoff} and capped at {@code maxBackoff}, until {@code maxAttempts}.
     */
    public record Delivery(@DefaultValue @NotNull @Valid Email email,
                           @Nullable List<@Valid Webhook> webhooks,
                           @DefaultValue("6") @Min(1) @Max(20) int maxAttempts,
                           @DefaultValue("30s") @NotNull Duration initialBackoff,
                           @DefaultValue("1h") @NotNull Duration maxBackoff,
                           @DefaultValue("10s") @NotNull Duration dispatchInterval,
                           @DefaultValue("50") @Min(1) @Max(500) int batchSize) {

        public Delivery {
            webhooks = webhooks == null ? List.of() : List.copyOf(webhooks);
        }

        @Override
        public List<Webhook> webhooks() {
            return Objects.requireNonNull(webhooks);
        }
    }

    /**
     * @param recipients addresses by realm role (e.g. {@code maintenance-planner}) or by username;
     *                   a notification for one person goes to their entry, otherwise to its role's
     */
    public record Email(@DefaultValue("false") boolean enabled,
                        @DefaultValue("forgeflow@localhost") @NotBlank String from,
                        @Nullable Map<String, List<String>> recipients) {

        public Email {
            recipients = recipients == null ? Map.of() : Map.copyOf(recipients);
        }

        @Override
        public Map<String, List<String>> recipients() {
            return Objects.requireNonNull(recipients);
        }
    }

    /**
     * A chat incoming webhook (Slack, Teams, Mattermost...) that accepts {@code {"text": "..."}}.
     *
     * @param roles the audiences it receives; empty means every audience
     */
    public record Webhook(@NotBlank String name, @NotNull URI url, @Nullable List<String> roles) {

        public Webhook {
            roles = roles == null ? List.of() : List.copyOf(roles);
        }

        @Override
        public List<String> roles() {
            return Objects.requireNonNull(roles);
        }
    }
}
