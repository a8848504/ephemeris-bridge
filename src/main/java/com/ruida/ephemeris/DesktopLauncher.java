package com.ruida.ephemeris;

import java.nio.file.Path;

/** Keeps the original launcher and, on Windows, its temporary JRE alive across GUI updates. */
final class DesktopLauncher {
    private static final int LOCAL = 80, CLOUD = 81, LOCAL_RUNNING = 82, CLOUD_RUNNING = 83;

    static int reopenCode(boolean cloud, boolean running) {
        return running ? (cloud ? CLOUD_RUNNING : LOCAL_RUNNING) : (cloud ? CLOUD : LOCAL);
    }

    static int run() throws Exception {
        int mode = LOCAL;
        Path java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "javaw.exe" : "java");
        do {
            String classes = DesktopUpdates.newestInstalled(DesktopUpdates.home().resolve("updates"), DesktopUpdates.CURRENT)
                    .map(Path::toString).orElse(System.getProperty("java.class.path"));
            String role = (mode == CLOUD || mode == CLOUD_RUNNING) ? "cloud" : "local";
            boolean resume = mode == LOCAL_RUNNING || mode == CLOUD_RUNNING;
            Process child = new ProcessBuilder(java.toString(), "-Dfile.encoding=UTF-8", "-cp", classes,
                    DesktopApp.class.getName(), role, Boolean.toString(resume)).inheritIO().start();
            Thread cleanup = new Thread(child::destroy, "desktop-shutdown");
            Runtime.getRuntime().addShutdownHook(cleanup);
            try { mode = child.waitFor(); }
            finally {
                child.destroy();
                Runtime.getRuntime().removeShutdownHook(cleanup);
            }
        } while (mode >= LOCAL && mode <= CLOUD_RUNNING);
        return mode;
    }
}
