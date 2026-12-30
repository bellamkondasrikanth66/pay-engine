package com.payengine.payment.client;

import java.net.http.HttpClient;

import com.payengine.payment.correlation.CorrelationId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Builds one HTTP client per service. They never retry on their own: whether a financial
 * request may be repeated is decided by the workflow.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ServiceProperties.class)
class ServiceClientConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ServiceClientConfiguration.class);

    @Bean
    RestClient accountServiceHttp(RestClient.Builder builder, ServiceProperties services) {
        return build(builder, "account-service", services.accountService());
    }

    @Bean
    RestClient fraudServiceHttp(RestClient.Builder builder, ServiceProperties services) {
        return build(builder, "fraud-service", services.fraudService());
    }

    @Bean
    RestClient ledgerServiceHttp(RestClient.Builder builder, ServiceProperties services) {
        return build(builder, "ledger-service", services.ledgerService());
    }

    static RestClient build(RestClient.Builder builder, String service, ServiceProperties.Endpoint endpoint) {
        JdkClientHttpRequestFactory http = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(endpoint.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
        http.setReadTimeout(endpoint.responseTimeout());
        return builder.baseUrl(endpoint.url().toString())
                .requestFactory(http)
                .requestInterceptor(forwardCorrelationIdAndLog(service))
                .build();
    }

    private static ClientHttpRequestInterceptor forwardCorrelationIdAndLog(String service) {
        return (request, body, execution) -> {
            request.getHeaders().set(CorrelationId.HEADER, CorrelationId.current());
            long start = System.nanoTime();
            Object result = "no response";
            try {
                var response = execution.execute(request, body);
                result = response.getStatusCode().value();
                return response;
            }
            finally {
                log.atInfo()
                        .addKeyValue("downstreamService", service)
                        .addKeyValue("method", request.getMethod().name())
                        .addKeyValue("path", request.getURI().getPath())
                        .addKeyValue("result", result)
                        .addKeyValue("durationMs", (System.nanoTime() - start) / 1_000_000)
                        .log("Downstream call finished");
            }
        };
    }
}
