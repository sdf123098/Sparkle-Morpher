package com.micaftic.morpher.cloud.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.micaftic.morpher.cloud.CloudInstanceConfig;
import com.micaftic.morpher.core.api.network.state.CloudConnectionStatus;
import com.micaftic.morpher.core.api.network.state.CloudErrorCode;
import com.micaftic.morpher.core.api.network.state.CloudState;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import com.micaftic.morpher.core.api.network.upload.ModelUploadTransport;

/**
 * Asynchronous HTTPS boundary for the selected Cloud instance.
 *
 * <p>Only the configured instance origin is used. Provider and object-store
 * URLs are discovered from the server but are never accepted as request
 * destinations by this class.</p>
 */
public final class CloudHttpClient {
    /**
     * Per-attempt budget for small control requests: auth, discovery, metadata.
     *
     * <p>Two attempts plus backoff must finish inside the edge's ~12 s window
     * before it answers a stalled origin, and a healthy origin answers in about
     * 2.5 s from a consumer line, so this leaves room for a slow one.</p>
     */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(6);
    /**
     * Per-attempt budget for binary payloads. A model asset can be tens of
     * megabytes, so it must not be judged with the control-request budget.
     */
    private static final Duration TRANSFER_TIMEOUT = Duration.ofMinutes(5);
    private static final Duration UPLOAD_TIMEOUT = Duration.ofMinutes(5);
    /** Attempts per request, including the first: 6 s + 300 ms + 6 s ≈ 12.3 s worst case. */
    private static final int ATTEMPTS = 2;
    private static final long RETRY_BASE_MILLIS = 300;

    /** Scheduling only: a retry never blocks a thread while it waits. */
    private static final java.util.concurrent.ScheduledExecutorService RETRY_SCHEDULER =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "SPM-Cloud-Retry");
                thread.setDaemon(true);
                return thread;
            });

    private <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
        var chain = new RetryingResponse<T>();
        send(chain, request, handler, 1);
        return chain;
    }

    /**
     * Send one attempt and decide whether the request may be sent again.
     *
     * <p>Only a lost request is retried: a timeout, a refused or reset
     * connection, a closed channel. An HTTP status is never retried, even a
     * 502/503/504 — a status is an answer, and the layers that own recovery
     * (catalog cold start, the download queue) already re-schedule with their
     * own budget. Retrying here would multiply their backoff.</p>
     */
    private <T> void send(RetryingResponse<T> chain, HttpRequest request,
                          HttpResponse.BodyHandler<T> handler, int attempt) {
        if (chain.stopped()) return;
        CompletableFuture<HttpResponse<T>> call =
                com.micaftic.morpher.core.network.NetworkAccess.cloud(() -> httpClient.sendAsync(request, handler));
        chain.attempt(call);
        call.whenComplete((response, failure) -> {
            chain.finished();
            // Cancellation already settled the chain; a late completion must not revive it.
            if (chain.stopped()) return;
            if (failure == null) {
                chain.complete(response);
                return;
            }
            Throwable cause = unwrapTransport(failure);
            // A preset change or privacy switch cancels in-flight work on purpose.
            // A verdict from the origin, a permanent fault, a body that cannot be
            // produced twice, or the last attempt all surface immediately.
            if (cause instanceof com.micaftic.morpher.core.network.NetworkAccess.Disabled
                    || cause instanceof java.util.concurrent.CancellationException
                    || attempt >= ATTEMPTS
                    || !replayable(request)
                    || !isTransientFailure(cause)) {
                chain.completeExceptionally(cause);
                return;
            }
            RETRY_SCHEDULER.schedule(() -> send(chain, request, handler, attempt + 1),
                    RETRY_BASE_MILLIS << (attempt - 1), java.util.concurrent.TimeUnit.MILLISECONDS);
        });
    }

    /**
     * Retry chain that forwards cancellation to the attempt in flight.
     *
     * <p>A display download is cancelled when the account, world or screen goes
     * away, and that cancel has to reach the HTTP exchange or the body keeps
     * streaming. A plain {@code thenCompose} chain swallows it, so the chain
     * holds the current attempt and cancels it directly.</p>
     */
    private static final class RetryingResponse<T> extends CompletableFuture<HttpResponse<T>> {
        private volatile CompletableFuture<?> inFlight;
        private volatile boolean stopped;

        void attempt(CompletableFuture<?> next) {
            inFlight = next;
            if (stopped || isCancelled()) next.cancel(true);
        }

        void finished() { inFlight = null; }

        boolean stopped() { return stopped || isCancelled(); }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            stopped = true;
            CompletableFuture<?> current = inFlight;
            if (current != null) current.cancel(mayInterruptIfRunning);
            return super.cancel(mayInterruptIfRunning);
        }
    }

    /**
     * Only a request that can be produced twice is retried.
     *
     * <p>GET and HEAD carry no state, PUT and DELETE are idempotent by
     * definition, and a POST is retried only when the caller supplied an
     * {@code Idempotency-Key}. Registration and session creation carry neither,
     * so a timeout there surfaces instead of creating a duplicate or answering
     * "account exists" about the account the player just made.</p>
     */
    private static boolean replayable(HttpRequest request) {
        String method = request.method().toUpperCase(java.util.Locale.ROOT);
        return "GET".equals(method) || "HEAD".equals(method) || "PUT".equals(method) || "DELETE".equals(method)
                || request.headers().firstValue("Idempotency-Key").isPresent();
    }

    /**
     * Failures that mean "the request was lost", never "the answer is no".
     *
     * <p>{@code UnknownHostException} is excluded on purpose: a host that does
     * not resolve will not resolve on a second attempt, and retrying it only
     * multiplies the DNS miss. {@code SSLException} is excluded for the same
     * reason — a certificate verdict does not change because it was asked
     * twice, and retrying it would hide a real problem behind a timeout
     * message.</p>
     */
    private static boolean isTransientFailure(Throwable failure) {
        return failure instanceof java.net.http.HttpTimeoutException
                || failure instanceof java.net.SocketTimeoutException
                || failure instanceof java.net.SocketException
                || failure instanceof java.nio.channels.ClosedChannelException
                || failure instanceof java.io.EOFException;
    }

    /** Peel the wrappers the JDK and CompletableFuture add so the cause can be classified. */
    private static Throwable unwrapTransport(Throwable failure) {
        Throwable current = failure;
        while ((current instanceof CompletionException
                || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    public static final String CLIENT_VERSION_HEADER = "X-SPM-Client-Version";
    public static final String FALLBACK_CLIENT_VERSION = "2.4.0";

    private final CloudInstanceConfig instance;
    private final HttpClient httpClient;
    private final String accessToken;
    private final String clientVersion;
    // Weak identity keys: delayed consumers carry their download epoch without retaining any model bytes.
    private static final java.util.Map<byte[], Long> DISPLAY_BYTE_GENERATIONS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static boolean currentDisplayBytes(byte[] bytes) {
        Long admitted = DISPLAY_BYTE_GENERATIONS.get(bytes);
        return admitted == null || admitted == CloudClientRuntime.displayGeneration();
    }

    private CompletableFuture<HttpResponse<byte[]>> displayResponse(
            CompletableFuture<HttpResponse<byte[]>> request, long generation) {
        var stamped = request.thenApply(response -> {
            if (generation != CloudClientRuntime.displayGeneration())
                throw new java.util.concurrent.CancellationException("Cloud download belongs to an obsolete world or account");
            if (response.body() != null) DISPLAY_BYTE_GENERATIONS.put(response.body(), generation);
            return response;
        });
        stamped.whenComplete((ignored, failure) -> { if (stamped.isCancelled()) request.cancel(true); });
        return trackDisplay(stamped);
    }
    private final java.util.Set<CompletableFuture<?>> displayRequests = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public void cancelDisplayRequests() {
        var pending = java.util.List.copyOf(displayRequests);
        displayRequests.clear();
        pending.forEach(future -> future.cancel(true));
    }

    private <T> CompletableFuture<T> trackDisplay(CompletableFuture<T> request) {
        displayRequests.add(request);
        request.whenComplete((ignored, failure) -> displayRequests.remove(request));
        return request;
    }

    public CloudHttpClient(CloudInstanceConfig instance) {
        this(instance, HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build(), null);
    }

    CloudHttpClient(CloudInstanceConfig instance, HttpClient httpClient) {
        this(instance, httpClient, null);
    }

    public CloudHttpClient(CloudInstanceConfig instance, String accessToken) {
        this(instance, HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build(), accessToken);
    }

    CloudHttpClient(CloudInstanceConfig instance, HttpClient httpClient, String accessToken) {
        this(instance, httpClient, accessToken, resolveClientVersion());
    }

    private CloudHttpClient(CloudInstanceConfig instance, HttpClient httpClient, String accessToken, String clientVersion) {
        this.instance = Objects.requireNonNull(instance, "instance");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
        this.accessToken = accessToken == null || accessToken.isBlank() ? null : accessToken;
        this.clientVersion = normalizeClientVersion(clientVersion);
    }

    public static String resolveClientVersion() {
        try {
            String version = com.micaftic.morpher.core.api.PlatformAPI.getModVersion();
            if (version != null && !version.isBlank() && !"unknown".equalsIgnoreCase(version.trim())) {
                return version.trim();
            }
        } catch (Throwable ignored) {
        }
        return FALLBACK_CLIENT_VERSION;
    }

    private static String normalizeClientVersion(String clientVersion) {
        if (clientVersion == null || clientVersion.isBlank()) {
            return resolveClientVersion();
        }
        return clientVersion.trim();
    }

    public String clientVersion() {
        return clientVersion;
    }

    public CloudHttpClient withClientVersion(String clientVersion) {
        return new CloudHttpClient(instance, httpClient, accessToken, clientVersion);
    }

    public CloudInstanceConfig instance() {
        return instance;
    }

    /** Initial discovery sends no credentials and keeps the user-entered origin authoritative. */
    public static CompletableFuture<CloudInstanceRegistry.CloudInstanceProfile> discoverProfile(String address, String name) {
        return discoverProfile(address, name, HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build());
    }

    static CompletableFuture<CloudInstanceRegistry.CloudInstanceProfile> discoverProfile(String address, String name, HttpClient httpClient) {
        String normalized = Objects.requireNonNull(address, "address").trim();
        if (!normalized.contains("://")) normalized = "https://" + normalized;
        CloudInstanceConfig probe = CloudInstanceConfig.v1("discovery", URI.create(normalized));
        return new CloudHttpClient(probe, httpClient).getJson("/v1/instance").thenApply(body -> {
            try {
                JsonObject root = JsonParser.parseString(body).getAsJsonObject();
                CloudInstanceConfig expected = CloudInstanceConfig.v1(requiredString(root, "instance_id"), probe.origin());
                CloudInstanceInfo info = parseInstanceResponse(expected, body);
                String label = name == null || name.isBlank() ? probe.origin().getHost() : name.trim();
                return new CloudInstanceRegistry.CloudInstanceProfile(info.config(), label);
            } catch (CloudHttpException failure) {
                throw failure;
            } catch (RuntimeException failure) {
                throw new CloudHttpException(200, CloudErrorCode.MALFORMED_MESSAGE, "Malformed Cloud instance response");
            }
        });
    }

    public CompletableFuture<CloudInstanceInfo> discoverInstance() {
        CloudState.setStatus(CloudConnectionStatus.CONNECTING, CloudErrorCode.NONE, instance.instanceId());
        HttpRequest request = requestBuilder("/v1/instance")
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json")
                .GET()
                .build();
        return sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenCompose(response -> {
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        return CompletableFuture.failedFuture(new CloudHttpException(
                                response.statusCode(), errorCodeFrom(response.body()), "Cloud instance discovery failed"));
                    }
                    try {
                        return CompletableFuture.completedFuture(parseInstanceResponse(instance, response.body()));
                    } catch (RuntimeException e) {
                        return CompletableFuture.failedFuture(e);
                    }
                })
                .whenComplete((result, failure) -> {
                    if (failure == null) {
                        CloudState.setStatus(CloudConnectionStatus.READY, CloudErrorCode.NONE, result.config().instanceId());
                    } else {
                        CloudState.setStatus(CloudConnectionStatus.DISCONNECTED, errorCodeFrom(failure), instance.instanceId());
                    }
                });
    }

    public CompletableFuture<String> getJson(String path) {
        // Metadata, not a payload: it must be judged with the control budget, or a
        // stalled directory query would hold the UI for the transfer timeout.
        return getBytes(path, null, null, REQUEST_TIMEOUT).thenCompose(response -> {
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return CompletableFuture.failedFuture(httpFailure(response));
            }
            return CompletableFuture.completedFuture(new String(response.body(), java.nio.charset.StandardCharsets.UTF_8));
        });
    }

    public CompletableFuture<String> postJson(String path, String jsonBody) {
        HttpRequest.Builder builder = requestBuilder(path)
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json");
        return sendAsync(
                        builder.POST(HttpRequest.BodyPublishers.ofString(jsonBody)).build(),
                        HttpResponse.BodyHandlers.ofByteArray())
                .thenCompose(response -> {
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        return CompletableFuture.failedFuture(httpFailure(response));
                    }
                    return CompletableFuture.completedFuture(new String(response.body(), java.nio.charset.StandardCharsets.UTF_8));
                });
    }

    /** Bounded metadata transport for negotiated entity capabilities. */
    CompletableFuture<String> visualJson(String method, String path, String jsonBody, int maxResponseBytes) {
        return visualJson(method,path,jsonBody,maxResponseBytes,null);
    }

    /** The additional credential is allowed only on the offline publication session endpoints. */
    CompletableFuture<String> visualJson(String method, String path, String jsonBody, int maxResponseBytes, String offlineSessionToken) {
        if (!java.util.Set.of("POST", "PUT", "DELETE").contains(method)
                || maxResponseBytes < 1 || maxResponseBytes > 16 * 1024 * 1024) {
            throw new IllegalArgumentException("Invalid visual request budget");
        }
        HttpRequest.Builder builder = requestBuilder(path).timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json").header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        if(offlineSessionToken!=null){
            if(!path.matches("/v1/offline-player-sessions/cos_[0-9a-f]{32}(/appearance)?")||!offlineSessionToken.matches("[A-Za-z0-9_-]{43}"))throw new IllegalArgumentException("Invalid offline session header scope");
            builder.header("X-SPM-Offline-Session",offlineSessionToken);
        }
        HttpRequest request=builder.build();
        return sendAsync(request, info -> new BoundedJsonSubscriber(maxResponseBytes)).thenCompose(response -> {
            if (response.statusCode() < 200 || response.statusCode() >= 300) return CompletableFuture.failedFuture(httpFailure(response));
            try {
                String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(response.body())).toString();
                return CompletableFuture.completedFuture(text);
            } catch (java.nio.charset.CharacterCodingException error) { return CompletableFuture.failedFuture(error); }
        });
    }

    static final class BoundedJsonSubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final int maximum;
        private final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private java.util.concurrent.Flow.Subscription subscription;
        BoundedJsonSubscriber(int maximum) { this.maximum = maximum; }
        public java.util.concurrent.CompletionStage<byte[]> getBody() { return result; }
        public void onSubscribe(java.util.concurrent.Flow.Subscription next) { subscription = next; next.request(1); }
        public void onNext(java.util.List<java.nio.ByteBuffer> buffers) {
            long size = bytes.size();
            for (var buffer : buffers) size += buffer.remaining();
            if (size > maximum) {
                subscription.cancel();
                result.completeExceptionally(new CloudHttpException(200, CloudErrorCode.MESSAGE_TOO_LARGE, "Visual response exceeded its negotiated budget"));
                return;
            }
            for (var buffer : buffers) {
                byte[] chunk = new byte[Math.min(8192, buffer.remaining())];
                while (buffer.hasRemaining()) {
                    int length = Math.min(chunk.length, buffer.remaining());
                    buffer.get(chunk, 0, length); bytes.write(chunk, 0, length);
                }
            }
            subscription.request(1);
        }
        public void onError(Throwable error) { result.completeExceptionally(error); }
        public void onComplete() { result.complete(bytes.toByteArray()); }
    }

    public CompletableFuture<HttpResponse<byte[]>> uploadAsset(byte[] content, String assetId, String assetName, String assetFormat, String rawSha256) {
        return uploadAsset(content, assetId, assetName, assetFormat, rawSha256, java.util.UUID.randomUUID().toString());
    }

    public CompletableFuture<HttpResponse<byte[]>> uploadAsset(byte[] content, String assetId, String assetName, String assetFormat, String rawSha256, String requestId) {
        return uploadAsset(content, assetId, assetName, assetFormat, rawSha256, requestId, "PRIVATE");
    }

    public CompletableFuture<HttpResponse<byte[]>> uploadAsset(byte[] content, String assetId, String assetName, String assetFormat, String rawSha256, String requestId, String visibility) {
        Objects.requireNonNull(content, "content");
        HttpRequest.Builder builder = requestBuilder("/v1/assets")
                .timeout(UPLOAD_TIMEOUT)
                .header("Accept", "application/json")
                .header("Content-Type", "application/octet-stream")
                .header("Idempotency-Key", requiredHeader(requestId, "requestId"))
                .header("X-Asset-Metadata-Encoding", "utf-8-percent")
                .header("X-Asset-Id", metadataHeader(assetId, "assetId"))
                .header("X-Asset-Name", metadataHeader(assetName, "assetName"))
                .header("X-Asset-Format", requiredHeader(assetFormat, "assetFormat"))
                .header("X-Asset-Sha256", requiredHeader(rawSha256, "rawSha256"))
                .header("X-Asset-Visibility", requiredHeader(visibility, "visibility"));
        return sendAsync(builder.POST(HttpRequest.BodyPublishers.ofByteArray(content)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /** Streams a local file into the Cloud request; the file is never materialized as a byte array. */
    public CompletableFuture<HttpResponse<byte[]>> uploadAsset(
            Path source,
            long totalBytes,
            String assetId,
            String assetName,
            String assetFormat,
            String rawSha256,
            String requestId,
            ModelUploadTransport.ProgressListener progress,
            ModelUploadTransport.Cancellation cancellation) {
        return uploadAsset(source, totalBytes, assetId, assetName, assetFormat, rawSha256, requestId, "PRIVATE", progress, cancellation);
    }

    public CompletableFuture<HttpResponse<byte[]>> uploadAsset(
            Path source,
            long totalBytes,
            String assetId,
            String assetName,
            String assetFormat,
            String rawSha256,
            String requestId,
            String visibility,
            ModelUploadTransport.ProgressListener progress,
            ModelUploadTransport.Cancellation cancellation) {
        Objects.requireNonNull(source, "source");
        if (totalBytes <= 0) {
            throw new IllegalArgumentException("totalBytes must be positive");
        }
        Objects.requireNonNull(progress, "progress");
        Objects.requireNonNull(cancellation, "cancellation");
        HttpRequest.Builder builder = requestBuilder("/v1/assets")
                .timeout(UPLOAD_TIMEOUT)
                .header("Accept", "application/json")
                .header("Content-Type", "application/octet-stream")
                .header("Idempotency-Key", requiredHeader(requestId, "requestId"))
                .header("X-Asset-Metadata-Encoding", "utf-8-percent")
                .header("X-Asset-Id", metadataHeader(assetId, "assetId"))
                .header("X-Asset-Name", metadataHeader(assetName, "assetName"))
                .header("X-Asset-Format", requiredHeader(assetFormat, "assetFormat"))
                .header("X-Asset-Sha256", requiredHeader(rawSha256, "rawSha256"))
                .header("X-Asset-Visibility", requiredHeader(visibility, "visibility"));
        HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.ofInputStream(() -> {
            try {
                return new ProgressInputStream(Files.newInputStream(source), totalBytes, progress, cancellation);
            } catch (IOException e) {
                throw new IllegalStateException("Unable to open Cloud upload source", e);
            }
        });
        return sendAsync(builder.POST(body).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    public CompletableFuture<String> putJson(String path, String jsonBody) {
        HttpRequest.Builder builder = requestBuilder(path)
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json");
        return sendAsync(
                        builder.PUT(HttpRequest.BodyPublishers.ofString(jsonBody)).build(),
                        HttpResponse.BodyHandlers.ofByteArray())
                .thenCompose(response -> {
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        return CompletableFuture.failedFuture(httpFailure(response));
                    }
                    return CompletableFuture.completedFuture(new String(response.body(), java.nio.charset.StandardCharsets.UTF_8));
                });
    }

    public CompletableFuture<HttpResponse<byte[]>> getBytes(String path, String range, String ifNoneMatch) {
        return getBytes(path, range, ifNoneMatch, TRANSFER_TIMEOUT);
    }

    private CompletableFuture<HttpResponse<byte[]>> getBytes(String path, String range, String ifNoneMatch, Duration budget) {
        HttpRequest.Builder builder = requestBuilder(path).timeout(budget).header("Accept", "application/octet-stream");
        if (range != null && !range.isBlank()) {
            builder.header("Range", range);
        }
        if (ifNoneMatch != null && !ifNoneMatch.isBlank()) {
            builder.header("If-None-Match", ifNoneMatch);
        }
        long generation = CloudClientRuntime.displayGeneration();
        var request = sendAsync(builder.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        return path.startsWith("/v1/assets/") && path.endsWith("/content") ? displayResponse(request, generation) : request;
    }

    /** Binary download with a hard memory budget; the declared length is checked before the body is read. */
    public CompletableFuture<HttpResponse<byte[]>> getBoundedBytes(String path, long maximumBytes) {
        long generation = CloudClientRuntime.displayGeneration();
        return displayResponse(sendAsync(requestBuilder(path).timeout(TRANSFER_TIMEOUT)
                .header("Accept", "application/octet-stream").GET().build(), boundedBinaryHandler(maximumBytes)), generation);
    }

    /**
     * Anonymous, immutable card image from the public asset route.
     *
     * <p>The credential is deliberately absent: the public route only serves
     * PUBLIC revisions, so a 404 there means "not public or not ready" and must
     * never be treated as an authentication failure. Only the exact thumbnail
     * suffix is accepted, keeping this transport off every other endpoint.</p>
     */
    public CompletableFuture<HttpResponse<byte[]>> getPublicThumbnail(String path, long maximumBytes) {
        if (path == null || !path.startsWith("/v1/public/assets/") || !path.endsWith("/thumbnail")
                || path.contains("..") || path.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid public thumbnail path");
        }
        HttpRequest request = HttpRequest.newBuilder(instance.apiUri(path))
                .timeout(TRANSFER_TIMEOUT)
                .header("Accept", "image/png")
                .GET()
                .build();
        return trackDisplay(sendAsync(request, boundedBinaryHandler(maximumBytes)));
    }

    static HttpResponse.BodyHandler<byte[]> boundedBinaryHandler(long maximumBytes) {
        if (maximumBytes < 1 || maximumBytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid binary byte budget");
        }
        return info -> new BoundedBinarySubscriber((int) maximumBytes,
                info.headers().firstValueAsLong("Content-Length").orElse(-1L));
    }

    static final class BoundedBinarySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final int maximum;
        private final long declared;
        private final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private java.util.concurrent.Flow.Subscription subscription;
        private boolean finished;

        BoundedBinarySubscriber(int maximum, long declared) { this.maximum = maximum; this.declared = declared; }
        public java.util.concurrent.CompletionStage<byte[]> getBody() { return result; }
        public void onSubscribe(java.util.concurrent.Flow.Subscription next) {
            subscription = next;
            if (declared > maximum) { next.cancel(); fail(); return; }
            next.request(1);
        }
        public void onNext(java.util.List<java.nio.ByteBuffer> buffers) {
            if (finished) return;
            long size = bytes.size();
            for (var buffer : buffers) size += buffer.remaining();
            if (size > maximum) { subscription.cancel(); fail(); return; }
            for (var buffer : buffers) {
                byte[] chunk = new byte[Math.min(8192, buffer.remaining())];
                while (buffer.hasRemaining()) {
                    int length = Math.min(chunk.length, buffer.remaining());
                    buffer.get(chunk, 0, length); bytes.write(chunk, 0, length);
                }
            }
            subscription.request(1);
        }
        public void onError(Throwable error) {
            if (finished) return;
            finished = true; result.completeExceptionally(error);
        }
        public void onComplete() {
            if (finished) return;
            finished = true; result.complete(bytes.toByteArray());
        }
        private void fail() {
            if (finished) return;
            finished = true;
            result.completeExceptionally(new CloudHttpException(200, CloudErrorCode.MESSAGE_TOO_LARGE,
                    "Cloud asset exceeded its memory budget"));
        }
    }

    /** Rechecks ACL before accepting a resident resource; never buffers model bytes. */
    public CompletableFuture<Boolean> authorizeAsset(String path, String sha256) {
        String etag = "\"" + sha256 + "\"";
        // The usual answer is an empty 304, but a 200 streams the model, which makes
        // this a transfer rather than a control request.
        var request = requestBuilder(path).timeout(TRANSFER_TIMEOUT)
                .header("If-None-Match", etag).GET().build();
        long policyEpoch = com.micaftic.morpher.core.network.NetworkAccess.state().epoch();
        return trackDisplay(sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())).thenApply(response -> {
            try (var body = response.body()) {
                return com.micaftic.morpher.core.network.NetworkAccess.current(policyEpoch) && (response.statusCode() == 304 || response.statusCode() == 200)
                        && etag.equals(response.headers().firstValue("ETag").orElse(null));
            } catch (IOException failure) {
                return false;
            }
        });
    }

    private HttpRequest.Builder requestBuilder(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(instance.apiUri(path))
                .header(CLIENT_VERSION_HEADER, clientVersion);
        if (accessToken != null) {
            builder.header("Authorization", "Bearer " + accessToken);
        }
        return builder;
    }

    static CloudHttpException httpFailure(HttpResponse<?> response) {
        String body = response.body() instanceof byte[] bytes
                ? new String(bytes, java.nio.charset.StandardCharsets.UTF_8)
                : String.valueOf(response.body());
        String message = "Cloud HTTP request failed";
        try {
            JsonElement value = JsonParser.parseString(body).getAsJsonObject().get("message");
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                String detail = value.getAsString().replaceAll("[\\p{Cntrl}]", " ").trim();
                if (!detail.isBlank()) message = detail.substring(0, Math.min(2048, detail.length()));
            }
        } catch (RuntimeException ignored) { }
        return new CloudHttpException(response.statusCode(), errorCodeFrom(body), message);
    }

    static CloudInstanceInfo parseInstanceResponse(CloudInstanceConfig expected, String body) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            String instanceId = requiredString(root, "instance_id");
            String originText = requiredString(root, "origin");
            String protocol = requiredString(root, "protocol");
            CloudInstanceConfig advertised = CloudInstanceConfig.v1(instanceId, URI.create(originText));
            if (!expected.instanceId().equals(advertised.instanceId()) || !expected.origin().equals(advertised.origin())) {
                throw new CloudHttpException(200, CloudErrorCode.INSTANCE_MISMATCH, "Cloud response changed the trusted instance");
            }
            if (!CloudInstanceConfig.PROTOCOL_V1.equals(protocol)) {
                throw new CloudHttpException(200, CloudErrorCode.PROTOCOL_UNSUPPORTED, "Cloud instance protocol is unsupported");
            }
            JsonObject limits = root.has("limits") && root.get("limits").isJsonObject() ? root.getAsJsonObject("limits") : new JsonObject();
            java.util.Set<String> capabilities = new java.util.HashSet<>();
            if (root.has("capabilities")) {
                if (!root.get("capabilities").isJsonArray() || root.getAsJsonArray("capabilities").size() > 128) throw new IllegalArgumentException("Invalid capabilities");
                for (JsonElement value : root.getAsJsonArray("capabilities")) {
                    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || value.getAsString().length() > 128) throw new IllegalArgumentException("Invalid capability");
                    capabilities.add(value.getAsString());
                }
            }
            return new CloudInstanceInfo(
                    advertised,
                    positiveLimit(limits, "max_message_bytes", 64 * 1024),
                    positiveLimit(limits, "max_snapshot_bytes", 16 * 1024 * 1024),
                    positiveLimit(limits, "max_snapshot_chunk_bytes", 256 * 1024),
                    positiveLimit(limits, "max_asset_bytes", 128L * 1024 * 1024),
                    positiveLimit(limits, "max_subscriptions", 128),
                    positiveLimit(limits, "heartbeat_interval_seconds", 15),
                    positiveLimit(limits, "heartbeat_ttl_seconds", 45),
                    capabilities.contains("player_motion_v1"),
                    parseAuthCapabilities(root),
                    positiveLimit(limits, "max_entity_query_count", 64), capabilities,
                    positiveLimit(limits, "max_visual_state_bytes", 8192),
                    nonnegativeLimit(limits, "max_visual_variables", 32),
                    parsePeerDelivery(root, capabilities));
        } catch (CloudHttpException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new CloudHttpException(200, CloudErrorCode.MALFORMED_MESSAGE, "Malformed Cloud instance response");
        }
    }

    /**
     * Optional experimental policy. Unknown fields and future modes are ignored so older servers,
     * newer servers, and default-off deployments keep their existing behavior.
     */
    private static CloudInstanceInfo.PeerDelivery parsePeerDelivery(JsonObject root, java.util.Set<String> capabilities) {
        if (!capabilities.contains(com.micaftic.morpher.peer.PeerDelivery.CAPABILITY)) return null;
        try {
            JsonElement value = root.get("peer_delivery");
            if (value == null || !value.isJsonObject()) return null;
            JsonObject policy = value.getAsJsonObject();
            JsonElement mode = policy.get("mode");
            if (mode == null || !mode.isJsonPrimitive() || !mode.getAsJsonPrimitive().isString()) return null;
            String name = mode.getAsString();
            if (!com.micaftic.morpher.peer.PeerDelivery.MODE_PREFER_PEER.equals(name)) return null;
            long ttl = optionalPositiveLong(policy, "invite_ttl_seconds", 60);
            long maxOffers = optionalPositiveLong(policy, "max_offers_per_identity", 4);
            return new CloudInstanceInfo.PeerDelivery(name, ttl, maxOffers);
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private static long optionalPositiveLong(JsonObject object, String name, long fallback) {
        JsonElement value = object.get(name);
        if (value == null || value.isJsonNull()) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Invalid optional number: " + name);
        java.math.BigDecimal decimal = value.getAsBigDecimal();
        if (decimal.signum() <= 0 || decimal.stripTrailingZeros().scale() > 0) throw new IllegalArgumentException("Invalid optional number: " + name);
        return decimal.longValueExact();
    }

    private static CloudInstanceInfo.AuthCapabilities parseAuthCapabilities(JsonObject root) {
        if (!root.has("auth")) return null;
        JsonObject auth = root.getAsJsonObject("auth");
        return new CloudInstanceInfo.AuthCapabilities(authFlag(auth, "password_login"), authFlag(auth, "game_identity_login"),
                authFlag(auth, "game_identity_link"), authFlag(auth, "self_registration"));
    }

    private static boolean authFlag(JsonObject auth, String name) {
        if (!auth.has(name)) return true;
        JsonElement value = auth.get(name);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException("Invalid Cloud auth flag: " + name);
        return value.getAsBoolean();
    }

    private static String requiredString(JsonObject root, String name) {
        JsonElement value = root.get(name);
        if (value == null || !value.isJsonPrimitive() || value.getAsString().isBlank()) {
            throw new IllegalArgumentException("Missing Cloud instance field: " + name);
        }
        return value.getAsString();
    }

    private static long positiveLimit(JsonObject object, String name, long fallback) {
        long value = nonnegativeLimit(object, name, fallback);
        if (value == 0) {
            throw new IllegalArgumentException("Cloud limit must be positive: " + name);
        }
        return value;
    }

    private static long nonnegativeLimit(JsonObject object, String name, long fallback) {
        if (!object.has(name)) return fallback;
        JsonElement value = object.get(name);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Invalid Cloud limit: " + name);
        long number = value.getAsBigDecimal().longValueExact();
        if (number < 0) throw new IllegalArgumentException("Negative Cloud limit: " + name);
        return number;
    }

    private static CloudErrorCode errorCodeFrom(Throwable failure) {
        Throwable current = failure;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        if (current instanceof CloudHttpException cloudFailure) {
            return cloudFailure.errorCode();
        }
        return CloudErrorCode.INTERNAL;
    }

    private static CloudErrorCode errorCodeFrom(String body) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            String code = root.has("code") ? root.get("code").getAsString() : "INTERNAL";
            return CloudErrorCode.valueOf(code);
        } catch (RuntimeException ignored) {
            return CloudErrorCode.INTERNAL;
        }
    }

    /** Percent-encode UTF-8 metadata, keeping HTTP headers ASCII and literal percent/plus signs unambiguous. */
    private static String metadataHeader(String value, String name) {
        return URLEncoder.encode(requiredHeader(value, name), StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String requiredHeader(String value, String name) {
        if (value == null || value.isBlank() || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException(name + " must be a non-empty single-line value");
        }
        return value;
    }

    private static final class ProgressInputStream extends FilterInputStream {
        private final long totalBytes;
        private final ModelUploadTransport.ProgressListener progress;
        private final ModelUploadTransport.Cancellation cancellation;
        private long sentBytes;

        private ProgressInputStream(InputStream delegate, long totalBytes,
                                    ModelUploadTransport.ProgressListener progress,
                                    ModelUploadTransport.Cancellation cancellation) {
            super(delegate);
            this.totalBytes = totalBytes;
            this.progress = progress;
            this.cancellation = cancellation;
        }

        @Override
        public int read() throws IOException {
            checkCancelled();
            int value = super.read();
            if (value >= 0) {
                report(1);
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            checkCancelled();
            int count = super.read(buffer, offset, length);
            if (count > 0) {
                report(count);
            }
            return count;
        }

        private void report(int count) {
            sentBytes += count;
            progress.onProgress(sentBytes, totalBytes);
        }

        private void checkCancelled() throws IOException {
            if (cancellation.isCancelled()) {
                throw new IOException("Cloud upload cancelled");
            }
        }
    }
}
