package com.ruida.ephemeris;

import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.jar.JarFile;
import java.util.regex.*;
import java.util.stream.Stream;

/** Only stable releases of this repository are eligible for unattended loading. */
final class DesktopUpdates {
    static final String REPO = "a8848504/ephemeris-bridge";
    static final String ASSET = "ephemeris-bridge.jar";
    static final String VERSION_FILE = "bridge-version.properties";
    private static final long MAX_SIZE = 64L * 1024 * 1024;
    private static final Pattern CACHED = Pattern.compile("([0-9]+\\.[0-9]+\\.[0-9]+)-([0-9a-f]{64})\\.jar");
    static final Version CURRENT;
    static {
        try (InputStream in = DesktopUpdates.class.getResourceAsStream("/" + VERSION_FILE)) {
            CURRENT = versionFrom(in);
        } catch (IOException e) { throw new ExceptionInInitializerError(e); }
    }

    record Version(int major, int minor, int patch) implements Comparable<Version> {
        static Version parse(String value) {
            if (!value.matches("(0|[1-9][0-9]{0,8})(\\.(0|[1-9][0-9]{0,8})){2}"))
                throw new IllegalArgumentException("版本号格式无效");
            String[] n = value.split("\\.");
            return new Version(Integer.parseInt(n[0]), Integer.parseInt(n[1]), Integer.parseInt(n[2]));
        }
        public int compareTo(Version other) {
            int result = Integer.compare(major, other.major);
            if (result == 0) result = Integer.compare(minor, other.minor);
            if (result == 0) result = Integer.compare(patch, other.patch);
            return result;
        }
        public String toString() { return major + "." + minor + "." + patch; }
    }

    record Release(Version version, String tag, long size, String hash) {}
    record Check(Version latestVersion, Optional<Release> upgrade) {
        String description(Version current) {
            if (upgrade.isPresent()) return "当前 v" + current + "，可升级至 v" + latestVersion;
            if (current.equals(latestVersion)) return "当前 v" + current + "，已是最新版本";
            return "当前 v" + current + " 高于 GitHub 稳定版 v" + latestVersion;
        }
    }

    private static Version versionFrom(InputStream in) throws IOException {
        if (in == null) throw new IOException("升级包缺少版本信息");
        Properties values = new Properties();
        values.load(in);
        return Version.parse(values.getProperty("version", ""));
    }

    static Path home() {
        String local = System.getenv("LOCALAPPDATA");
        return local == null || local.isBlank() ? Path.of(System.getProperty("user.home"), ".ephemeris-bridge")
                : Path.of(local, "Ruida", "EphemerisBridge");
    }

    Check latest() throws IOException {
        URI uri = URI.create("https://api.github.com/repos/" + REPO + "/releases/latest");
        try (InputStream in = open(uri, "application/vnd.github+json")) {
            byte[] body = in.readNBytes(1024 * 1024 + 1);
            if (body.length > 1024 * 1024) throw new IOException("GitHub 版本信息过大");
            return parseRelease(new String(body, StandardCharsets.UTF_8), CURRENT);
        }
    }

    static Check parseRelease(String json, Version current) throws IOException {
        try {
            JSONObject release = new JSONObject(json);
            if (release.getBoolean("draft") || release.getBoolean("prerelease")) throw new IOException("GitHub 未返回正式发布的稳定版");
            String tag = release.getString("tag_name");
            Version version = Version.parse(tag.startsWith("v") ? tag.substring(1) : tag);
            if (version.compareTo(current) <= 0) return new Check(version, Optional.empty());
            for (Object obj : release.getJSONArray("assets")) {
                if (!(obj instanceof JSONObject asset) || !ASSET.equals(asset.optString("name"))) continue;
                String digest = asset.optString("digest");
                long size = asset.getLong("size");
                if (!digest.matches("sha256:[0-9a-f]{64}") || size <= 0 || size > MAX_SIZE)
                    throw new IOException("GitHub 升级包缺少有效的大小或 SHA-256");
                return new Check(version, Optional.of(new Release(version, tag, size, digest.substring(7))));
            }
            throw new IOException("此版本尚未发布 " + ASSET);
        } catch (JSONException | IllegalArgumentException e) { throw new IOException("GitHub 版本信息格式无效", e); }
    }

    private static InputStream open(URI uri, String accept) throws IOException {
        for (int n = 0; n < 6; n++) {
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null || uri.getRawUserInfo() != null ||
                    !(host.equals("api.github.com") || host.equals("github.com") || host.endsWith(".githubusercontent.com")))
                throw new IOException("下载地址不属于 GitHub");
            HttpURLConnection http = (HttpURLConnection) uri.toURL().openConnection();
            http.setInstanceFollowRedirects(false);
            http.setConnectTimeout(10000);
            http.setReadTimeout(30000);
            http.setRequestProperty("Accept", accept);
            http.setRequestProperty("User-Agent", "EphemerisBridge/" + CURRENT);
            int code = http.getResponseCode();
            if (code == 200) {
                return new FilterInputStream(http.getInputStream()) {
                    @Override public void close() throws IOException {
                        try { super.close(); } finally { http.disconnect(); }
                    }
                };
            }
            String location = http.getHeaderField("Location");
            http.disconnect();
            if (code >= 300 && code < 400 && location != null) { uri = uri.resolve(location); continue; }
            if (code == 403 || code == 429) throw new IOException("GitHub 暂时限制访问，请稍后重试（HTTP " + code + "）");
            throw new IOException("GitHub 返回 HTTP " + code);
        }
        throw new IOException("GitHub 下载地址重定向次数过多");
    }

    void download(Release release) throws IOException {
        URI uri = URI.create("https://github.com/" + REPO + "/releases/download/" + release.tag + "/" + ASSET);
        try (InputStream in = open(uri, "application/octet-stream")) {
            install(home().resolve("updates"), release, in);
        }
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    static void install(Path dir, Release release, InputStream data) throws IOException {
        Files.createDirectories(dir);
        Path temp = Files.createTempFile(dir, ".download-", ".tmp");
        try {
            MessageDigest digest = sha256();
            try (OutputStream out = Files.newOutputStream(temp)) {
                byte[] buf = new byte[32768];
                long total = 0;
                for (int count; (count = data.read(buf)) != -1;) {
                    total += count;
                    if (total > release.size) throw new IOException("下载内容超过发布大小");
                    out.write(buf, 0, count);
                    digest.update(buf, 0, count);
                }
                if (total != release.size || !HexFormat.of().formatHex(digest.digest()).equals(release.hash))
                    throw new IOException("升级包未通过大小或 SHA-256 校验");
            }
            try (JarFile jar = new JarFile(temp.toFile())) {
                if (jar.getEntry("com/ruida/ephemeris/DesktopApp.class") == null || jar.getEntry(VERSION_FILE) == null)
                    throw new IOException("升级包缺少桌面程序");
                try (InputStream in = jar.getInputStream(jar.getEntry(VERSION_FILE))) {
                    if (!release.version.equals(versionFrom(in))) throw new IOException("升级包与发布版本不一致");
                }
            }
            Path target = dir.resolve(release.version + "-" + release.hash + ".jar");
            try { Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temp); }
    }

    static Optional<Path> newestInstalled(Path dir, Version bundled) throws IOException {
        if (!Files.isDirectory(dir)) return Optional.empty();
        Path newest = null;
        Version best = bundled;
        try (Stream<Path> entries = Files.list(dir)) {
            for (Path file : (Iterable<Path>) entries::iterator) {
                Matcher m = CACHED.matcher(file.getFileName().toString());
                if (!m.matches() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                Version version;
                try { version = Version.parse(m.group(1)); } catch (IllegalArgumentException e) { continue; }
                if (version.compareTo(best) <= 0 || Files.size(file) > MAX_SIZE) continue;
                MessageDigest digest = sha256();
                try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
                    in.transferTo(OutputStream.nullOutputStream());
                }
                if (m.group(2).equals(HexFormat.of().formatHex(digest.digest()))) {
                    newest = file;
                    best = version;
                }
            }
        }
        return Optional.ofNullable(newest);
    }
}
