
package com.innowise.orderservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;

@Configuration
public class RestClientConfig {

    @Bean
    public RestClientCustomizer http11RestClientCustomizer() {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .build();

        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(httpClient);

        return builder -> builder.requestFactory(requestFactory);
    }

    @Bean
    public RestClient restClient(
            RestClient.Builder builder,
            @Value("${user-service.url}") String userServiceUrl
    ) {
        return builder
                .baseUrl(userServiceUrl)
                .build();
    }
}
