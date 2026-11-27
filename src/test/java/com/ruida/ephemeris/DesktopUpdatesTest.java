package com.ruida.ephemeris;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class DesktopUpdatesTest {
    @TempDir Path dir;
    private final DesktopUpdates.Version old = DesktopUpdates.Version.parse("1.2.9");
    private final DesktopUpdates.Version next = DesktopUpdates.Version.parse("1.2.10");

    @Test void logsUseBeijingDateEvenAcrossMidnight() {
        assertEquals("2026-11-28 00:30:01.999 +08:00", Bridge.LOG_TIME.format(Instant.parse("2026-11-27T16:30:01.999Z")));
    }

    private String metadata(String digest) {
        return """
                {"tag_name":"v1.2.10","draft":false,"prerelease":false,
                "assets":[{"name":"ephemeris-bridge.jar","size":16384,"digest":"%s"}]}
                """.formatted(digest);
    }

    @Test void selectsNewerStableReleaseWithVerifiedAsset() throws IOException {
        String json = metadata("sha256:" + "a".repeat(64));
        var check = DesktopUpdates.parseRelease(json, old);
        assertEquals(next, check.upgrade().orElseThrow().version());
        assertEquals("当前 v1.2.9，可升级至 v1.2.10", check.description(old));
        var current = DesktopUpdates.parseRelease(json, next);
        assertTrue(current.upgrade().isEmpty());
        assertEquals("当前 v1.2.10，已是最新版本", current.description(next));
        assertThrows(IOException.class, () -> DesktopUpdates.parseRelease(json.replace("false","true"), old));
        assertThrows(IOException.class, () -> DesktopUpdates.parseRelease(metadata(""), old));
        assertThrows(IOException.class, () -> DesktopUpdates.parseRelease(json.replace("ephemeris-bridge.jar","other.jar"), old));
    }

    @Test void distinguishesAnInstalledVersionAheadOfThePublishedOne() throws IOException {
        var installed = DesktopUpdates.Version.parse("1.3.0");
        var result = DesktopUpdates.parseRelease(metadata("sha256:" + "a".repeat(64)), installed);
        assertTrue(result.upgrade().isEmpty());
        assertEquals("当前 v1.3.0 高于 GitHub 稳定版 v1.2.10", result.description(installed));
    }

    private byte[] jar(String version) throws IOException {
        var data = new ByteArrayOutputStream();
        try (var out = new JarOutputStream(data)) {
            out.putNextEntry(new JarEntry(DesktopUpdates.VERSION_FILE));
            out.write(("version=" + version).getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new JarEntry("com/ruida/ephemeris/DesktopApp.class"));
            out.closeEntry();
        }
        return data.toByteArray();
    }

    private DesktopUpdates.Release release(byte[] bytes) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        return new DesktopUpdates.Release(next, "v" + next, bytes.length, hash);
    }

    @Test void switchesOnlyAfterVerifiedDownloadAndSkipsCorruptCache() throws Exception {
        byte[] valid = jar(next.toString());
        var release = release(valid);
        DesktopUpdates.install(dir, release, new ByteArrayInputStream(valid));
        Path selected = DesktopUpdates.newestInstalled(dir, old).orElseThrow();
        assertArrayEquals(valid, Files.readAllBytes(selected));
        assertTrue(DesktopUpdates.newestInstalled(dir, next).isEmpty());
        byte[] corrupt = valid.clone();
        corrupt[0]++;
        assertThrows(IOException.class, () -> DesktopUpdates.install(dir, release, new ByteArrayInputStream(corrupt)));
        assertThrows(IOException.class, () -> DesktopUpdates.install(dir, release, new ByteArrayInputStream(valid, 0, 10)));
        byte[] wrong = jar("1.2.8");
        assertThrows(IOException.class, () -> DesktopUpdates.install(dir, release(wrong), new ByteArrayInputStream(wrong)));
        assertEquals(selected, DesktopUpdates.newestInstalled(dir, old).orElseThrow());
        try (var files = Files.list(dir)) { assertEquals(1, files.count()); }
        Files.write(selected, corrupt);
        assertTrue(DesktopUpdates.newestInstalled(dir, old).isEmpty());
    }
}
