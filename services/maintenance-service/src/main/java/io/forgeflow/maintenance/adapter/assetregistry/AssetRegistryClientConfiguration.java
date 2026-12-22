package io.forgeflow.maintenance.adapter.assetregistry;

import io.forgeflow.maintenance.MaintenanceProperties;
import java.net.http.HttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

@Configuration(proxyBeanMethods = false)
class AssetRegistryClientConfiguration {

    static final String REGISTRATION = "asset-registry";

    /**
     * Calls are made in this service's own name (client credentials), with explicit
     * timeouts: a slow registry must not stall the consumer that creates work orders.
     */
    @Bean
    AssetRegistryApi assetRegistryApi(RestClient.Builder builder, MaintenanceProperties properties,
                                      ClientRegistrationRepository registrations,
                                      OAuth2AuthorizedClientService authorizedClients) {
        MaintenanceProperties.AssetRegistry settings = properties.assetRegistry();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(settings.connectTimeout()).build());
        requests.setReadTimeout(settings.readTimeout());

        // Works outside a servlet request (Kafka listener threads), unlike the default manager.
        OAuth2ClientHttpRequestInterceptor bearerToken = new OAuth2ClientHttpRequestInterceptor(
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients));
        bearerToken.setClientRegistrationIdResolver(request -> REGISTRATION);

        RestClient client = builder.baseUrl(settings.baseUrl().toString())
                .requestFactory(requests)
                .requestInterceptor(bearerToken)
                .build();
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build()
                .createClient(AssetRegistryApi.class);
    }
}
