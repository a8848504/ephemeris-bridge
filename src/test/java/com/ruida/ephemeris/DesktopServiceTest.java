package com.ruida.ephemeris;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.*;
import java.nio.file.*;
import java.util.Properties;
import java.util.concurrent.*;
import javax.swing.SwingUtilities;
import static org.junit.jupiter.api.Assertions.*;

class DesktopServiceTest {
    @TempDir Path directory;

    @Test void roleProfilesRoundTripSecretsAndLegacyChunkSize() throws Exception {
        FutureTask<Void> test = new FutureTask<>(() -> {
            ProfileForm cloud = new ProfileForm("cloud", directory.resolve("cloud.properties"));
            ProfileForm local = new ProfileForm("local", directory.resolve("local.properties"));
            assertEquals("7100", cloud.values().getProperty("listen.port"));
            assertEquals("7115", local.values().getProperty("listen.port"));
            assertFalse(local.values().containsKey("provider.url"));
            assertFalse(cloud.values().containsKey("redis.host"));
            Path imported = directory.resolve("legacy.properties");
            String url = "http://example.test/file?compid=sample&token=test%2B%3D";
            Files.writeString(imported, "provider.url=" + url + "\ngateway.chunk.bytes=240\ncustom=保留\n");
            cloud.load(imported);
            cloud.save(cloud.values());
            assertEquals("240", cloud.values().getProperty("ephemeris.chunk.size"));
            cloud.load(cloud.path);
            assertEquals("保留", cloud.values().getProperty("custom"));
            assertEquals(url, cloud.values().getProperty("provider.url"));
            String password = " 空 格:#!\\= ";
            Properties props = local.values();
            props.setProperty("redis.password", password);
            local.save(props);
            local.load(local.path);
            assertEquals(password, local.values().getProperty("redis.password"));
            assertThrows(IllegalArgumentException.class, () -> local.load(cloud.path));
            return null;
        });
        SwingUtilities.invokeAndWait(test);
        test.get();
    }

    @Test void invalidProviderAddressDoesNotExposeToken() {
        Properties p = new Properties();
        p.setProperty("provider.url", "http://bad host/?token=sensitive");
        var error = assertThrows(IllegalArgumentException.class, () -> new Bridge("cloud", new Settings(p), s -> {}));
        assertFalse(error.getMessage().contains("sensitive"));
    }

    @Test void stoppingWithConnectedGatewayAllowsRestartOnSamePort() throws Exception {
        int port;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) { port = probe.getLocalPort(); }
        Properties values = new Properties();
        values.setProperty("listen.host", "127.0.0.1");
        values.setProperty("listen.port", Integer.toString(port));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            for (int i = 0; i < 2; i++) {
                CountDownLatch ready = new CountDownLatch(1);
                Bridge service = new Bridge("local", new Settings(values), line -> {});
                Future<Void> task = executor.submit(() -> { service.run(ready::countDown); return null; });
                try {
                    assertTrue(ready.await(5, TimeUnit.SECONDS));
                    try (Socket client = new Socket("127.0.0.1", port)) {
                        client.setSoTimeout(5000);
                        byte[] heartbeat = Frames.encode(new Frames.Frame(3, 1, new byte[0], new byte[12]));
                        client.getOutputStream().write(heartbeat);
                        assertEquals(2, Frames.read(new java.io.DataInputStream(client.getInputStream())).kind());
                        service.stop();
                        assertEquals(-1, client.getInputStream().read());
                    }
                } finally { service.stop(); }
                task.get(5, TimeUnit.SECONDS);
            }
        } finally { executor.shutdownNow(); }
    }
}
