package com.payengine.gateway;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.boot.builder.SpringApplicationBuilder;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A gateway with a doubtful configuration does not start at all. */
class GatewayPropertiesTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            allowed-origins=*                               | must list single origins
            allowed-origins=http://localhost:5173/dashboard | must list single origins
            allowed-origins=https://*.example               | must list single origins
            services.payment.url=http://payment:8082/api    | must consist of scheme, host and port only
            rate-limits.payment-creation.requests=0         | A rate limit needs
            rate-limits.payment-creation.burst=0            | A rate limit needs
            rate-limits.payment-creation.per=0s             | The period of a rate limit
            """)
    void unsafeSettingIsRefused(String setting, String message) {
        SpringApplicationBuilder gateway = new SpringApplicationBuilder(ApiGatewayApplication.class);

        assertThatThrownBy(() -> gateway.run("--server.port=0", "--payengine.gateway." + setting).close())
                .hasStackTraceContaining(message);
    }
}
