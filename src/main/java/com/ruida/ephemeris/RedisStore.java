package com.ruida.ephemeris;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.function.Consumer;
import redis.clients.jedis.*;

final class RedisStore {
    private final Consumer<String> log;
    static final byte[] KEY = "EPHEMERIS_KEY".getBytes(StandardCharsets.US_ASCII);
    private final HostAndPort address;
    private final DefaultJedisClientConfig client;
    private final boolean jackson;

    RedisStore(Settings config, Consumer<String> log) {
        this.log = log;
        if (config.get("redis.host", "127.0.0.1").isBlank()) throw new IllegalArgumentException("请填写 Redis 主机");
        address = new HostAndPort(config.get("redis.host", "127.0.0.1"), config.number("redis.port", 6379, 1, 65535));
        var builder = DefaultJedisClientConfig.builder().database(config.number("redis.database", 0, 0, Integer.MAX_VALUE))
                .connectionTimeoutMillis(4000).socketTimeoutMillis(4000);
        String username = config.get("redis.username", ""), password = config.get("redis.password", "");
        if (!username.isEmpty()) builder.user(username);
        if (!password.isEmpty()) builder.password(password);
        client = builder.build();
        String format = config.get("redis.format", "raw");
        if (!format.equals("raw") && !format.equals("jackson-base64")) throw new IllegalArgumentException("redis.format 无效");
        jackson = format.equals("jackson-base64");
    }

    void save(byte[] data) {
        byte[] value = jackson ? ("\"" + Base64.getEncoder().encodeToString(data) + "\"").getBytes(StandardCharsets.US_ASCII) : data;
        try (Jedis jedis = new Jedis(address, client)) {
            if (!"OK".equals(jedis.set(KEY, value))) throw new IllegalStateException("Redis SET 未确认");
        }
        log.accept("星历已写入 EPHEMERIS_KEY " + Bridge.digest(data));
    }
}
