package com.ruida.ephemeris;

import java.io.*;
import java.net.*;
import java.nio.file.Path;
import java.security.*;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Set;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.zip.DataFormatException;
import redis.clients.jedis.exceptions.JedisException;

public final class Bridge {
    static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS XXX", java.util.Locale.ROOT)
            .withZone(ZoneId.of("Asia/Shanghai"));

    static String logLine(String message) {
        return LOG_TIME.format(Instant.now()) + " " + message;
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || (args.length == 1 && args[0].equals("gui"))) {
            System.exit(DesktopLauncher.run());
            return;
        }
        if (args.length != 2 || !(args[0].equals("cloud") || args[0].equals("local"))) {
            System.err.println("用法: java -jar ephemeris-bridge.jar [gui | cloud 配置文件 | local 配置文件]");
            System.exit(2);
        }
        new Bridge(args[0], new Settings(Path.of(args[1])), System.out::println).run(() -> {});
    }

    private final String role, host;
    private final int port, idle;
    private final Semaphore slots;
    private final Cloud cloud;
    private final RedisStore store;
    private final Consumer<String> log;
    private volatile boolean stopping;
    private ServerSocket listener;

    Bridge(String role, Settings settings, Consumer<String> output) throws IOException {
        this.role = role;
        log = message -> output.accept(logLine(message));
        boolean cloudMode = role.equals("cloud");
        cloud = cloudMode ? new Cloud(settings, log) : null;
        store = cloudMode ? null : new RedisStore(settings, log);
        host = settings.get("listen.host", "0.0.0.0");
        if (host.isBlank()) throw new IllegalArgumentException("请填写监听地址");
        port = settings.number("listen.port", cloudMode ? 7120 : 5000, 1, 65535);
        idle = settings.number("gateway.idle.seconds", 180, 1, 86400);
        slots = new Semaphore(settings.number("gateway.max.connections", 32, 1, 1024));
    }

    synchronized void stop() throws IOException {
        stopping = true;
        if (listener != null) listener.close();
    }

    void run(Runnable listening) throws IOException {
        Set<Socket> clients = ConcurrentHashMap.newKeySet();
        ExecutorService workers = Executors.newCachedThreadPool(job -> {
            Thread t = new Thread(job, "ephemeris-worker");
            t.setDaemon(true);
            return t;
        });
        try (ServerSocket server = new ServerSocket()) {
            synchronized (this) {
                if (stopping) return;
                listener = server;
            }
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(host, port));
            log.accept(role + " TCP 监听 " + server.getLocalSocketAddress());
            listening.run();
            if (cloud != null) workers.submit(cloud::refreshLoop);
            while (!stopping) {
                Socket socket = server.accept();
                if (!slots.tryAcquire()) { socket.close(); continue; }
                clients.add(socket);
                workers.submit(() -> {
                    try (socket) {
                        socket.setSoTimeout(idle * 1000);
                        socket.setTcpNoDelay(true);
                        log.accept("网关已连接 " + socket.getRemoteSocketAddress());
                        serve(socket, workers);
                    } catch (IOException | DataFormatException e) {
                        if (!stopping) log.accept("网关连接异常 " + socket.getRemoteSocketAddress() + " " + e.getMessage());
                    } finally {
                        clients.remove(socket);
                        slots.release();
                        log.accept("网关已断开 " + socket.getRemoteSocketAddress());
                    }
                });
            }
        } catch (SocketException e) {
            if (!stopping) throw e;
        } finally {
            synchronized (this) { listener = null; }
            for (Socket socket : clients) {
                try { socket.close(); } catch (IOException ignored) {}
            }
            workers.shutdownNow();
            // 在报告停止之前，待正在进行的 Redis 写入或厂家请求结束。
            try { workers.awaitTermination(35, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    private void serve(Socket socket, ExecutorService workers) throws IOException, DataFormatException {
        var in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        OutputStream out = socket.getOutputStream();
        Future<?> sender = cloud == null ? null : workers.submit(() -> {
            try { cloud.pushLoop(socket, out); }
            catch (IOException e) { if (!stopping) log.accept("发送中断 " + e.getMessage()); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { try { socket.close(); } catch (IOException ignored) {} }
        });
        Frames.Assembly assembly = new Frames.Assembly();
        try {
            Frames.Frame frame;
            while ((frame = Frames.read(in)) != null) {
                if (frame.heartbeat()) {
                    write(out, Frames.encode(new Frames.Frame(frame.device(), 2, frame.payload(), frame.gateway())));
                } else if (store != null) {
                    for (var chunk : Frames.chunks(frame)) {
                        byte[] data = assembly.accept(chunk);
                        if (data != null) {
                            try { store.save(data); }
                            catch (JedisException e) { log.accept("Redis 写入失败，等待云端补发 (" + e.getClass().getSimpleName() + ")"); }
                        }
                    }
                }
            }
        } finally { if (sender != null) sender.cancel(true); }
    }

    static void write(OutputStream out, byte[] frame) throws IOException {
        synchronized (out) { out.write(frame); out.flush(); }
    }

    static String digest(byte[] data) {
        try { return data.length + " bytes SHA-256=" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
