package com.ruida.ephemeris;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class EphemerisSettingsTest {
    @TempDir Path directory;

    private int chunkSize(String configuration) throws Exception {
        Path path = directory.resolve("cloud.properties");
        Files.writeString(path, configuration);
        return new Settings(path).ephemerisChunkSize();
    }

    @Test void usesDefaultChunkSize() throws Exception {
        assertEquals(800, chunkSize(""));
    }

    @Test void acceptsCurrentAndLegacyDeploymentKeys() throws Exception {
        assertEquals(320, chunkSize("gateway.chunk.bytes=320"));
        assertEquals(450, chunkSize("ephemeris.chunk.size=450"));
        assertEquals(450, chunkSize("gateway.chunk.bytes=320\nephemeris.chunk.size=450"));
    }

    @Test void rejectsSizeOutsideWireLimits() {
        assertThrows(IllegalArgumentException.class, () -> chunkSize("ephemeris.chunk.size=0"));
        assertThrows(IllegalArgumentException.class, () -> chunkSize("ephemeris.chunk.size=65535"));
    }
}
