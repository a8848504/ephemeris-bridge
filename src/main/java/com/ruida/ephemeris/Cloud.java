package com.ruida.ephemeris;

import java.io.*;
import java.net.*;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class Cloud {
    private final Consumer<String> log;
    private record Snapshot(byte[] data, long fetchedAt) {}
    private volatile Snapshot latest;
    private final URL url;
    private final int refreshSeconds, retrySeconds, maxAgeSeconds, resendSeconds, chunkSize, chunkDelayMs;

    Cloud(Settings config, Consumer<String> log) throws IOException {
        this.log = log;
        try {
            URI uri = new URI(config.get("provider.url", ""));
            if ((!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null)
                throw new IllegalArgumentException("厂家地址需包含 http(s) 和主机名");
            url = uri.toURL();
        } catch (URISyntaxException | MalformedURLException e) {
            throw new IllegalArgumentException("厂家地址格式无效，请检查 provider.url");
        }
        refreshSeconds = config.number("provider.refresh.seconds", 14400, 1, 604800);
        retrySeconds = config.number("provider.retry.seconds", 60, 1, 86400);
        maxAgeSeconds = config.number("provider.max.age.seconds", 86400, 1, 2592000);
        resendSeconds = config.number("gateway.resend.seconds", 60, 1, 86400);
        chunkSize = config.ephemerisChunkSize();
        chunkDelayMs = config.number("gateway.chunk.delay.ms", 300, 0, 10000);
    }

    void refreshLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            int delay = refreshSeconds;
            try {
                byte[] bytes = fetch();
                Snapshot previous = latest;
                boolean changed = previous == null || !Arrays.equals(bytes, previous.data);
                latest = new Snapshot(changed ? bytes : previous.data, System.nanoTime());
                if (changed) log.accept("厂家星历已更新 " + Bridge.digest(bytes));
            } catch (IOException e) {
                log.accept("厂家取数失败，稍后重试 (" + e.getClass().getSimpleName() + ")");
                delay = retrySeconds;
            }
            try { TimeUnit.SECONDS.sleep(delay); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    private byte[] fetch() throws IOException {
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/octet-stream, */*");
            conn.setRequestProperty("Content-Type", "application/json");
            int status = conn.getResponseCode();
            if (status != 200) {
                log.accept("厂家返回 HTTP " + status);
                throw new IOException("HTTP status");
            }
            String type = conn.getHeaderField("Content-Type");
            if (type != null) {
                type = type.toLowerCase(Locale.ROOT);
                if (type.contains("json") || type.contains("xml") || type.startsWith("text/"))
                    throw new IOException("预期二进制响应");
            }
            try (var in = conn.getInputStream()) {
                byte[] bytes = in.readNBytes(Frames.MAX_TOTAL + 1);
                long declared = conn.getContentLengthLong();
                if (bytes.length == 0 || bytes.length > Frames.MAX_TOTAL || (declared >= 0 && declared != bytes.length))
                    throw new IOException("厂家数据大小不合法");
                return bytes;
            }
        } finally { conn.disconnect(); }
    }

    // 每条连接独立发送一整轮快照；刷新时不能将两个版本的分片混在同一轮中。
    void pushLoop(Socket socket, OutputStream out) throws IOException, InterruptedException {
        byte[] sent = null;
        long lastSent = 0;
        int sequence = 1;
        while (!socket.isClosed()) {
            Snapshot snapshot = latest;
            long now = System.nanoTime();
            if (snapshot != null && now - snapshot.fetchedAt < TimeUnit.SECONDS.toNanos(maxAgeSeconds)
                    && (sent != snapshot.data || now - lastSent >= TimeUnit.SECONDS.toNanos(resendSeconds))) {
                byte[] data = snapshot.data;
                for (int offset = 0; offset < data.length; offset += chunkSize) {
                    int size = Math.min(chunkSize, data.length - offset);
                    Bridge.write(out, Frames.star(data, offset, size, sequence));
                    sequence = sequence % 255 + 1;
                    if (offset + size < data.length) Thread.sleep(chunkDelayMs);
                }
                sent = data;
                lastSent = System.nanoTime();
                log.accept("已向网关发送完整星历 " + Bridge.digest(data));
            }
            Thread.sleep(500);
        }
    }
}
