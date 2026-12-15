package com.micaftic.morpher.cloud.client;

import com.micaftic.morpher.YesSteveModel;
import com.google.gson.JsonObject;
import com.micaftic.morpher.capability.PlayerCapability;
import com.micaftic.morpher.client.ClientModelManager;
import com.micaftic.morpher.client.PrivacyMode;
import com.micaftic.morpher.client.RuntimeModelLease;
import com.micaftic.morpher.core.model.CloudAssetIdentity;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Publishes and discovers appearances directly through Cloud on any Minecraft server. */
public final class CloudPlayerModelSync {
    private static final CloudPlayerDisplayLedger DISPLAY = new CloudPlayerDisplayLedger();
    private static JsonObject lastPublishedDisplay;
    private static long nextDisplayPublish;
    private static String displayScope, displayEpoch;
    private static final CloudPlayerAppearanceState STATE = new CloudPlayerAppearanceState();
    private static final Map<UUID, Attempt> ATTEMPTS = new HashMap<>();
    private record Ready(CloudPlayerAppearanceState.Snapshot token, Player entity, CloudClientRuntime.RuntimeState runtime, String modelId, RuntimeModelLease lease) {}
    private static final Map<UUID, Ready> READY = new HashMap<>();
    private static final Map<String, CompletableFuture<String>> IMPORTS = new HashMap<>();
    private static final Set<String> AUTHORIZED = new HashSet<>();
    private static CloudClientRuntime.RuntimeState authorizationRuntime;
    private static volatile CloudClientRuntime.RuntimeState sessionRuntime;
    private static volatile Object connection, level;
    private static volatile long generation;
    private static long nextPoll, nextPublish, lastPollSuccess;
    private static boolean polling, publishing, identifying, hasPublished, hasAttempted;
    private static CompletableFuture<Long> pendingPublication;
    private static String identityId;
    private static final CloudOfflinePublicationCoordinator OFFLINE = new CloudOfflinePublicationCoordinator();
    private static CloudOfflineCredentialStore.Credential offlineCredential;
    private static CloudOfflineCredentialStore.Scope offlineCredentialScope;
    private static boolean onlineVerificationFailed;
    private static final CloudPlayerDiscoveryEntry.Sources PUBLISHERS = new CloudPlayerDiscoveryEntry.Sources();
    private static volatile CompletableFuture<CloudOfflineIdentityClient.Session> pendingOfflineActivation;
    private static CompletableFuture<Void> offlineRetirement=CompletableFuture.completedFuture(null);
    private static long ownRevision = -1;
    private static CloudPlayerSelection lastPublished;
    private static CloudPlayerSelection lastAttempted;
    private static CloudPlayerMotion lastPublishedMotion;
    private static long nextMotionPublish;
    private static UUID publicationUuid;
    private static JsonObject ownNameProof;
    private static long nextIdentityRefresh;
    private static long identityAttempt;
    private static boolean identityRefreshRequested;
    private static CloudPeerDeliveryCoordinator peerDelivery;
    private static Map<UUID, CloudPlayerDiscoveryEntry> lastPeerEntries = Map.of();
    private record Identification(CloudIdentityClient.CloudIdentity identity, JsonObject nameProof, CloudOfflineCredentialStore.Scope scope, CloudOfflineCredentialStore.Credential credential) {}
    private static net.minecraft.network.chat.Component status = net.minecraft.network.chat.Component.translatable("gui.sparkle_morpher.cloud_player.waiting_world");
    private static boolean statusFailed;
    /** Firing adapters copy these values at input time; the backend still verifies the native owner identity. */
    public static String verifiedOwnIdentity() {
        var client=Minecraft.getInstance();return (com.micaftic.morpher.core.network.NetworkAccess.allowsCloud() && !PrivacyMode.isActive())&&sessionRuntime==CloudClientRuntime.state()
                &&client.level==level&&client.getConnection()==connection?identityId:null;
    }
    public static CloudPlayerSelection ownCloudSelection() {
        return sessionRuntime!=null&&sessionRuntime==CloudClientRuntime.state()&&(com.micaftic.morpher.core.network.NetworkAccess.allowsCloud() && !PrivacyMode.isActive())?localSelection(sessionRuntime):null;
    }
    private record Attempt(CloudPlayerAppearanceState.Snapshot token, Player entity,
            CloudClientRuntime.RuntimeState runtime, long retryAt, boolean pending, boolean applied) {}
    private CloudPlayerModelSync() {}
    /** Clear only the presentation attempt when source ownership changes; authorization/presence stay intact. */
    public static void peerOwnershipChanged(UUID uuid) { ATTEMPTS.remove(uuid); releaseReady(uuid); }
    private static void releaseReady(UUID uuid) {
        Ready ready = READY.remove(uuid);
        if (ready != null) ready.lease().close();
    }
    private static void releaseAllReady() {
        READY.values().forEach(ready -> ready.lease().close());
        READY.clear();
    }
    public static boolean readyCandidate(UUID uuid) {
        var ready=READY.get(uuid); var client=Minecraft.getInstance();
        return ready!=null && com.micaftic.morpher.core.network.NetworkAccess.allowsCloud() && !PrivacyMode.isActive()
                && ready.runtime==CloudClientRuntime.state() && client.level==level && client.getConnection()==connection
                && client.level!=null && client.level.players().contains(ready.entity) && STATE.isCurrent(ready.token)
                && ClientModelManager.getModelContext(ready.modelId).isPresent();
    }
    private static boolean peerBlocks(UUID uuid) {
        return com.micaftic.morpher.client.peer.ClientPeerRuntime.ownsAppearance(uuid)
                && !com.micaftic.morpher.core.network.NetworkAccess.state().preset().prefersCloud();
    }

    public static net.minecraft.network.chat.Component status() { return status; }
    public static boolean statusFailed() { return statusFailed; }
    private static void setStatus(String key, Object... args) {
        status = net.minecraft.network.chat.Component.translatable("gui.sparkle_morpher.cloud_player." + key, args);
        statusFailed = key.endsWith("_failed");
    }
    private static net.minecraft.network.chat.Component statusError(Throwable error) {
        String detail = message(error);
        if (detail.equals("sparkle_morpher:identity_ambiguous")) return net.minecraft.network.chat.Component.translatable("gui.sparkle_morpher.cloud_player.identity_ambiguous");
        if (detail.equals("sparkle_morpher:profile_proof_unavailable")) return net.minecraft.network.chat.Component.translatable("gui.sparkle_morpher.cloud_player.profile_proof_unavailable");
        return net.minecraft.network.chat.Component.literal(detail);
    }
    public static boolean ownsAppearance(UUID playerId) { return (com.micaftic.morpher.core.network.NetworkAccess.allowsCloud() && !PrivacyMode.isActive()) && !com.micaftic.morpher.client.peer.ClientPeerRuntime.ownsAppearance(playerId) && STATE.ownsAppearance(playerId); }

    private static void clearRemote(Player player) {
        releaseReady(player.getUUID()); PUBLISHERS.remove(player.getUUID());
        DISPLAY.remove(player.getUUID());
        PlayerCapability.get(player).ifPresent(cap -> cap.getPositionTracker().clearDisplayState());
        CloudPlayerMotionSync.remove(player.getUUID());
        STATE.remove(player.getUUID()); ATTEMPTS.remove(player.getUUID());
        if (!com.micaftic.morpher.client.peer.ClientPeerRuntime.ownsAppearance(player.getUUID()) && !CloudEntityModelSync.ownsFakeAppearance(player.getUUID()))
            PlayerCapability.get(player).ifPresent(cap -> { cap.clearModel(); cap.setForceDisabled(true); });
    }

    /** Phase A Cloud-brokered peer signaling adapter over the existing peer room runtime. */
    private record HttpDeliveryApi(CloudPlayerPresenceClient api) implements CloudPeerDeliveryCoordinator.Api {
        public CompletableFuture<com.micaftic.morpher.peer.PeerDeliveryReceipt> put(String identityId, UUID entityUuid, String invitation, JsonObject profileNameProof) {
            return api.putPeerOffer(identityId, entityUuid, invitation, profileNameProof);
        }
        public CompletableFuture<Void> delete(String identityId, UUID entityUuid) { return api.withdrawPeerOffer(identityId, entityUuid); }
    }
    private static final CloudPeerDeliveryCoordinator.Rooms PEER_DELIVERY_ROOMS = new CloudPeerDeliveryCoordinator.Rooms() {
        public boolean hostBrokered(UUID entityUuid) { return com.micaftic.morpher.client.peer.ClientPeerRuntime.startBrokeredHost(entityUuid); }
        public boolean brokeredHostRunning() { return com.micaftic.morpher.client.peer.ClientPeerRuntime.brokeredHostRunning(); }
        public void stopBrokeredHost() { com.micaftic.morpher.client.peer.ClientPeerRuntime.stopBrokeredHost(); }
        public boolean joinBrokered(com.micaftic.morpher.peer.PeerInvitation invitation) { return com.micaftic.morpher.client.peer.ClientPeerRuntime.joinBrokered(invitation); }
        public boolean brokeredObserverRunning() { return com.micaftic.morpher.client.peer.ClientPeerRuntime.brokeredObserverRunning(); }
        public void stopBrokeredObserver() { com.micaftic.morpher.client.peer.ClientPeerRuntime.stopBrokeredObserver(); }
    };
    private static void disposePeerDelivery() {
        var coordinator = peerDelivery; peerDelivery = null; lastPeerEntries = Map.of();
        if (coordinator != null) {
            try { coordinator.dispose(); }
            catch (RuntimeException failure) { YesSteveModel.LOGGER.debug("[SM][CloudPeer] dispose: {}", failure.getClass().getSimpleName()); }
        }
    }

    private static void reset(Minecraft client, CloudClientRuntime.RuntimeState runtime) {
        disposePeerDelivery();
        retireOffline(); OFFLINE.reset(); offlineCredential=null; offlineCredentialScope=null; onlineVerificationFailed=false; PUBLISHERS.clear();
        // Retire an old publication using its acknowledged revision. CAS prevents it clearing a newer session.
        if (sessionRuntime != null && identityId != null && publicationUuid != null) {
            var oldApi = new CloudPlayerPresenceClient(sessionRuntime.http());
            String oldIdentity = identityId; UUID oldUuid = publicationUuid;
            long acknowledged = ownRevision; JsonObject oldProof = ownNameProof;
            CompletableFuture<Long> retiredRevision = pendingPublication == null ? CompletableFuture.completedFuture(acknowledged)
                    : pendingPublication.handle((value, error) -> error == null ? value : acknowledged);
            retiredRevision.thenCompose(value -> value >= 0 ? oldApi.publish(oldIdentity, oldUuid, value, null, oldProof)
                    : CompletableFuture.completedFuture(value)).exceptionally(error -> {
                YesSteveModel.LOGGER.debug("[SM][CloudPlayer] retired session clear: {}", message(error)); return null;
            });
        }
        if (client.level != null) for (Player player : client.level.players()) if (player != client.player && STATE.ownsAppearance(player.getUUID())) clearRemote(player);
        generation++; STATE.clear(); ATTEMPTS.clear(); releaseAllReady(); IMPORTS.clear(); AUTHORIZED.clear(); authorizationRuntime = null;
        DISPLAY.clear(); lastPublishedDisplay = null; nextDisplayPublish = 0; displayScope = displayEpoch = null;
        CloudPlayerMotionSync.reset(); lastPublishedMotion = null; nextMotionPublish = 0;
        sessionRuntime = runtime; connection = client.getConnection(); level = client.level;
        polling = publishing = identifying = hasPublished = hasAttempted = false; identityId = null; ownRevision = -1;
        pendingPublication = null;
        nextPoll = nextPublish = lastPollSuccess = 0; lastPublished = lastAttempted = null; publicationUuid = null;
        ownNameProof = null; nextIdentityRefresh = 0;
        identityAttempt++; identityRefreshRequested = false;
        peerDelivery = runtime == null ? null : new CloudPeerDeliveryCoordinator(
                new HttpDeliveryApi(new CloudPlayerPresenceClient(runtime.http())), PEER_DELIVERY_ROOMS,
                task -> Minecraft.getInstance().execute(task), CloudClientRuntime::refreshInstanceInfo);
        setStatus(runtime == null ? "login_required" : "checking_identity");
    }

    public static void disconnect() {
        Minecraft client = Minecraft.getInstance(); reset(client, null); connection = level = null;
    }

    private static boolean current(long token, CloudClientRuntime.RuntimeState runtime) {
        return token == generation && runtime == CloudClientRuntime.state() && runtime == sessionRuntime
                && Minecraft.getInstance().level == level && Minecraft.getInstance().getConnection() == connection;
    }

    public static void tick() {
        if(!com.micaftic.morpher.core.network.NetworkAccess.allowsCloud()) { if(sessionRuntime != null) disconnect(); return; }
        Minecraft client = Minecraft.getInstance(); var runtime = CloudClientRuntime.state();
        if (runtime != sessionRuntime || client.getConnection() != connection) reset(client, runtime);
        // Dimension/respawn changes invalidate imports but keep the session publication revision.
        if (level != client.level) {
            generation++; level = client.level; STATE.clear(); ATTEMPTS.clear(); releaseAllReady(); IMPORTS.clear();
            DISPLAY.clear(); lastPublishedDisplay = null; nextDisplayPublish = 0;
            CloudPlayerMotionSync.clearPeers();
            polling = publishing = identifying = false; nextPoll = nextPublish = 0;
            lastPeerEntries = Map.of();
        }
        long now = System.currentTimeMillis();
        if (runtime != null) tickPeerDelivery(runtime, now);
        if (client.player == null || client.level == null) return;
        if(publicationUuid!=null&&!publicationUuid.equals(client.player.getUUID()))reset(client,runtime);
        DISPLAY.retain(client.level.players().stream().map(Player::getUUID).toList());
        if (runtime == null) {
            for (Player player : client.level.players()) if (player != client.player) clearRemote(player);
            return;
        }
        if ((!com.micaftic.morpher.core.network.NetworkAccess.allowsCloud() || PrivacyMode.isActive())) {
            for (Player player : client.level.players()) if (player != client.player && STATE.ownsAppearance(player.getUUID())) clearRemote(player);
            publish(runtime, null, now); return;
        }
        if (!identifying && (identityRefreshRequested || identityId == null && OFFLINE.state()!=CloudOfflinePublicationCoordinator.State.ACTIVE && OFFLINE.state()!=CloudOfflinePublicationCoordinator.State.STOPPED && now >= nextPublish || ownNameProof != null && now >= nextIdentityRefresh)) identify(runtime, now);
        String scope = runtime.scopeLifecycle().activeScopeId(), epoch = runtime.scopeLifecycle().activeWorldEpoch();
        if (!Objects.equals(scope, displayScope) || !Objects.equals(epoch, displayEpoch)) {
            DISPLAY.clear(); lastPublishedDisplay = null; nextDisplayPublish = 0; nextPublish = 0;
            displayScope = scope; displayEpoch = epoch;
            for (Player peer : client.level.players()) if (peer != client.player)
                PlayerCapability.get(peer).ifPresent(cap -> cap.getPositionTracker().clearDisplayState());
        }
        if(!identifying&&identityId==null&&!onlineVerificationFailed&&offlineCredential!=null&&runtime.instanceInfo()!=null
                &&CloudPlayerPublicationIdentity.choose(false,false,runtime.instanceInfo().supports(CloudOfflineIdentityClient.CAPABILITY),offlineCredential.enabled(),true)==CloudPlayerPublicationIdentity.Kind.CLOUD_OFFLINE){
            var player=client.player;
            var credential=offlineCredential;var credentialScope=offlineCredentialScope;var uuid=player.getUUID();var name=MinecraftSessionServiceJoiner.currentProfile().name();
            OFFLINE.begin(now,()->{var operation=offlineRetirement.thenCompose(ignored->new CloudOfflineIdentityClient(runtime.http()).requestAndActivate(credentialScope,credential,uuid,name));pendingOfflineActivation=operation;return operation;});
            if(OFFLINE.error()==com.micaftic.morpher.core.api.network.state.CloudErrorCode.OFFLINE_AUTHORIZATION_PENDING)setStatus("offline_approval_pending");
            else if(OFFLINE.error()==com.micaftic.morpher.core.api.network.state.CloudErrorCode.OFFLINE_AUTHORIZATION_DENIED)setStatus("offline_authorization_revoked");
            else if(OFFLINE.state()==CloudOfflinePublicationCoordinator.State.STOPPED)setStatus("offline_stopped",OFFLINE.error());
        }
        CloudPlayerSelection selection = localSelection(runtime);
        boolean displayChanged = selection != null && now >= nextDisplayPublish
                && !Objects.equals(lastPublishedDisplay, localDisplay(runtime));
        boolean motionChanged = selection != null && motionSupported(runtime)
                && !Objects.equals(lastPublishedMotion, CloudPlayerMotionSync.snapshot(selection.runtimeModelId())) && now >= nextMotionPublish;
        if ((identityId != null || OFFLINE.session()!=null) && (!hasPublished || !Objects.equals(lastPublished, selection) || motionChanged || displayChanged || now >= nextPublish)) publish(runtime, selection, now);
        List<Player> peers = client.level.players().stream().filter(player -> player != client.player).map(player -> (Player) player).toList();
        if (peers.isEmpty()) lastPeerEntries = Map.of();
        if (!polling && now >= nextPoll && !peers.isEmpty()) poll(runtime, peers, now);
        // Transient Cloud outages keep a verified appearance briefly; then revert to vanilla.
        if (lastPollSuccess > 0 && now - lastPollSuccess > 60000) for (Player player : peers) if (STATE.ownsAppearance(player.getUUID())) clearRemote(player);
        for (Player player : peers) {
            if (peerBlocks(player.getUUID())) continue;
            var token = STATE.get(player.getUUID());
            if (token != null && token.selection() != null) {
                apply(player, token);
                if(!com.micaftic.morpher.client.peer.ClientPeerRuntime.ownsAppearance(player.getUUID())) { CloudPlayerMotionSync.apply(player); applyDisplay(player, runtime); }
            }
            else if (!com.micaftic.morpher.client.peer.ClientPeerRuntime.ownsAppearance(player.getUUID()) && !CloudEntityModelSync.ownsFakeAppearance(player.getUUID()))
                PlayerCapability.get(player).ifPresent(cap -> cap.setForceDisabled(true));
        }
    }

    private static boolean shareableLocalSelection(Minecraft client) {
        if (client.player == null) return false;
        return PlayerCapability.get(client.player).map(cap -> {
            if (cap.isForceDisabled()) return false;
            String id = cap.getModelId();
            if (id == null || id.isEmpty()) return false;
            var source = ClientModelManager.MODEL_LIBRARY.source(id);
            return source != null && source.type() == com.micaftic.morpher.core.model.ModelSourceType.LOCAL;
        }).orElse(false);
    }

    /**
     * Used only by the existing automatic-room decision: while Cloud-brokered hosting is eligible,
     * an integrated LAN automatic room must not start first and block it.
     */
    public static boolean cloudPeerDeliveryMayHost() {
        var coordinator = peerDelivery; var runtime = CloudClientRuntime.state();
        if (coordinator == null || runtime == null || runtime != sessionRuntime) return false;
        var info = runtime.instanceInfo();
        if (info == null || !info.supportsPeerDelivery()) return false;
        if (!com.micaftic.morpher.core.network.NetworkAccess.allowsCloud() || !com.micaftic.morpher.core.network.NetworkAccess.allowsPeer() || PrivacyMode.isActive()) return false;
        if (identityId == null || coordinator.publisherSuspended()) return false;
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null || client.getConnection() == null) return false;
        return com.micaftic.morpher.client.peer.ClientPeerRuntime.sharing() && shareableLocalSelection(client);
    }

    /** Phase A: register/renew/withdraw the host invitation and auto-join valid same-world offers. */
    private static void tickPeerDelivery(CloudClientRuntime.RuntimeState runtime, long now) {
        var coordinator = peerDelivery;
        if (coordinator == null || runtime != sessionRuntime || runtime != CloudClientRuntime.state()) return;
        Minecraft client = Minecraft.getInstance();
        var info = runtime.instanceInfo();
        boolean policyEnabled = info != null && info.supportsPeerDelivery();
        boolean cloudAllowed = com.micaftic.morpher.core.network.NetworkAccess.allowsCloud() && !PrivacyMode.isActive();
        boolean peerAllowed = com.micaftic.morpher.core.network.NetworkAccess.allowsPeer();
        boolean inWorld = client.player != null && client.level != null && client.getConnection() != null;
        boolean localShareable = inWorld && com.micaftic.morpher.client.peer.ClientPeerRuntime.sharing() && shareableLocalSelection(client);
        boolean wanted = policyEnabled && cloudAllowed && peerAllowed && inWorld && identityId != null && localShareable;
        long renewIntervalMs = info != null && info.peerDelivery() != null ? info.peerDelivery().renewIntervalMillis() : 15_000L;
        UUID self = client.player == null ? null : client.player.getUUID();
        try {
            coordinator.tickPublisher(new CloudPeerDeliveryCoordinator.PublisherInput(policyEnabled, info, wanted,
                    identityId, self, ownNameProof, com.micaftic.morpher.client.peer.ClientPeerRuntime.brokeredHostInvitation(), renewIntervalMs, now));
            boolean eligible = cloudAllowed && peerAllowed && inWorld;
            Set<UUID> worldPlayers = eligible ? com.micaftic.morpher.client.peer.ClientPeerRuntime.currentWorldPlayerIds() : Set.of();
            List<CloudPlayerDiscoveryEntry> entries = eligible && policyEnabled ? List.copyOf(lastPeerEntries.values()) : List.of();
            coordinator.observe(new CloudPeerDeliveryCoordinator.ObserverInput(policyEnabled, eligible, self, worldPlayers, entries, now));
        } catch (RuntimeException failure) {
            YesSteveModel.LOGGER.warn("[SM][CloudPeer] signaling tick failed: {}", failure.getClass().getSimpleName());
        }
    }

    private static void identify(CloudClientRuntime.RuntimeState runtime, long now) {
        identifying = true; nextPublish = now + 10000; long token = generation;
        identityRefreshRequested = false; long attempt = ++identityAttempt;
        var profile = MinecraftSessionServiceJoiner.currentProfile();
        UUID entityUuid = Minecraft.getInstance().player.getUUID();
        runtime.identities().listIdentities().thenCompose(identities -> {
            var matches = identities.stream().filter(identity -> identity.verificationStatus().equals("VERIFIED")
                    && identity.identityRef().profileUuid().equals(profile.profileId())).toList();
            if (matches.isEmpty()) {
                var scope=com.micaftic.morpher.client.gui.CloudManagementScreen.offlineScope(runtime);
                if(runtime.instanceInfo()==null||!runtime.instanceInfo().supports(CloudOfflineIdentityClient.CAPABILITY))return CompletableFuture.completedFuture(new Identification(null,null,scope,null));
                return com.micaftic.morpher.client.gui.CloudManagementScreen.ensureOfflineCredential(runtime)
                    .thenApply(value->new Identification(null,null,scope,value));
            }
            if (matches.size() > 1) return CompletableFuture.<Identification>failedFuture(
                    new IllegalStateException("sparkle_morpher:identity_ambiguous"));
            var identity = matches.get(0);
            if (entityUuid.equals(profile.profileId()))
                return CompletableFuture.completedFuture(new Identification(identity, null, null, null));
            // Offline-mode entity UUID is accepted only after the provider proves its canonical profile name.
            String provider = identity.identityRef().providerId() == null ? "official" : identity.identityRef().providerId();
            if (provider.equals("official")) {
                return CloudOfficialProfileNameProof.fetch(profile.profileId()).thenApply(proof -> new Identification(identity, proof, null, null));
            }
            return runtime.identities().createChallenge(provider, profile.name(), profile.profileId().toString())
                    .thenCompose(challenge -> runtime.identities().joinAndComplete(challenge,
                            (CloudIdentityClient.SessionJoiner) value -> new MinecraftSessionServiceJoiner().join(value)))
                    .thenApply(verified -> new Identification(verified, null, null, null));
        }).whenComplete((identity, error) -> Minecraft.getInstance().execute(() -> {
            if (!current(token, runtime) || attempt != identityAttempt) return; identifying = false;
            if (error == null && (identity == null || identity.identity()==null)) {
                identityId = null; ownNameProof = null; onlineVerificationFailed=false;
                offlineCredential=identity==null?null:identity.credential();offlineCredentialScope=identity==null?null:identity.scope();
                setStatus(offlineCredential==null ? "offline_unavailable"
                    :runtime.instanceInfo()==null||!runtime.instanceInfo().supports(CloudOfflineIdentityClient.CAPABILITY)?"offline_not_enabled":"offline_activating");
            }
            else if (error == null) { retireOffline(); OFFLINE.reset(); onlineVerificationFailed=false; identityId = identity.identity().identityId(); ownNameProof = identity.nameProof(); nextIdentityRefresh = System.currentTimeMillis() + 120000; nextPublish = 0; setStatus("identity_verified"); }
            else { onlineVerificationFailed=true; retireOffline(); OFFLINE.reset(); nextIdentityRefresh = System.currentTimeMillis() + 10000; status = net.minecraft.network.chat.Component.translatable("gui.sparkle_morpher.cloud_player.identity_failed", statusError(error)); statusFailed = true; YesSteveModel.LOGGER.warn("[SM][CloudPlayer] identity: {}", message(error)); }
        }));
    }

    private static void retireOffline(){
        var session=OFFLINE.session();var runtime=sessionRuntime;
        var pending=pendingOfflineActivation;pendingOfflineActivation=null;
        if(runtime!=null){
            if(session!=null)offlineRetirement=new CloudOfflineIdentityClient(runtime.http()).withdraw(session).exceptionally(error->null);
            else if(pending!=null)offlineRetirement=pending.handle((value,error)->error==null?value:null)
                .thenCompose(value->value==null?CompletableFuture.completedFuture(null):new CloudOfflineIdentityClient(runtime.http()).withdraw(value).exceptionally(error->null));
        }
    }
    /** User save/remove/retry is an explicit new activation attempt. */
    public static void refreshOfflineIdentity(){Minecraft.getInstance().execute(()->reset(Minecraft.getInstance(),CloudClientRuntime.state()));}

    /** Local selection callbacks request immediate publication; tick also notices texture changes. */
    public static void publishCurrentSelection() { nextPublish = 0; }

    /** A verified binding becomes usable immediately; results from another instance are ignored. */
    public static void requestIdentityRefresh(CloudClientRuntime.RuntimeState runtime) {
        Minecraft.getInstance().execute(() -> {
            if (runtime == null || runtime != CloudClientRuntime.state() || runtime != sessionRuntime) return;
            identityAttempt++; identifying = false; identityRefreshRequested = true;
            setStatus("checking_identity");
        });
    }

    private static CloudPlayerSelection localSelection(CloudClientRuntime.RuntimeState runtime) {
        Player player = Minecraft.getInstance().player;
        var capability = PlayerCapability.get(player);
        if (capability.isEmpty()) return null;
        var cap = capability.get(); String modelId = cap.getModelId();
        if (!CloudAssetIdentity.isRuntimeModelId(modelId) || cap.isForceDisabled()) return null;
        String instance = runtime.instance().instanceId();
        CloudAssetSummary asset = CloudSelectedModelRecovery.findAsset(instance, modelId, List.copyOf(runtime.assetCatalog().snapshot().values()));
        if (asset == null) asset = CloudSelectedModelRecovery.findAsset(instance, modelId, CloudModelSelectionStore.recent(instance));
        return asset == null ? null : new CloudPlayerSelection(instance, originFingerprint(runtime), asset.ref(), asset.format(), Objects.requireNonNullElse(cap.currentTextureName, "default"));
    }

    private static void publish(CloudClientRuntime.RuntimeState runtime, CloudPlayerSelection selection, long now) {
        CloudPlayerMotion motion = selection != null && motionSupported(runtime) ? CloudPlayerMotionSync.snapshot(selection.runtimeModelId()) : null;
        JsonObject display = selection == null ? null : localDisplay(runtime);
        boolean changed = !Objects.equals(motion, lastPublishedMotion) && now >= nextMotionPublish
                || !Objects.equals(display, lastPublishedDisplay) && now >= nextDisplayPublish;
        if (publishing || identityId == null && OFFLINE.session()==null || now < nextPublish && hasAttempted && Objects.equals(selection, lastAttempted) && !changed) return;
        lastAttempted = selection; hasAttempted = true;
        publishing = true; nextPublish = now + 15000; nextMotionPublish = now + 250; nextDisplayPublish = now + 1000; long token = generation;
        var api = new CloudPlayerPresenceClient(runtime.http()); UUID uuid = Minecraft.getInstance().player.getUUID();
        JsonObject nameProof = ownNameProof;
        publicationUuid = uuid;
        var offlineSession=OFFLINE.session();
        boolean hidden=!com.micaftic.morpher.core.network.NetworkAccess.allowsCloud()||PrivacyMode.isActive();
        CompletableFuture<Long> operation;
        if(offlineSession!=null){
            operation=new CloudOfflineIdentityClient(runtime.http()).publish(offlineSession,hidden?null:selection,hidden?null:motion,hidden?null:display);
            operation.whenComplete((value,error)->{if(error==null)OFFLINE.acknowledge(offlineSession,value);});
        }else{
            CompletableFuture<Long> revision = ownRevision < 0 ? api.revision(identityId) : CompletableFuture.completedFuture(ownRevision);
            operation = revision.thenCompose(expected -> current(token, runtime)
                ? api.publish(identityId, uuid, expected, hidden?null:selection, nameProof,hidden?null:motion,hidden?null:display)
                : CompletableFuture.failedFuture(new CancellationException()));
        }
        pendingPublication = operation;
        operation.whenComplete((value, error) -> Minecraft.getInstance().execute(() -> {
            if (!current(token, runtime)) return; publishing = false;
            if (pendingPublication == operation) pendingPublication = null;
            if (error == null) { ownRevision = value; lastPublished = selection; lastPublishedMotion = motion; lastPublishedDisplay = display; hasPublished = true;
                setStatus(motionSupported(runtime) ? "synced_all" : "synced_without_motion"); }
            else { if(offlineSession!=null)OFFLINE.failed(error,System.currentTimeMillis()); ownRevision = -1; nextPublish = System.currentTimeMillis() + 3000; hasPublished = false;
                nextMotionPublish = nextPublish;
                status = net.minecraft.network.chat.Component.translatable("gui.sparkle_morpher.cloud_player.publish_failed", statusError(error)); statusFailed = true; YesSteveModel.LOGGER.warn("[SM][CloudPlayer] publish: {}", message(error)); }
        }));
    }

    private static void poll(CloudClientRuntime.RuntimeState runtime, List<Player> peers, long now) {
        polling = true; nextPoll = now + (motionSupported(runtime) ? 250 : 1000); long token = generation;
        var api = new CloudPlayerPresenceClient(runtime.http()); List<CompletableFuture<Map<UUID, CloudPlayerDiscoveryEntry>>> requests = new ArrayList<>();
        List<UUID> ids = peers.stream().map(Player::getUUID).distinct().toList();
        for (int i = 0; i < ids.size(); i += 64) requests.add(api.queryDetailed(ids.subList(i, Math.min(i + 64, ids.size())),runtime.instanceInfo()!=null&&runtime.instanceInfo().supports(CloudOfflineIdentityClient.CAPABILITY)));
        CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new)).whenComplete((ignored, error) -> Minecraft.getInstance().execute(() -> {
            if (!current(token, runtime)) return; polling = false;
            if (error != null) { nextPoll = System.currentTimeMillis() + 3000; status = net.minecraft.network.chat.Component.translatable("gui.sparkle_morpher.cloud_player.query_failed", statusError(error)); statusFailed = true; return; }
            if ((!com.micaftic.morpher.core.network.NetworkAccess.allowsCloud() || PrivacyMode.isActive())) return;
            Map<UUID, CloudPlayerDiscoveryEntry> entries = new HashMap<>(); requests.forEach(request -> entries.putAll(request.join()));
            lastPeerEntries = Map.copyOf(entries);
            lastPollSuccess = System.currentTimeMillis();
            for (Player player : Minecraft.getInstance().level.players()) if (player != Minecraft.getInstance().player && ids.contains(player.getUUID())) {
                var entry=entries.get(player.getUUID());
                String publisher=entry==null?null:entry.publisherId();
                PUBLISHERS.accept(player.getUUID(),publisher,()->clearRemote(player));
                CloudPlayerSelection selection = entry==null?null:entry.selection();
                if (selection == null) clearRemote(player);
                else {
                    if (!CloudPlayerMotionSync.receive(player, selection)) continue;
                    DISPLAY.receive(player.getUUID(), selection.appearanceRevision(), selection.displayState(), System.nanoTime());
                    CloudPlayerSelection appearance = selection.withoutMotion();
                    var old = STATE.get(player.getUUID());
                    if (old == null || !appearance.equals(old.selection())) { STATE.publish(player.getUUID(), appearance); ATTEMPTS.remove(player.getUUID()); }
                }
            }
        }));
    }

    private static String message(Throwable error) {
        while (error instanceof CompletionException && error.getCause() != null) error = error.getCause();
        return Objects.requireNonNullElse(error.getMessage(), error.getClass().getSimpleName());
    }

    private static JsonObject localDisplay(CloudClientRuntime.RuntimeState runtime) {
        if (runtime.instanceInfo() == null || !runtime.instanceInfo().supports("player_display_state_v1")) return null;
        String scope = runtime.scopeLifecycle().activeScopeId(), epoch = runtime.scopeLifecycle().activeWorldEpoch();
        Minecraft client = Minecraft.getInstance();
        if (scope == null || epoch == null || client.player == null || client.level == null) return null;
        try {
            return PlayerCapability.get(client.player).map(cap -> new CloudPlayerDisplayState(scope, epoch,
                    client.level.dimension().identifier().toString(),
                    cap.getPositionTracker().snapshot((int) Math.min(256, runtime.instanceInfo().maxVisualVariables())), 0, 0)
                    .toJson(runtime.instanceInfo().maxVisualStateBytes(), runtime.instanceInfo().maxVisualVariables())).orElse(null);
        } catch (IllegalArgumentException budget) { return null; }
    }
    private static void applyDisplay(Player player, CloudClientRuntime.RuntimeState runtime) {
        Minecraft client = Minecraft.getInstance();
        var state = DISPLAY.get(player.getUUID(), runtime.scopeLifecycle().activeScopeId(),
                runtime.scopeLifecycle().activeWorldEpoch(), client.level.dimension().identifier().toString(), System.nanoTime());
        PlayerCapability.get(player).ifPresent(cap -> cap.getPositionTracker().applyDisplayState(state));
    }

    private static boolean motionSupported(CloudClientRuntime.RuntimeState runtime) {
        return runtime.instanceInfo() != null && runtime.instanceInfo().playerMotionSupported();
    }

    private static String originFingerprint(CloudClientRuntime.RuntimeState runtime) {
        return CloudAssetCache.sha256(runtime.instance().origin().toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void apply(Player player, CloudPlayerAppearanceState.Snapshot token) {
        if ((!com.micaftic.morpher.core.network.NetworkAccess.allowsCloud() || PrivacyMode.isActive()) || peerBlocks(player.getUUID())) return;
        var runtime = CloudClientRuntime.state();
        Attempt previous = ATTEMPTS.get(player.getUUID());
        if (previous != null && previous.token().equals(token) && previous.entity() == player
                && previous.runtime() == runtime && (previous.pending() || previous.applied() || System.currentTimeMillis() < previous.retryAt())) return;
        PlayerCapability.get(player).ifPresent(cap -> {
            // A missing/denied Cloud model must not draw the observer's local fallback.
            if(!com.micaftic.morpher.client.peer.ClientPeerRuntime.ownsAppearance(player.getUUID())) cap.setForceDisabled(true);
            CloudPlayerSelection selection = token.selection();
            if (runtime == null || !selection.instanceId().equals(runtime.instance().instanceId())
                    || !selection.originSha256().equals(originFingerprint(runtime))) {
                ATTEMPTS.put(player.getUUID(), new Attempt(token, player, runtime, System.currentTimeMillis() + 5000, false, false));
                return;
            }
            Object world = level;
            Attempt attempt = new Attempt(token, player, runtime, 0, true, false);
            ATTEMPTS.put(player.getUUID(), attempt);
            importModel(runtime, selection).whenComplete((modelId, failure) -> Minecraft.getInstance().execute(() -> {
                if (level != world || Minecraft.getInstance().level != world || CloudClientRuntime.state() != runtime
                        || !STATE.isCurrent(token) || (!com.micaftic.morpher.core.network.NetworkAccess.allowsCloud() || PrivacyMode.isActive())
                        || peerBlocks(player.getUUID())
                        || !Minecraft.getInstance().level.players().contains(player)) {
                    ATTEMPTS.remove(player.getUUID(), attempt);
                    return;
                }
                ATTEMPTS.put(player.getUUID(), new Attempt(token, player, runtime, System.currentTimeMillis() + 5000, false, failure == null));
                if (failure == null) {
                    releaseReady(player.getUUID());
                    READY.put(player.getUUID(),new Ready(token,player,runtime,modelId,ClientModelManager.acquireRuntimeModelLease(modelId)));
                    com.micaftic.morpher.client.peer.ClientPeerRuntime.yieldToCloud(player.getUUID());
                    cap.initModelWithTexture(modelId, selection.textureId());
                    cap.setForceDisabled(false);
                    YesSteveModel.LOGGER.info("[SM][CloudPlayer] applied player={} asset={} revision={} texture={}", player.getUUID(), selection.ref().assetId(), selection.ref().revision(), selection.textureId());
                } else {
                    YesSteveModel.LOGGER.warn("[SM][CloudPlayer] failed player={} asset={} revision={}: {}", player.getUUID(), selection.ref().assetId(), selection.ref().revision(), failure.toString());
                }
            }));
        });
    }

    private static CompletableFuture<String> importModel(CloudClientRuntime.RuntimeState runtime, CloudPlayerSelection selection) {
        String id = selection.runtimeModelId();
        if (authorizationRuntime != runtime) {
            authorizationRuntime = runtime; AUTHORIZED.clear(); IMPORTS.clear();
        }
        if (AUTHORIZED.contains(id) && ClientModelManager.getAvailableModelIds().contains(id)) return CompletableFuture.completedFuture(id);
        CompletableFuture<String> existing = IMPORTS.get(id);
        if (existing != null) return existing;
        CompletableFuture<String> result = new CompletableFuture<>();
        IMPORTS.put(id, result);
        // Only the authenticated Cloud response supplies asset references; never trust a game-server packet.
        // The configured Cloud authenticates every exact revision GET; the display bytes are SHA-verified in memory.
        runtime.downloadDisplayAsset(selection.ref(), selection.format())
                .thenApply(com.micaftic.morpher.cloud.client.CloudAssetClient.MemoryAsset::bytes)
                .whenComplete((bytes, failure) -> Minecraft.getInstance().execute(() -> {
                    if (CloudClientRuntime.state() != runtime) result.completeExceptionally(new IllegalStateException("Cloud session changed"));
                    else if (failure != null) result.completeExceptionally(failure);
                    else {
                        AUTHORIZED.add(id);
                        if (ClientModelManager.getAvailableModelIds().contains(id)) result.complete(id);
                        else ClientModelManager.importCloudModelInMemory(id, selection.importFileName(), bytes, error -> {
                            if (error == null) result.complete(id); else result.completeExceptionally(new IllegalStateException(error.getString()));
                        });
                    }
                    result.whenComplete((ignored, error) -> IMPORTS.remove(id, result));
                }));
        return result;
    }
}
