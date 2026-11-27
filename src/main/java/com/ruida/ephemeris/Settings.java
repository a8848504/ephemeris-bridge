package com.ruida.ephemeris;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class Settings {
    private final Properties values = new Properties();
    private final Map<String, String> environment;

    Settings(Properties properties) {
        values.putAll(properties);
        environment = Map.of();
    }
    Settings(Path path) throws IOException {
        environment = System.getenv();
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) { values.load(reader); }
    }
    String get(String name, String fallback) {
        String env = "EPH_" + name.toUpperCase(Locale.ROOT).replace('.', '_');
        return environment.getOrDefault(env, values.getProperty(name, fallback));
    }
    int number(String name, int fallback, int min, int max) {
        return parseNumber(name, get(name, Integer.toString(fallback)), min, max);
    }

    int ephemerisChunkSize() {
        final String key = "ephemeris.chunk.size";
        String value = environment.get("EPH_EPHEMERIS_CHUNK_SIZE");
        if (value == null) value = environment.get("EPH_GATEWAY_CHUNK_BYTES");
        if (value == null) value = values.getProperty(key, values.getProperty("gateway.chunk.bytes", "800"));
        return parseNumber(key, value, 1, Frames.MAX_CHUNK);
    }

    private static int parseNumber(String name, String text, int min, int max) {
        int value;
        try { value = Integer.parseInt(text); }
        catch (NumberFormatException e) { throw new IllegalArgumentException(name + " 需要填写整数"); }
        if (value < min || value > max) throw new IllegalArgumentException(name + " 超出范围 " + min + ".." + max);
        return value;
    }
}
