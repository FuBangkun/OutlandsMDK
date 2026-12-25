package io.github.fubangkun.outlandsgradle.internal;

import groovy.json.JsonSlurper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;

public final class Downloader {
    private static final int CONNECT_TIMEOUT_MS = 30_000;
    private static final int READ_TIMEOUT_MS = 180_000;

    private Downloader() {}

    public static void download(String url, Path target, String expectedSha1) throws IOException {
        if (Files.isRegularFile(target) && Files.size(target) > 0) {
            if (expectedSha1 == null
                    || expectedSha1.isBlank()
                    || expectedSha1.equalsIgnoreCase(sha1(target))) {
                return;
            }
        }
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        IOException last = null;
        for (int attempt = 1; attempt <= 4; attempt++) {
            // The destination may be shared by every project using this Gradle user home, so two
            // builds can fetch the same file at once; a per-process name keeps them apart.
            Path tmp =
                    target.resolveSibling(
                            target.getFileName()
                                    + "."
                                    + ProcessHandle.current().pid()
                                    + "-"
                                    + Thread.currentThread().threadId()
                                    + ".part");
            try {
                URLConnection connection = URI.create(url).toURL().openConnection();
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setRequestProperty("User-Agent", "OutlandsGradle/0.1");
                try (InputStream in = connection.getInputStream()) {
                    Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                }
                if (expectedSha1 != null
                        && !expectedSha1.isBlank()
                        && !expectedSha1.equalsIgnoreCase(sha1(tmp))) {
                    throw new IOException("SHA-1 mismatch for " + url);
                }
                try {
                    Files.move(
                            tmp,
                            target,
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return;
            } catch (IOException e) {
                last = e;
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // best effort
                }
                if (attempt < 4) {
                    try {
                        Thread.sleep(500L * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrupted while downloading " + url, interrupted);
                    }
                }
            }
        }
        throw new IOException("Failed to download " + url, last);
    }

    public static void download(String url, Path target) throws IOException {
        download(url, target, null);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> readJson(Path file) throws IOException {
        Object parsed = new JsonSlurper().parse(file.toFile());
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IOException("Expected a JSON object in " + file);
        }
        return (Map<String, Object>) map;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> readJson(String text) {
        Object parsed = new JsonSlurper().parseText(text);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Expected a JSON object");
        }
        return (Map<String, Object>) map;
    }

    public static String sha1(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Unable to compute SHA-1 for " + file, e);
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> obj(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    @SuppressWarnings("unchecked")
    public static java.util.List<Object> list(Object value) {
        return value instanceof java.util.List<?> list ? (java.util.List<Object>) list : null;
    }
}
