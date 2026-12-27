package com.micaftic.morpher.cloud.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.net.URLEncoder;

import com.micaftic.morpher.core.api.network.upload.ModelUploadTransport;

/** Typed P1 directory and original-byte operations. */
public final class CloudAssetClient {

    private static final java.util.concurrent.atomic.AtomicLong DISPLAY_DOWNLOADS = new java.util.concurrent.atomic.AtomicLong();
    public static long displayDownloadCount() { return DISPLAY_DOWNLOADS.get(); }
    /** Every display format a cached object may be replayed as; the bytes alone cannot tell. */
    private static final java.util.Set<String> DISPLAY_FORMATS = java.util.Set.of("ysm", "mxc", "zip", "bbmodel", "gltf", "glb", "figura");
    private final CloudHttpClient http;
    /** Optional content-addressed store; {@code null} keeps the pure memory-only behaviour. */
    private final CloudDiskCache diskCache;
    private final java.util.concurrent.ConcurrentMap<CloudAssetRef, CompletableFuture<Boolean>> displayAccess =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final CloudCatalogPageCache pages = new CloudCatalogPageCache();
    private volatile boolean publicBrowseRequiresSearch;
    public void clearPageCache() { pages.clear(); }

    public CloudAssetClient(CloudHttpClient http) {
        this(http, null);
    }

    public CloudAssetClient(CloudHttpClient http, CloudDiskCache diskCache) {
        this.http = java.util.Objects.requireNonNull(http, "http");
        this.diskCache = diskCache;
    }

    /** True when this client may serve an already downloaded revision without a request. */
    public boolean cachesDownloads() { return diskCache != null; }

    public CompletableFuture<List<CloudAssetSummary>> list() {
        return listPage("accessible", "", null, 80).thenApply(CloudAssetPage::entries);
    }

    public CompletableFuture<CloudAssetPage> listPage(String scope, String query, String cursor, int limit) {
        int boundedLimit = Math.max(1, Math.min(80, limit));
        String key = pagePath(scope, query, cursor, boundedLimit);
        boolean publicBrowse = "public".equalsIgnoreCase(scope) && (query == null || query.isBlank());
        return pages.get(key, () -> {
            if (publicBrowse && publicBrowseRequiresSearch) return publicFromAccessible(cursor, boundedLimit);
            return http.getJson(key).thenApply(this::parsePage).exceptionallyCompose(failure -> {
                Throwable cause = failure;
                while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null)
                    cause = cause.getCause();
                if (publicBrowse && cause instanceof CloudHttpException error && error.statusCode() == 400
                        && error.errorCode() == com.micaftic.morpher.core.api.network.state.CloudErrorCode.SEARCH_REQUIRED) {
                    publicBrowseRequiresSearch = true;
                    return publicFromAccessible(cursor, boundedLimit);
                }
                return CompletableFuture.failedFuture(failure);
            });
        });
    }

    private static String pagePath(String scope, String query, String cursor, int limit) {
        StringBuilder path = new StringBuilder("/v1/assets?scope=")
                .append(encode(scope == null || scope.isBlank() ? "accessible" : scope))
                .append("&limit=").append(limit);
        if (query != null && !query.isBlank()) path.append("&q=").append(encode(query.trim()));
        if (cursor != null && !cursor.isBlank()) path.append("&after=").append(encode(cursor));
        return path.toString();
    }

    /** Older v1 servers require a public search, but accessible includes every PUBLIC asset. */
    private CompletableFuture<CloudAssetPage> publicFromAccessible(String cursor, int limit) {
        return collectPublic(cursor, limit, new ArrayList<>(), new java.util.HashSet<>());
    }

    private CompletableFuture<CloudAssetPage> collectPublic(String cursor, int limit,
            List<CloudAssetSummary> entries, java.util.Set<String> seen) {
        return http.getJson(pagePath("accessible", "", cursor, limit - entries.size()))
                .thenApply(this::parsePage).thenCompose(page -> {
                    for (CloudAssetSummary entry : page.entries()) if (entry.isPublic()) entries.add(entry);
                    if (!page.hasMore()) return CompletableFuture.completedFuture(new CloudAssetPage(entries, null, false));
                    requireAdvancingCursor(cursor, page.nextCursor(), seen);
                    if (entries.size() < limit) return collectPublic(page.nextCursor(), limit, entries, seen);
                    // A private-only tail must not advertise another empty public page. Probe metadata
                    // without consuming its cursor; the next user page still starts at this boundary.
                    return hasPublicAfter(page.nextCursor(), new java.util.HashSet<>()).thenApply(more ->
                            new CloudAssetPage(entries, more ? page.nextCursor() : null, more));
                });
    }

    private CompletableFuture<Boolean> hasPublicAfter(String cursor, java.util.Set<String> seen) {
        return http.getJson(pagePath("accessible", "", cursor, 80)).thenApply(this::parsePage).thenCompose(page -> {
            if (page.entries().stream().anyMatch(CloudAssetSummary::isPublic)) return CompletableFuture.completedFuture(true);
            if (!page.hasMore()) return CompletableFuture.completedFuture(false);
            requireAdvancingCursor(cursor, page.nextCursor(), seen);
            return hasPublicAfter(page.nextCursor(), seen);
        });
    }

    private static void requireAdvancingCursor(String cursor, String next, java.util.Set<String> seen) {
        if (next == null || next.isBlank() || next.equals(cursor) || !seen.add(next))
            throw new CloudHttpException(200, com.micaftic.morpher.core.api.network.state.CloudErrorCode.MALFORMED_MESSAGE,
                    "Cloud asset catalog returned a repeated or missing cursor");
    }

    /** Changes owner-controlled visibility without sending model bytes or creating a revision. */
    public CompletableFuture<CloudAssetSummary> setVisibility(String assetId, String visibility) {
        clearPageCache();
        if (!"PUBLIC".equals(visibility) && !"PRIVATE".equals(visibility))
            throw new IllegalArgumentException("Visibility must be PUBLIC or PRIVATE");
        new CloudAssetRef(assetId, 1, "0".repeat(64));
        var body = new com.google.gson.JsonObject();
        body.addProperty("visibility", visibility);
        return http.putJson("/v1/assets/" + encode(assetId).replace(".", "%2E") + "/visibility", body.toString())
                .thenApply(response -> {
                    try { return parseSummary(JsonParser.parseString(response).getAsJsonObject()); }
                    catch (RuntimeException failure) {
                        throw new CloudHttpException(200, com.micaftic.morpher.core.api.network.state.CloudErrorCode.MALFORMED_MESSAGE,
                                "Malformed Cloud visibility response");
                    }
                });
    }

    /**
     * Fetches original bytes. The caller must verify the response SHA-256
     * against {@link CloudAssetRef#rawSha256()} before replacing a cache file.
     */
    public CompletableFuture<HttpResponse<byte[]>> download(CloudAssetRef ref, String range, String ifNoneMatch) {
        return http.getBytes(ref.contentPath(), range, ifNoneMatch);
    }

    /** Verified display bytes held only in memory; never a cache path and never a partial response. */
    public record MemoryAsset(byte[] bytes, String format) {}

    /**
     * Downloads one exact revision into memory under a hard budget and verifies its SHA-256
     * before any parser sees it. A 206 response is rejected because it is not the complete object.
     *
     * <p>With a {@link CloudDiskCache} attached the revision is served from disk once it has been
     * fetched before; because those bytes never reach the server, the display access for that one
     * revision is revalidated once per runtime before they are handed out, and a refusal drops the
     * cached blob so a revoked revision can never be replayed.</p>
     */
    public CompletableFuture<MemoryAsset> downloadForDisplay(CloudAssetRef ref, String exactCatalogFormat,
                                                             long maximumBytes) {
        return downloadForDisplay(ref, exactCatalogFormat, null, maximumBytes);
    }

    public CompletableFuture<MemoryAsset> downloadForDisplay(CloudAssetRef ref, String exactCatalogFormat,
                                                             String visibility, long maximumBytes) {
        java.util.Objects.requireNonNull(ref, "ref");
        DISPLAY_DOWNLOADS.incrementAndGet();
        String format = normalizedFormat(exactCatalogFormat);
        byte[] cached = cachedObject(ref, format, maximumBytes);
        if (cached != null) {
            return authorizeDisplayOnce(ref).thenApply(allowed -> {
                if (!Boolean.TRUE.equals(allowed)) {
                    diskCache.remove(ref.rawSha256());
                    throw new SecurityException("Cloud display access denied");
                }
                return new MemoryAsset(cached, format);
            });
        }
        return downloadUncached(ref, exactCatalogFormat, visibility, maximumBytes);
    }

    private final CloudTransfers selections = new CloudTransfers();
    public CloudTransfers transfers() { return selections; }

    /** Authorize every exact reference before allowing cross-ID payload reuse. */
    public CompletableFuture<MemoryAsset> select(CloudAssetSummary summary, long limit, boolean localOnly) {
        return select(summary, limit, localOnly, false);
    }

    /** Refresh the verified file without changing the active model or deleting a good fallback. */
    public CompletableFuture<MemoryAsset> refresh(CloudAssetSummary summary, long limit) {
        return select(summary, limit, false, true);
    }

    private CompletableFuture<MemoryAsset> select(CloudAssetSummary summary, long limit, boolean localOnly, boolean refresh) {
        var ref = summary.ref();
        String format = normalizedFormat(summary.format());
        if (format == null) return CompletableFuture.failedFuture(new IllegalArgumentException("Missing Cloud format"));
        long epoch = CloudClientRuntime.displayGeneration();
        var subscription = new java.util.concurrent.atomic.AtomicReference<CompletableFuture<MemoryAsset>>();
        CompletableFuture<MemoryAsset> answer = new CompletableFuture<>();
        if (summary.byteLength() > limit) return CompletableFuture.failedFuture(new IllegalArgumentException("Cloud asset exceeds display budget"));
        if (!localOnly) selections.track(summary, refresh, answer);
        answer.whenComplete((value, error) -> {
            var shared = subscription.get();
            if (answer.isCancelled() && shared != null) shared.cancel(true);
        });
        authorizeDisplay(ref).thenCompose(allowed -> {
            if (!Boolean.TRUE.equals(allowed) || epoch != CloudClientRuntime.displayGeneration())
                return CompletableFuture.failedFuture(new SecurityException("Cloud selection unavailable"));
            if (answer.isCancelled()) throw new java.util.concurrent.CancellationException();
            // Local recovery must never prevent an explicit click from fetching missing bytes.
            String jobKey = localOnly ? "restore/" + ref.rawSha256() : ref.rawSha256();
            var task = selections.submit(jobKey, meter -> java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                meter.phase = CloudTransfers.Phase.READING;
                return refresh ? null : cachedObject(ref, format, limit);
            }).thenCompose(bytes -> {
                if (epoch != CloudClientRuntime.displayGeneration()) throw new java.util.concurrent.CancellationException();
                if (bytes != null) return CompletableFuture.completedFuture(new MemoryAsset(bytes, format));
                if (localOnly) return CompletableFuture.failedFuture(new java.io.FileNotFoundException("Cloud model not cached"));
                meter.phase = CloudTransfers.Phase.CONNECTING;
                return downloadUncached(ref, format, summary.visibility(), limit, meter);
            }).thenApplyAsync(asset -> {
                if (epoch != CloudClientRuntime.displayGeneration()) throw new java.util.concurrent.CancellationException();
                if (asset.bytes().length > limit || (summary.byteLength() > 0 && summary.byteLength() != asset.bytes().length))
                    throw new IllegalArgumentException("Cloud model size mismatch");
                if (diskCache != null) {
                    meter.phase = CloudTransfers.Phase.SAVING;
                    diskCache.retain(ref.rawSha256(), asset.bytes(), refresh);
                }
                return asset;
            }));
            subscription.set(task);
            if (answer.isCancelled()) task.cancel(true);
            return task.thenApplyAsync(asset -> {
                if (epoch != CloudClientRuntime.displayGeneration()) throw new java.util.concurrent.CancellationException();
                if (asset.bytes().length > limit || (summary.byteLength() > 0 && summary.byteLength() != asset.bytes().length))
                    throw new IllegalArgumentException("Cloud model size mismatch");
                if (answer.isCancelled()) throw new java.util.concurrent.CancellationException();
                if (diskCache != null) diskCache.remember(ref);
                return new MemoryAsset(asset.bytes(), format);
            });
        }).whenComplete((value, error) -> {
            if (error == null) answer.complete(value);
            else answer.completeExceptionally(error);
        });
        return answer;
    }

    private CompletableFuture<MemoryAsset> downloadUncached(CloudAssetRef ref, String exactCatalogFormat,
                                                            String visibility, long maximumBytes) {
        return downloadUncached(ref, exactCatalogFormat, visibility, maximumBytes, null);
    }

    private CompletableFuture<MemoryAsset> downloadUncached(CloudAssetRef ref, String exactCatalogFormat,
            String visibility, long maximumBytes, CloudTransfers.Meter meter) {
        var request = http.getBoundedBytes(ref.contentPath(visibility, CloudCdnPolicy.enabled()), maximumBytes, meter);
        if (meter != null) meter.attach(request);
        var verified = request.thenApply(response -> {
            if (response.statusCode() == 206) {
                throw new CloudHttpException(206,
                        com.micaftic.morpher.core.api.network.state.CloudErrorCode.MALFORMED_MESSAGE,
                        "Partial Cloud asset response is not a complete display object");
            }
            if (response.statusCode() != 200) {
                throw new CloudHttpException(response.statusCode(),
                        response.statusCode() == 404
                                ? com.micaftic.morpher.core.api.network.state.CloudErrorCode.ASSET_NOT_FOUND
                                : com.micaftic.morpher.core.api.network.state.CloudErrorCode.INTERNAL,
                        "Cloud display revision is unavailable");
            }
            String format = response.headers().firstValue("x-asset-format").orElse(exactCatalogFormat);
            if (format == null || !DISPLAY_FORMATS.contains(format)) {
                throw new IllegalArgumentException("Exact Cloud revision parser format is unavailable");
            }
            byte[] bytes = response.body();
            if (bytes == null || bytes.length > maximumBytes) {
                throw new CloudHttpException(200,
                        com.micaftic.morpher.core.api.network.state.CloudErrorCode.MESSAGE_TOO_LARGE,
                        "Cloud asset exceeded its memory budget");
            }
            if (meter != null) meter.phase = CloudTransfers.Phase.VERIFYING;
            if (!CloudAssetCache.sha256(bytes).equals(ref.rawSha256())) {
                throw new CloudHttpException(200,
                        com.micaftic.morpher.core.api.network.state.CloudErrorCode.ASSET_HASH_MISMATCH,
                        "Cloud asset SHA-256 does not match its trusted reference");
            }
            if (diskCache != null && meter == null) {
                // Written on the completion thread, not the render thread, and before the bytes are
                // handed out: reopening the model immediately afterwards must already hit the cache.
                diskCache.writeObject(ref.rawSha256(), bytes);
            }
            return new MemoryAsset(bytes, format);
        });
        verified.whenComplete((ignored, failure) -> { if (verified.isCancelled()) request.cancel(true); });
        return verified;
    }

    /**
     * Cached bytes for an exact revision, or {@code null} when the store cannot prove them.
     * The stored format is not recoverable from model bytes, so a call without a catalog format
     * deliberately falls through to the network.
     */
    private byte[] cachedObject(CloudAssetRef ref, String format, long maximumBytes) {
        if (diskCache == null || format == null) return null;
        byte[] bytes = diskCache.readObject(ref.rawSha256());
        if (bytes == null) return null;
        if (bytes.length > maximumBytes || !CloudAssetCache.sha256(bytes).equals(ref.rawSha256())) {
            diskCache.remove(ref.rawSha256());
            return null;
        }
        return bytes;
    }

    private static String normalizedFormat(String format) {
        if (format == null) return null;
        String normalized = format.trim().toLowerCase(java.util.Locale.ROOT);
        return DISPLAY_FORMATS.contains(normalized) ? normalized : null;
    }

    /**
     * One access check per revision per runtime, for bytes that never travel over the network.
     * Only an explicit grant is remembered; any failure is forgotten so a later attempt re-asks.
     */
    private CompletableFuture<Boolean> authorizeDisplayOnce(CloudAssetRef ref) {
        CompletableFuture<Boolean> remembered = displayAccess.get(ref);
        if (remembered != null) return remembered;
        CompletableFuture<Boolean> granted = authorizeDisplay(ref);
        CompletableFuture<Boolean> existing = displayAccess.putIfAbsent(ref, granted);
        if (existing != null) return existing;
        granted.whenComplete((allowed, failure) -> {
            if (failure != null || !Boolean.TRUE.equals(allowed)) displayAccess.remove(ref, granted);
        });
        return granted;
    }

    public String instanceId() { return http.instance().instanceId(); }

    public CompletableFuture<Boolean> authorizeDisplay(CloudAssetRef ref) {
        return http.authorizeAsset(ref.contentPath(), ref.rawSha256());
    }

    public CompletableFuture<CloudAssetSummary> upload(byte[] content, String assetId, String assetName, String assetFormat, String rawSha256) {
        return upload(content, assetId, assetName, assetFormat, rawSha256, java.util.UUID.randomUUID().toString());
    }

    public CompletableFuture<CloudAssetSummary> upload(byte[] content, String assetId, String assetName, String assetFormat, String rawSha256, String requestId) {
        return CloudClientPerformance.upload(() -> http.uploadAsset(content, assetId, assetName, assetFormat, rawSha256, requestId)
                .thenCompose(this::parseUploadResponse));
    }

    public CompletableFuture<CloudAssetSummary> upload(
            Path source,
            String assetId,
            String assetName,
            String assetFormat,
            String rawSha256,
            String requestId,
            ModelUploadTransport.ProgressListener progress,
            ModelUploadTransport.Cancellation cancellation) {
        return upload(source, assetId, assetName, assetFormat, rawSha256, requestId, "PRIVATE", progress, cancellation);
    }

    public CompletableFuture<CloudAssetSummary> upload(
            Path source,
            String assetId,
            String assetName,
            String assetFormat,
            String rawSha256,
            String requestId,
            String visibility,
            ModelUploadTransport.ProgressListener progress,
            ModelUploadTransport.Cancellation cancellation) {
        final long length;
        try {
            length = Files.size(source);
        } catch (java.io.IOException e) {
            return CompletableFuture.failedFuture(e);
        }
        return CloudClientPerformance.upload(() -> cancellation.isCancelled()
                ? CompletableFuture.failedFuture(new java.util.concurrent.CancellationException("Cloud upload cancelled"))
                : http.uploadAsset(source, length, assetId, assetName, assetFormat, rawSha256, requestId, visibility, progress, cancellation)
                    .thenCompose(this::parseUploadResponse));
    }

    private CompletableFuture<CloudAssetSummary> parseUploadResponse(HttpResponse<byte[]> response) {
        clearPageCache();
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return CompletableFuture.failedFuture(CloudHttpClient.httpFailure(response));
        }
        try {
            return CompletableFuture.completedFuture(parseSummary(JsonParser.parseString(new String(response.body(), StandardCharsets.UTF_8)).getAsJsonObject()));
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(new CloudHttpException(response.statusCode(), com.micaftic.morpher.core.api.network.state.CloudErrorCode.MALFORMED_MESSAGE, "Malformed Cloud asset upload response"));
        }
    }

    private CloudAssetPage parsePage(String body) {
        try {
            JsonElement root = JsonParser.parseString(body);
            if (root.isJsonArray()) {
                return new CloudAssetPage(parseEntries(root), null, false);
            }
            if (!root.isJsonObject()) throw new IllegalArgumentException("Cloud asset catalog must be an object");
            var object = root.getAsJsonObject();
            JsonElement entriesElement = object.get("entries");
            if (entriesElement == null || !entriesElement.isJsonArray()) throw new IllegalArgumentException("Cloud asset page entries must be an array");
            String next = object.has("next_cursor") && !object.get("next_cursor").isJsonNull() ? object.get("next_cursor").getAsString() : null;
            boolean hasMore = object.has("has_more") && object.get("has_more").getAsBoolean();
            return new CloudAssetPage(parseEntries(entriesElement), next, hasMore);
        } catch (RuntimeException e) {
            throw new CloudHttpException(200, com.micaftic.morpher.core.api.network.state.CloudErrorCode.MALFORMED_MESSAGE, "Malformed Cloud asset catalog");
        }
    }

    private List<CloudAssetSummary> parseEntries(JsonElement root) {
        List<CloudAssetSummary> entries = new ArrayList<>();
        int rowIndex = 0;
        int skipped = 0;
        for (JsonElement element : root.getAsJsonArray()) {
            try {
                if (!element.isJsonObject()) {
                    throw new IllegalArgumentException("Cloud asset catalog entry must be an object");
                }
                var object = element.getAsJsonObject();
                CloudAssetRef ref = new CloudAssetRef(
                        object.get("asset_id").getAsString(),
                        object.get("revision").getAsLong(),
                        object.get("raw_sha256").getAsString());
                entries.add(new CloudAssetSummary(
                        ref,
                        object.get("name").getAsString(),
                        object.get("format").getAsString(),
                        object.get("byte_length").getAsLong(),
                        object.has("visibility") ? object.get("visibility").getAsString() : "PRIVATE",
                        object.has("owner_account_id") && !object.get("owner_account_id").isJsonNull() ? object.get("owner_account_id").getAsString() : "",
                        object.has("owned") && object.get("owned").getAsBoolean(),
                        textOrEmpty(object, "thumbnail"),
                        textOrEmpty(object, "thumbnail_status")));
            } catch (RuntimeException malformedEntry) {
                skipped++;
                com.micaftic.morpher.YesSteveModel.LOGGER.warn(
                        "[Cloud] Skipping malformed asset catalog row {}", rowIndex, malformedEntry);
            }
            rowIndex++;
        }
        if (skipped > 0) {
            com.micaftic.morpher.YesSteveModel.LOGGER.warn(
                    "[Cloud] Skipped {} malformed asset catalog row(s)", skipped);
        }
        return List.copyOf(entries);
    }

    private CloudAssetSummary parseSummary(com.google.gson.JsonObject object) {
        CloudAssetRef ref = new CloudAssetRef(object.get("asset_id").getAsString(), object.get("revision").getAsLong(), object.get("raw_sha256").getAsString());
        return new CloudAssetSummary(ref, object.get("name").getAsString(), object.get("format").getAsString(), object.get("byte_length").getAsLong(),
                object.has("visibility") ? object.get("visibility").getAsString() : "PRIVATE",
                object.has("owner_account_id") && !object.get("owner_account_id").isJsonNull() ? object.get("owner_account_id").getAsString() : "",
                object.has("owned") && object.get("owned").getAsBoolean(),
                textOrEmpty(object, "thumbnail"), textOrEmpty(object, "thumbnail_status"));
    }

    /** Absent or non-string optional catalog fields degrade to an empty value. */
    private static String textOrEmpty(com.google.gson.JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : "";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
