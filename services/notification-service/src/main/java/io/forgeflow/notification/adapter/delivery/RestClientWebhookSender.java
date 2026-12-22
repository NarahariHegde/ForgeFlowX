package io.forgeflow.notification.adapter.delivery;

import io.forgeflow.notification.application.port.WebhookSender;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Slack-compatible incoming webhook: {@code POST {"text": "..."}}; any non-2xx answer is a failure. */
@Component
class RestClientWebhookSender implements WebhookSender {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private final RestClient http;

    RestClientWebhookSender(RestClient.Builder builder) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(client);
        requests.setReadTimeout(READ_TIMEOUT);
        this.http = builder.clone().requestFactory(requests).build();
    }

    @Override
    public void post(URI url, String text) {
        http.post().uri(url).contentType(MediaType.APPLICATION_JSON).body(Map.of("text", text))
                .retrieve().toBodilessEntity();
    }
}
