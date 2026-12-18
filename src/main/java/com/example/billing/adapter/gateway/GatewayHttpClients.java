package com.example.billing.adapter.gateway;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Builds the gateway {@link RestClient} on the JDK HTTP client with connect and read timeouts. The HTTP client lives
 * as long as the returned {@link RestClient}; its threads are daemon threads.
 */
public final class GatewayHttpClients {

    private GatewayHttpClients() {
    }

    public static RestClient restClient(String baseUrl, Duration connectTimeout, Duration readTimeout) {
        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(connectTimeout).build());
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }
}
