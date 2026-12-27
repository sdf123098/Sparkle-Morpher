package com.micaftic.morpher.client.gui.resource.station;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.gui.resource.ModelRepoClient;
import com.micaftic.morpher.client.gui.resource.ResourceStationConfig;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * HTTP transport layer (R1.2.x §24.4 Resource Station split).
 *
 * <p>Verbatim move of the {@code ModelRepoClient.read(...)} family plus the timing /
 * throughput helpers, the shared constants and the {@code monitor} logging helper.
 * Behaviour is identical to the legacy in-class implementation.
 */
public final class HttpTransport {
    public static final String USER_AGENT = "SparkleMorpher-ResourceStation";
    public static final String GITHUB_ACCEPT = "application/vnd.github+json";
    public static final String GITHUB_API_VERSION = "2022-11-28";
    public static final String CACHE_BUSTER_PARAM = "ysm_refresh";
    public static final int LOW_SPEED_BYTES_PER_SECOND = 8 * 1024;
    public static final int LOW_SPEED_GRACE_MS = 7000;
    public static final int LOW_SPEED_WINDOW_MS = 5000;

    private HttpTransport() {
    }

    public static byte[] read(String url, int timeoutMs, int maxBytes) throws IOException {
        return read(url, timeoutMs, maxBytes, null, null, "read");
    }

    public static byte[] read(String url, int timeoutMs, int maxBytes, ModelRepoClient.ProgressListener listener) throws IOException {
        return read(url, timeoutMs, maxBytes, listener, null, "read");
    }

    public static byte[] read(String url, int timeoutMs, int maxBytes, ResourceStationConfig.State config, String operation) throws IOException {
        return read(url, timeoutMs, maxBytes, null, config, operation);
    }

    public static byte[] read(String url, int timeoutMs, int maxBytes, ModelRepoClient.ProgressListener listener, ResourceStationConfig.State config, String operation) throws IOException {
        return read(url, timeoutMs, maxBytes, listener, config, operation, -1L);
    }

    public static byte[] read(String url, int timeoutMs, int maxBytes, ModelRepoClient.ProgressListener listener, ResourceStationConfig.State config, String operation, long expectedBytes) throws IOException {
        return runInterruptibly(listener, () -> readDirect(url, timeoutMs, maxBytes, listener, config, operation, expectedBytes));
    }

    static <T> T runInterruptibly(ModelRepoClient.ProgressListener listener, Callable<T> operation) throws IOException {
        return InterruptibleResourceRequest.call(listener, operation);
    }

    static final HttpClient SHARED_CLIENT = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static byte[] readDirect(String url, int timeoutMs, int maxBytes, ModelRepoClient.ProgressListener listener, ResourceStationConfig.State config, String operation, long expectedBytes) throws IOException {
        checkCancelled(listener);
        long start = System.nanoTime();
        boolean bypassCache = shouldBypassCache(operation);
        String requestUrl = bypassCache ? withCacheBuster(url) : url;
        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(URI.create(requestUrl))
                .GET()
                .timeout(Duration.ofMillis(Math.max(1, timeoutMs)))
                .header("User-Agent", USER_AGENT);
        if (bypassCache) {
            reqBuilder.header("Cache-Control", "no-cache, no-store, max-age=0")
                    .header("Pragma", "no-cache");
        }
        if (url.contains("api.github.com")) {
            reqBuilder.header("Accept", GITHUB_ACCEPT)
                    .header("X-GitHub-Api-Version", GITHUB_API_VERSION);
        }
        monitor(config, "HTTP start op={} url={} timeoutMs={} maxBytes={}", operation, url, timeoutMs, maxBytes);
        CompletableFuture<HttpResponse<InputStream>> responseFuture = SHARED_CLIENT.sendAsync(
                reqBuilder.build(), HttpResponse.BodyHandlers.ofInputStream());
        AtomicReference<InputStream> activeStream = new AtomicReference<>();
        Runnable unregister = listener == null ? () -> {} : listener.onCancel(() -> {
            responseFuture.cancel(true);
            InputStream stream = activeStream.getAndSet(null);
            if (stream != null) {
                Thread closer = new Thread(() -> {
                    try { stream.close(); } catch (Throwable ignored) {}
                }, "SM-HTTP-Cancel");
                closer.setDaemon(true);
                closer.start();
            }
        });
        try {
            HttpResponse<InputStream> response;
            try {
                response = responseFuture.get(Math.max(1, timeoutMs), TimeUnit.MILLISECONDS);
            } catch (CancellationException cancelled) {
                throw new CancellationException("cancelled");
            } catch (InterruptedException interrupted) {
                responseFuture.cancel(true);
                Thread.currentThread().interrupt();
                throw new CancellationException("cancelled");
            } catch (TimeoutException timeout) {
                responseFuture.cancel(true);
                throw new IOException("HTTP timeout after " + timeoutMs + "ms", timeout);
            } catch (ExecutionException failed) {
                checkCancelled(listener);
                Throwable cause = failed.getCause();
                if (cause instanceof IOException io) throw io;
                throw new IOException(cause == null ? failed : cause);
            }
            int code = response.statusCode();
            int length = (int) response.headers().firstValueAsLong("Content-Length").orElse(-1L);
            String contentType = response.headers().firstValue("Content-Type").orElse(null);
            monitor(config, "HTTP response op={} url={} code={} contentLength={} contentType={}", operation, url, code, length, contentType);
            try (InputStream in = response.body()) {
                activeStream.set(in);
                checkCancelled(listener);
                if (code < 200 || code >= 300) {
                    throw new IOException("HTTP " + code);
                }
                if (length > maxBytes) {
                    throw new IOException("File exceeds limit");
                }
                int progressTotal = progressTotal(length, expectedBytes, maxBytes);
                if (listener != null) {
                    listener.onProgress(0, progressTotal);
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                int total = 0;
                long speedWindowStarted = System.nanoTime();
                int speedWindowBytes = 0;
                while ((read = in.read(buffer)) >= 0) {
                    checkCancelled(listener);
                    if (read == 0) {
                        continue;
                    }
                    long now = System.nanoTime();
                    total += read;
                    speedWindowBytes += read;
                    if (total > maxBytes) {
                        throw new IOException("File exceeds limit");
                    }
                    out.write(buffer, 0, read);
                    if (listener != null) {
                        listener.onProgress(total, progressTotal, bytesPerSecond(total, start, now));
                    }
                    if (progressTotal > 0 && total >= progressTotal) {
                        break;
                    }
                    long elapsedMs = elapsedMs(start, now);
                    long windowMs = elapsedMs(speedWindowStarted, now);
                    if (elapsedMs >= LOW_SPEED_GRACE_MS && windowMs >= LOW_SPEED_WINDOW_MS) {
                        long windowSpeed = bytesPerSecond(speedWindowBytes, speedWindowStarted, now);
                        if (windowSpeed > 0 && windowSpeed < LOW_SPEED_BYTES_PER_SECOND) {
                            throw new IOException("Download too slow: " + formatSpeed(windowSpeed));
                        }
                        speedWindowStarted = now;
                        speedWindowBytes = 0;
                    }
                }
                byte[] data = out.toByteArray();
                checkCancelled(listener);
                if (listener != null && progressTotal > 0) {
                    listener.onProgress(data.length, progressTotal, bytesPerSecond(data.length, start, System.nanoTime()));
                }
                monitor(config, "HTTP complete op={} url={} bytes={} elapsedMs={}", operation, url, data.length, elapsedMs(start));
                return data;
            }
        } catch (IOException error) {
            checkCancelled(listener);
            throw error;
        } finally {
            activeStream.set(null);
            unregister.run();
        }
    }

    public static int progressTotal(int contentLength, long expectedBytes, int maxBytes) {
        if (contentLength > 0) {
            return contentLength;
        }
        if (expectedBytes > 0 && expectedBytes <= maxBytes && expectedBytes <= Integer.MAX_VALUE) {
            return (int) expectedBytes;
        }
        return 0;
    }

    public static void checkCancelled(ModelRepoClient.ProgressListener listener) {
        if (Thread.currentThread().isInterrupted() || listener != null && listener.isCancelled()) {
            throw new java.util.concurrent.CancellationException();
        }
    }

    public static boolean shouldBypassCache(String operation) {
        return "index".equals(operation)
                || "preview".equals(operation)
                || "github-json".equals(operation)
                || "github-read".equals(operation)
                || "github-archive".equals(operation)
                || operation != null && operation.startsWith("jsdelivr");
    }

    public static String withCacheBuster(String url) {
        String base = url;
        String fragment = "";
        int fragmentIndex = base.indexOf('#');
        if (fragmentIndex >= 0) {
            fragment = base.substring(fragmentIndex);
            base = base.substring(0, fragmentIndex);
        }
        char separator = base.contains("?") ? '&' : '?';
        return base + separator + CACHE_BUSTER_PARAM + '=' + System.currentTimeMillis() + fragment;
    }

    public static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    public static long elapsedMs(long startNanos, long nowNanos) {
        return (nowNanos - startNanos) / 1_000_000L;
    }

    public static long bytesPerSecond(int bytes, long startNanos, long nowNanos) {
        long elapsedNanos = Math.max(1L, nowNanos - startNanos);
        return Math.max(0L, bytes * 1_000_000_000L / elapsedNanos);
    }

    public static String formatSpeed(long bytesPerSecond) {
        if (bytesPerSecond < 1024) {
            return bytesPerSecond + " B/s";
        }
        if (bytesPerSecond < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB/s", bytesPerSecond / 1024.0);
        }
        return String.format(Locale.ROOT, "%.2f MB/s", bytesPerSecond / (1024.0 * 1024.0));
    }

    public static void monitor(ResourceStationConfig.State config, String message, Object... args) {
        if (com.micaftic.morpher.core.config.ConfigPolicies.diagnostics().resourceStationMonitorLog()) {
            YesSteveModel.LOGGER.info("[SM-RESOURCE] " + message, args);
        }
    }
}
