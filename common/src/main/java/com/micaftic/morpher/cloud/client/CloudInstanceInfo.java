package com.micaftic.morpher.cloud.client;

import com.micaftic.morpher.cloud.CloudInstanceConfig;

/** Immutable capability response returned by a Cloud instance. */
public record CloudInstanceInfo(
        CloudInstanceConfig config,
        long maxMessageBytes,
        long maxSnapshotBytes,
        long maxSnapshotChunkBytes,
        long maxAssetBytes,
        long maxSubscriptions,
        long heartbeatIntervalSeconds,
        long heartbeatTtlSeconds,
        boolean playerMotionSupported,
        AuthCapabilities auth,
        long maxEntityQueryCount,
        java.util.Set<String> capabilities,
        long maxVisualStateBytes,
        long maxVisualVariables,
        PeerDelivery peerDelivery
) {
    public CloudInstanceInfo {
        if (maxEntityQueryCount < 1 || maxEntityQueryCount > 256) throw new IllegalArgumentException("Invalid entity query limit");
        capabilities = java.util.Set.copyOf(capabilities);
    }
    /** Source-compatible construction for instances that predate peer-delivery metadata. */
    public CloudInstanceInfo(CloudInstanceConfig config, long maxMessageBytes, long maxSnapshotBytes, long maxSnapshotChunkBytes,
                             long maxAssetBytes, long maxSubscriptions, long heartbeatIntervalSeconds, long heartbeatTtlSeconds,
                             boolean playerMotionSupported, AuthCapabilities auth, long maxEntityQueryCount,
                             java.util.Set<String> capabilities, long maxVisualStateBytes, long maxVisualVariables) {
        this(config, maxMessageBytes, maxSnapshotBytes, maxSnapshotChunkBytes, maxAssetBytes, maxSubscriptions,
                heartbeatIntervalSeconds, heartbeatTtlSeconds, playerMotionSupported, auth, maxEntityQueryCount,
                capabilities, maxVisualStateBytes, maxVisualVariables, null);
    }
    public CloudInstanceInfo(CloudInstanceConfig config, long message, long snapshot, long chunk, long asset,
                             long subscriptions, long interval, long ttl, boolean motion, AuthCapabilities auth) {
        this(config, message, snapshot, chunk, asset, subscriptions, interval, ttl, motion, auth,
                64, motion ? java.util.Set.of("player_motion_v1") : java.util.Set.of(), 8192, 32);
    }
    public static final String FIGURA_ASSETS_CAPABILITY = "figura_assets_v1";

    public boolean supports(String capability) { return capabilities.contains(capability); }
    public boolean supportsFiguraAssets() { return supports(FIGURA_ASSETS_CAPABILITY); }

    /** True only when the server advertises both the capability and the experimental prefer_peer mode. */
    public boolean supportsPeerDelivery() {
        return supports(com.micaftic.morpher.peer.PeerDelivery.CAPABILITY) && peerDelivery != null && peerDelivery.preferPeer();
    }
    public CloudInstanceInfo(CloudInstanceConfig config, long message, long snapshot, long chunk, long asset,
                             long subscriptions, long interval, long ttl) {
        this(config, message, snapshot, chunk, asset, subscriptions, interval, ttl, false, null);
    }
    public CloudInstanceInfo(CloudInstanceConfig config, long message, long snapshot, long chunk, long asset,
                             long subscriptions, long interval, long ttl, boolean motion) {
        this(config, message, snapshot, chunk, asset, subscriptions, interval, ttl, motion, null);
    }

    /** Null metadata keeps older instances compatible; explicit false is authoritative. */
    public record AuthCapabilities(boolean passwordLogin, boolean gameIdentityLogin, boolean gameIdentityLink, boolean selfRegistration) {}

    /** Optional experimental peer-delivery policy from /v1/instance. Absent when the server is off. */
    public record PeerDelivery(String mode, long inviteTtlSeconds, long maxOffersPerIdentity) {
        public PeerDelivery {
            if (mode == null) throw new IllegalArgumentException("Missing peer delivery mode");
            if (inviteTtlSeconds < 1 || maxOffersPerIdentity < 1) throw new IllegalArgumentException("Invalid peer delivery limits");
        }
        public boolean preferPeer() { return com.micaftic.morpher.peer.PeerDelivery.MODE_PREFER_PEER.equals(mode); }
        /** Renew well inside the server lease while following the appearance heartbeat cadence. */
        public long renewIntervalMillis() {
            long third = Math.max(1_000, inviteTtlSeconds * 1000L / 3);
            return Math.min(15_000, third);
        }
    }
}
