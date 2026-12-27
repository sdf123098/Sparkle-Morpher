package com.micaftic.morpher.cloud.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/** Cloud account session operations; game identity verification remains a separate flow. */
public final class CloudAuthClient {

    private final CloudHttpClient unauthenticated;

    public CloudAuthClient(CloudHttpClient unauthenticated) {
        this.unauthenticated = Objects.requireNonNull(unauthenticated, "unauthenticated");
    }

    /** Creates a public Cloud account; game identity verification remains a separate step. */
    public CompletableFuture<Void> register(String accountId, String password) {
        return unauthenticated.postJson("/v1/accounts", registrationRequest(accountId, password))
                .thenApply(ignored -> null);
    }

    static String registrationRequestForTest(String accountId, String password) {
        return registrationRequest(accountId, password);
    }

    private static String registrationRequest(String accountId, String password) {
        String normalizedId = accountId == null ? "" : accountId.trim();
        if (normalizedId.length() < 1 || normalizedId.length() > 128
                || !normalizedId.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) {
            throw new CloudValidationException(CloudValidationException.Reason.INVALID_ACCOUNT_ID);
        }
        if (password == null || password.length() < 8 || password.length() > 1024
                || password.indexOf('\r') >= 0 || password.indexOf('\n') >= 0) {
            throw new CloudValidationException(CloudValidationException.Reason.INVALID_PASSWORD);
        }
        JsonObject body = new JsonObject();
        body.addProperty("account_id", normalizedId);
        body.addProperty("password", password);
        return body.toString();
    }

    public CompletableFuture<CloudSession> login(String accountId, String password) {
        JsonObject body = new JsonObject();
        body.addProperty("account_id", Objects.requireNonNull(accountId, "accountId"));
        body.addProperty("password", Objects.requireNonNull(password, "password"));
        return unauthenticated.postJson("/v1/sessions", body.toString()).thenApply(CloudAuthClient::parseSession);
    }

    public CompletableFuture<CloudSession> refresh(String refreshToken) {
        JsonObject body = new JsonObject();
        body.addProperty("refresh_token", Objects.requireNonNull(refreshToken, "refreshToken"));
        return unauthenticated.postJson("/v1/sessions/refresh", body.toString()).thenApply(CloudAuthClient::parseSession);
    }

    public CompletableFuture<List<CloudIdentityClient.IdentityProvider>> gameIdentityProviders() {
        return new CloudIdentityClient(unauthenticated).listProviders();
    }

    /** A challenge is single-use, so a completion lost in transit has to start over. */
    private static final int CHALLENGE_ATTEMPTS = 2;
    private static final long CHALLENGE_RETRY_MILLIS = 300;

    public CompletableFuture<GameAccountSession> loginWithGameIdentity(
            String providerId,
            MinecraftSessionServiceJoiner.IdentityProfile profile,
            CloudIdentityClient.SessionJoiner joiner
    ) {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(joiner, "joiner");
        CloudScopeClient.segment(providerId);
        JsonObject body = new JsonObject();
        body.addProperty("provider_id", providerId);
        body.addProperty("username", profile.name());
        body.addProperty("profile_uuid", profile.profileId().toString());
        return attemptLogin(providerId, profile, joiner, body, 1);
    }

    /**
     * One login attempt, retried only when the challenge itself was lost.
     *
     * <p>Challenges are single-use: a {@code /complete} that dies in transit
     * leaves every later attempt answering {@code IDENTITY_CHALLENGE_REPLAYED},
     * so the retry must ask for a new challenge instead of resending the old
     * one. Any other verdict — a profile mismatch, a provider outage, a 429 —
     * would repeat identically and only spend the per-identity budget, so it
     * surfaces immediately.</p>
     */
    private CompletableFuture<GameAccountSession> attemptLogin(
            String providerId,
            MinecraftSessionServiceJoiner.IdentityProfile profile,
            CloudIdentityClient.SessionJoiner joiner,
            JsonObject body,
            int attempt
    ) {
        return unauthenticated.postJson("/v1/auth/login-challenges", body.toString())
                .thenApply(CloudIdentityClient::parseChallengeForTest)
                .thenCompose(challenge -> joiner.prove(challenge, unauthenticated.instance(), "login").thenCompose(proof -> {
                    JsonObject completion = proof.deepCopy();
                    completion.addProperty("challenge_id", challenge.challengeId());
                    return unauthenticated.postJson("/v1/auth/login-challenges/"
                                    + CloudScopeClient.segment(challenge.challengeId()) + "/complete", completion.toString());
                }))
                .thenApply(response -> {
                    try {
                        String accountId = JsonParser.parseString(response).getAsJsonObject().get("account_id").getAsString();
                        if (accountId.isBlank()) throw new IllegalArgumentException("Missing account ID");
                        return new GameAccountSession(accountId, parseSession(response));
                    } catch (RuntimeException failure) {
                        throw new CloudHttpException(200,
                                com.micaftic.morpher.core.api.network.state.CloudErrorCode.MALFORMED_MESSAGE,
                                "Malformed game identity login response");
                    }
                })
                .exceptionallyCompose(failure -> {
                    Throwable cause = unwrap(failure);
                    if (!challengeLost(cause) || attempt >= CHALLENGE_ATTEMPTS) {
                        return CompletableFuture.failedFuture(cause);
                    }
                    // The transport layer does not retry a non-replayable POST, so a
                    // timeout here reaches this recovery with a consumed challenge.
                    return CompletableFuture
                            .<Void>runAsync(() -> { }, CompletableFuture.delayedExecutor(
                                    CHALLENGE_RETRY_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS))
                            .thenCompose(ignored -> attemptLogin(providerId, profile, joiner, body, attempt + 1));
                });
    }

    private static boolean challengeLost(Throwable failure) {
        if (failure instanceof CloudHttpException http) {
            var code = http.errorCode();
            return code == com.micaftic.morpher.core.api.network.state.CloudErrorCode.IDENTITY_CHALLENGE_EXPIRED
                    || code == com.micaftic.morpher.core.api.network.state.CloudErrorCode.IDENTITY_CHALLENGE_REPLAYED;
        }
        return failure instanceof java.net.http.HttpTimeoutException
                || failure instanceof java.net.SocketTimeoutException
                || failure instanceof java.net.SocketException
                || failure instanceof java.nio.channels.ClosedChannelException
                || failure instanceof java.io.EOFException;
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable current = failure;
        while ((current instanceof java.util.concurrent.CompletionException
                || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    public record GameAccountSession(String accountId, CloudSession session) { }

    public CloudHttpClient authenticated(CloudSession session) {
        return new CloudHttpClient(unauthenticated.instance(), session.accessToken())
                .withClientVersion(unauthenticated.clientVersion());
    }

    static CloudSession parseSession(String body) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            return new CloudSession(
                    root.get("access_token").getAsString(),
                    root.get("refresh_token").getAsString(),
                    root.get("access_expires_in_seconds").getAsLong(),
                    root.get("refresh_expires_in_seconds").getAsLong());
        } catch (RuntimeException e) {
            throw new CloudHttpException(200, com.micaftic.morpher.core.api.network.state.CloudErrorCode.MALFORMED_MESSAGE, "Malformed Cloud session response");
        }
    }
}
