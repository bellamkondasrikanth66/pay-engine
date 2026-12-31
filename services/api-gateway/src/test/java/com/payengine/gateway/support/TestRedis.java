package com.payengine.gateway.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.PortBinding;
import com.payengine.gateway.ratelimit.RateCategory;
import io.lettuce.core.ExpireArgs;
import io.lettuce.core.KeyValue;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** Redis as docker-compose.yml starts it: with the real script and the restricted login. */
public final class TestRedis implements AutoCloseable {

    private static final String PASSWORD = "test-redis-password";

    /** Shared by the tests that leave it running. */
    private static TestRedis shared;

    private final int port = freePort();

    private final GenericContainer<?> container;

    private RedisClient client;

    private StatefulRedisConnection<String, String> connection;

    public TestRedis() {
        // Docker would choose another port after a restart, so that nobody could reconnect.
        container = new GenericContainer<>(DockerImageName.parse("redis:8.2.13-alpine3.22"))
                .withExposedPorts(6379)
                .withCreateContainerCmdModifier(command -> command.getHostConfig()
                        .withPortBindings(PortBinding.parse("127.0.0.1:" + port + ":6379")))
                .withEnv(Map.of("REDIS_USER", "gateway", "REDIS_PASSWORD", PASSWORD))
                .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../../infrastructure/redis/start.sh")),
                        "/opt/payengine/start.sh")
                .withCommand("sh", "/opt/payengine/start.sh");
        container.start();
    }

    public static synchronized TestRedis shared() {
        if (shared == null) {
            shared = new TestRedis();
        }
        shared.clear();
        return shared;
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
        catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public List<String> asArguments() {
        return List.of("--REDIS_HOST=127.0.0.1", "--REDIS_PORT=" + port, "--REDIS_PASSWORD=" + PASSWORD);
    }

    /** Gives this computer its full quotas back. */
    public void clear() {
        for (RateCategory category : RateCategory.values()) {
            connection().sync().pexpire(key(category), 0);
        }
    }

    public static String key(RateCategory category) {
        return "payengine:rate-limit:" + category.name().toLowerCase(Locale.ROOT) + ":loopback";
    }

    /** Redis contains only the hash of a token. */
    public boolean hasSession(String token) {
        return !connection().sync().hmget("payengine:session:" + hash(token), "workspace").getFirst().isEmpty();
    }

    public String readSession(String token, String field) {
        return connection().sync().hmget("payengine:session:" + hash(token), field).getFirst().getValue();
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes()));
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** @return the units left and the time, in milliseconds, at which they were calculated */
    public Bucket read(RateCategory category) {
        List<KeyValue<String, String>> values = connection().sync().hmget(key(category), "level", "updated");
        return new Bucket(Long.parseLong(values.get(0).getValue()), Long.parseLong(values.get(1).getValue()));
    }

    /** Leaves a client without any request, from now on. */
    public void drain(RateCategory category) {
        List<String> time = connection().sync().time();
        long now = Long.parseLong(time.get(0)) * 1000 + Long.parseLong(time.get(1)) / 1000;
        connection().sync().hset(key(category), Map.of("level", "0", "updated", Long.toString(now)));
        connection().sync().pexpire(key(category), 60_000);
    }

    /** Makes a bucket as if the given time had passed since its last use. */
    public void letTimePass(RateCategory category, long milliseconds) {
        connection().sync().hset(key(category), "updated",
                Long.toString(read(category).updated() - milliseconds));
    }

    /** The login may not ask for the time directly. Redis accepts a later one only if this is true. */
    public boolean expiresWithin(RateCategory category, long milliseconds) {
        return connection().sync().pexpire(key(category), milliseconds, ExpireArgs.Builder.gt());
    }

    private synchronized StatefulRedisConnection<String, String> connection() {
        if (connection == null) {
            client = RedisClient.create(RedisURI.builder().withHost("127.0.0.1").withPort(port)
                    .withAuthentication("gateway", PASSWORD.toCharArray()).build());
            connection = client.connect();
        }
        return connection;
    }

    private static DockerClient docker() {
        return DockerClientFactory.instance().client();
    }

    public void stop() {
        docker().stopContainerCmd(container.getContainerId()).withTimeout(1).exec();
    }

    public void start() {
        docker().startContainerCmd(container.getContainerId()).exec();
    }

    /** The connection stays open, but nobody answers any more. */
    public void freeze() {
        docker().pauseContainerCmd(container.getContainerId()).exec();
    }

    public void unfreeze() {
        docker().unpauseContainerCmd(container.getContainerId()).exec();
    }

    @Override
    public void close() {
        if (client != null) {
            client.shutdown();
        }
        container.stop();
    }

    public record Bucket(long level, long updated) {
    }
}
