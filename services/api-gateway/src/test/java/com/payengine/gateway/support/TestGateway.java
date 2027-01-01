package com.payengine.gateway.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import com.jayway.jsonpath.JsonPath;
import com.payengine.gateway.ApiGatewayApplication;
import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A gateway on a free port, and a client that talks to it as a browser or program would. It uses the
 * development workspace, except for {@link #anonymously}.
 */
public final class TestGateway implements AutoCloseable {

    public static final String ORIGIN = "http://localhost:5173";

    public static final String ID = "0b0f2c1e-7f43-4a7e-9d7b-2f0d6b1f7a11";

    public static final String PAYMENT = """
            {"sourceAccountId": "8f0f53a2-3f0e-4f6d-9c33-0f5b5f1f0001", "destinationAccountId": \
            "8f0f53a2-3f0e-4f6d-9c33-0f5b5f1f0002", "amount": 200.00, "currency": "USD"}""";

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();

    private final ConfigurableApplicationContext application;

    private TestGateway(ConfigurableApplicationContext application) {
        this.application = application;
    }

    public static TestGateway start(TestRedis redis, Downstream downstream, String... settings) {
        // Spring would combine two values of the same setting, while the last one counts here.
        Map<String, String> arguments = new LinkedHashMap<>();
        // Many tests send far more requests at once than one visitor may. ConcurrencyLimitIT examines that limit.
        Stream.of(List.of("--server.port=0", "--GATEWAY_ALLOWED_ORIGINS=" + ORIGIN,
                                "--payengine.gateway.concurrency.total=1000",
                                "--payengine.gateway.concurrency.per-workspace=1000"), redis.asArguments(),
                        downstream.asArguments(), List.of(settings))
                .flatMap(List::stream)
                .forEach(argument -> arguments.put(argument.substring(0, argument.indexOf('=')), argument));
        return new TestGateway(new SpringApplicationBuilder(ApiGatewayApplication.class)
                .run(arguments.values().toArray(String[]::new)));
    }

    /** Settings for a quota that does not refill while a test runs. */
    public static String[] quota(String category, int burst) {
        String prefix = "--payengine.gateway.rate-limits." + category;
        return new String[] {prefix + ".requests=1", prefix + ".per=1d", prefix + ".burst=" + burst};
    }

    public <T> T bean(Class<T> type) {
        return application.getBean(type);
    }

    public double metric(String name, String... tags) {
        return bean(MeterRegistry.class).find(name).tags(tags).meters().stream()
                .flatMap(meter -> StreamSupport.stream(meter.measure().spliterator(), false))
                .filter(measurement -> measurement.getStatistic().name().equals("COUNT"))
                .mapToDouble(measurement -> measurement.getValue()).sum();
    }

    public int port() {
        return Integer.parseInt(application.getEnvironment().getProperty("local.server.port"));
    }

    public Response get(String path, String... headers) {
        return send("GET", path, null, headers);
    }

    public Response post(String path, String json, String... headers) {
        return send("POST", path, json, with(headers, "Content-Type", "application/json"));
    }

    public Response pay(String key, String... headers) {
        return post("/api/v1/payments", PAYMENT, with(headers, "Idempotency-Key", key));
    }

    public Response send(String method, String path, String body, String... headers) {
        return new Response(sendAsync(method, path, body, headers).join());
    }

    /** Sends all requests at once and waits for the answers. */
    public static List<Response> concurrently(int count,
            IntFunction<CompletableFuture<HttpResponse<String>>> request) {
        List<CompletableFuture<HttpResponse<String>>> sent = IntStream.range(0, count).mapToObj(request).toList();
        return sent.stream().map(CompletableFuture::join).map(Response::new).toList();
    }

    public CompletableFuture<HttpResponse<String>> sendAsync(String method, String path, String body,
            String... headers) {
        return sendAnonymously(method, path, body, with(headers, "X-Development-Access", "true"));
    }

    /** Only with the given headers, like somebody whom the gateway does not know. */
    public Response anonymously(String method, String path, String body, String... headers) {
        return new Response(sendAnonymously(method, path, body, headers).join());
    }

    public CompletableFuture<HttpResponse<String>> sendAnonymously(String method, String path, String body,
            String... headers) {
        BodyPublisher content = body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port() + path))
                .timeout(Duration.ofSeconds(30)).method(method, content);
        if (headers.length > 0) {
            request.headers(headers);
        }
        return http.sendAsync(request.build(), BodyHandlers.ofString());
    }

    public HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        return http.send(request.build(), BodyHandlers.ofString());
    }

    public static String[] with(String[] headers, String name, String value) {
        List<String> all = new ArrayList<>(List.of(headers));
        all.add(name);
        all.add(value);
        return all.toArray(String[]::new);
    }

    @Override
    public void close() {
        application.close();
    }

    public record Response(HttpResponse<String> http) {

        public int status() {
            return http.statusCode();
        }

        public String header(String name) {
            return http.headers().firstValue(name).orElse(null);
        }

        public String body() {
            return http.body();
        }

        public <T> T json(String path) {
            return JsonPath.read(http.body(), path);
        }

        /** Checks everything that all errors of the gateway have in common. */
        public Response assertProblem(int status, String code) {
            assertThat(status()).as(body()).isEqualTo(status);
            assertThat(header("Content-Type")).isEqualTo("application/problem+json");
            assertThat(this.<String>json("$.code")).isEqualTo(code);
            assertThat(this.<Integer>json("$.status")).isEqualTo(status);
            assertThat(this.<String>json("$.title")).isNotBlank();
            assertThat(this.<String>json("$.detail")).isNotBlank();
            assertThat(this.<String>json("$.timestamp")).isNotBlank();
            assertThat(this.<String>json("$.instance")).isEqualTo(http.request().uri().getRawPath());
            assertThat(this.<String>json("$.correlationId")).isEqualTo(header("X-Correlation-Id")).isNotBlank();
            assertThat(body()).doesNotContain("127.0.0.1", "localhost", "Exception", "payengine:", "com.payengine");
            return this;
        }
    }
}
