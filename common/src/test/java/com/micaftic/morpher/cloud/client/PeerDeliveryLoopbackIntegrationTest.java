package com.micaftic.morpher.cloud.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.micaftic.morpher.cloud.CloudInstanceConfig;
import com.micaftic.morpher.peer.LocalShareSourceResolver;
import com.micaftic.morpher.peer.PeerAssetManifest;
import com.micaftic.morpher.peer.PeerAssetStore;
import com.micaftic.morpher.peer.PeerDeliveryOffer;
import com.micaftic.morpher.peer.PeerDeliveryReceipt;
import com.micaftic.morpher.peer.PeerEndpoint;
import com.micaftic.morpher.peer.PeerInvitation;
import com.micaftic.morpher.peer.PeerRoomRuntime;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** Independent Phase A acceptance: Cloud only signals; real model bytes travel through the existing peer TLS room. */
class PeerDeliveryLoopbackIntegrationTest {
    @TempDir Path temporary;

    private record HttpRecord(String method, String path, String auth, String body) {}
    private record StoredOffer(String identity, UUID entity, String invitation, long expiresAt) {}
    private record ReceivedAsset(PeerAssetStore.Verified asset) {}

    @Test void cloudCarriesOnlyBoundedSignalingWhileModelBytesUseExistingPeerRoom() throws Exception {
        UUID publisherId = UUID.fromString("44444444-4444-4444-8444-444444444444");
        UUID observerId = UUID.fromString("55555555-5555-4555-8555-555555555555");
        String identity = "identity_pub";
        String marker = "PEER_ONLY_MODEL_BYTES_" + UUID.randomUUID();
        int port;
        try (ServerSocket free = new ServerSocket(0)) { port = free.getLocalPort(); }

        Map<String, StoredOffer> offers = new ConcurrentHashMap<>();
        AtomicBoolean modeEnabled = new AtomicBoolean(true);
        List<HttpRecord> records = new CopyOnWriteArrayList<>();
        HttpServer cloud = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        cloud.createContext("/v1/players", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            records.add(new HttpRecord(method, path, exchange.getRequestHeaders().getFirst("Authorization"), body));
            String response;
            int status = 200;
            if (path.equals("/v1/players/me/peer-offer")) {
                JsonObject request = JsonParser.parseString(body).getAsJsonObject();
                UUID entity = UUID.fromString(request.get("entity_uuid").getAsString());
                if (method.equals("PUT")) {
                    if (!modeEnabled.get()) {
                        status = 400;
                        response = "{\"message\":\"peer delivery disabled\"}";
                    } else {
                        String invitation = request.get("invitation").getAsString();
                        long expiresAt = Math.min(System.currentTimeMillis() + 60_000, PeerInvitation.decode(invitation).expiresAt().toEpochMilli());
                        offers.put(entity.toString(), new StoredOffer(request.get("identity_id").getAsString(), entity, invitation, expiresAt));
                        response = "{\"peer_offer\":{\"version\":1,\"expires_at_unix_ms\":" + expiresAt + ",\"capabilities\":[\"peer_delivery_v1\"]}}";
                    }
                } else {
                    boolean withdrawn = offers.remove(entity.toString()) != null;
                    response = "{\"ok\":true,\"withdrawn\":" + withdrawn + "}";
                }
            } else if (path.equals("/v1/players/appearances/query")) {
                JsonArray entries = new JsonArray();
                long now = System.currentTimeMillis();
                for (var element : JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("entity_uuids")) {
                    String id = element.getAsString();
                    StoredOffer offer = offers.get(id);
                    JsonObject row = new JsonObject();
                    row.addProperty("entity_uuid", id);
                    if (modeEnabled.get() && offer != null && offer.expiresAt() > now) {
                        row.addProperty("revision", 1);
                        row.add("selection", com.google.gson.JsonNull.INSTANCE);
                        row.addProperty("publisher_id", "verified:" + offer.identity());
                        row.addProperty("identity_kind", "VERIFIED");
                        row.addProperty("discovery_status", "ACTIVE");
                        JsonObject signal = new JsonObject();
                        signal.addProperty("version", 1);
                        signal.addProperty("invitation", offer.invitation());
                        signal.addProperty("expires_at_unix_ms", offer.expiresAt());
                        JsonArray capabilities = new JsonArray();
                        capabilities.add("peer_delivery_v1");
                        signal.add("capabilities", capabilities);
                        row.add("peer_offer", signal);
                    } else {
                        row.addProperty("revision", 0);
                        row.add("selection", com.google.gson.JsonNull.INSTANCE);
                    }
                    entries.add(row);
                }
                JsonObject envelope = new JsonObject();
                envelope.add("entries", entries);
                response = envelope.toString();
            } else {
                status = 404;
                response = "{\"message\":\"not found\"}";
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        cloud.start();

        LinkedBlockingQueue<Runnable> events = new LinkedBlockingQueue<>();
        Runnable pump = () -> { Runnable task; while ((task = events.poll()) != null) task.run(); };
        CompletableFuture<PeerInvitation> publisherInvitation = new CompletableFuture<>();

        class HostRooms implements CloudPeerDeliveryCoordinator.Rooms {
            PeerRoomRuntime runtime;
            public boolean hostBrokered(UUID entityUuid) {
                runtime = new PeerRoomRuntime(temporary.resolve("publisher"), events::add, snapshot -> {}, status -> {});
                runtime.host(PeerEndpoint.parse("127.0.0.1:" + port), publisherId, List.of(publisherId, observerId), publisherInvitation::complete);
                return true;
            }
            public boolean brokeredHostRunning() { return runtime != null && !runtime.isClosed(); }
            public void stopBrokeredHost() { var old = runtime; runtime = null; if (old != null) old.close(); }
            public boolean joinBrokered(PeerInvitation invitation) { return false; }
            public boolean brokeredObserverRunning() { return false; }
            public void stopBrokeredObserver() {}
        }
        class ObserverRooms implements CloudPeerDeliveryCoordinator.Rooms {
            PeerRoomRuntime runtime;
            volatile com.micaftic.morpher.peer.PeerRoomCoordinator.Snapshot snapshot;
            public boolean hostBrokered(UUID entityUuid) { return false; }
            public boolean brokeredHostRunning() { return false; }
            public void stopBrokeredHost() {}
            public boolean joinBrokered(PeerInvitation invitation) {
                if (runtime != null && !runtime.isClosed()) return false;
                var next = new PeerRoomRuntime(temporary.resolve("observer"), events::add, value -> snapshot = value, status -> {});
                next.join(invitation, observerId);
                runtime = next;
                return true;
            }
            public boolean brokeredObserverRunning() { return runtime != null && !runtime.isClosed(); }
            public void stopBrokeredObserver() { var old = runtime; runtime = null; if (old != null) old.close(); }
        }

        HostRooms hostRooms = new HostRooms();
        ObserverRooms observerRooms = new ObserverRooms();
        List<ReceivedAsset> receivedAssets = new ArrayList<>();
        List<com.micaftic.morpher.peer.PeerFailure> downloadErrors = new ArrayList<>();
        CloudPeerDeliveryCoordinator publisherCoordinator = null;
        CloudPeerDeliveryCoordinator observerCoordinator = null;
        try (HttpClient delegate = HttpClient.newHttpClient()) {
            CloudInstanceConfig instance = CloudInstanceConfig.v1("official", URI.create("https://cloud.example.test"));
            CloudHttpClient http = new CloudHttpClient(instance,
                    new CloudPlayerPresenceClientTest.LoopbackClient(delegate, URI.create("http://127.0.0.1:" + cloud.getAddress().getPort())), "isolated-test-session");
            CloudPlayerPresenceClient presence = new CloudPlayerPresenceClient(http);
            CloudPeerDeliveryCoordinator.Api api = new CloudPeerDeliveryCoordinator.Api() {
                public CompletableFuture<PeerDeliveryReceipt> put(String identityId, UUID entityUuid, String invitation, JsonObject proof) {
                    return presence.putPeerOffer(identityId, entityUuid, invitation, proof);
                }
                public CompletableFuture<Void> delete(String identityId, UUID entityUuid) {
                    return presence.withdrawPeerOffer(identityId, entityUuid);
                }
            };
            publisherCoordinator = new CloudPeerDeliveryCoordinator(api, hostRooms, events::add, () -> {});
            observerCoordinator = new CloudPeerDeliveryCoordinator(api, observerRooms, events::add, () -> {});
            final CloudPeerDeliveryCoordinator publisher = publisherCoordinator;
            final CloudPeerDeliveryCoordinator observer = observerCoordinator;

            long now = System.currentTimeMillis();
            Object policy = new Object();
            publisher.tickPublisher(new CloudPeerDeliveryCoordinator.PublisherInput(true, policy, true, identity, publisherId, null, null, 15_000, now));
            assertNotNull(hostRooms.runtime);
            await(pump, publisherInvitation::isDone, "publisher room invitation");
            PeerInvitation invite = publisherInvitation.getNow(null);

            publisher.tickPublisher(new CloudPeerDeliveryCoordinator.PublisherInput(true, policy, true, identity, publisherId, null, invite, 15_000, now + 100));
            await(pump, publisher::offerActive, "publisher registration acknowledgement");
            assertEquals(1, offers.size());
            assertEquals(invite.encode(), offers.get(publisherId.toString()).invitation());

            CompletableFuture<Map<UUID, CloudPlayerDiscoveryEntry>> queryFuture = presence.queryDetailed(List.of(publisherId), false);
            await(pump, queryFuture::isDone, "observer appearance query");
            var entries = queryFuture.get(5, TimeUnit.SECONDS);
            CloudPlayerDiscoveryEntry observed = entries.get(publisherId);
            assertNotNull(observed);
            assertNotNull(observed.peerOffer());
            assertEquals(invite.encode(), observed.peerOffer().invitation());
            assertEquals(invite.roomId(), PeerInvitation.decode(observed.peerOffer().invitation()).roomId());

            observer.observe(new CloudPeerDeliveryCoordinator.ObserverInput(true, true, observerId, java.util.Set.of(publisherId, observerId), entries.values(), now + 200));
            await(pump, () -> observerRooms.runtime != null && observerRooms.runtime.connected(), "observer joined existing peer room");
            assertEquals(publisherId, observer.observedTarget());

            Path source = Files.createDirectory(temporary.resolve("local-model"));
            Files.writeString(source.resolve("m.bbmodel"), "{\"name\":\"" + marker + "\"}");
            hostRooms.runtime.share(() -> new LocalShareSourceResolver.Selection(source, "m.bbmodel", "bbmodel-v1", Map.of("m.bbmodel", PeerAssetManifest.Role.MODEL)), "default");
            await(pump, () -> {
                if (hostRooms.runtime.publishedAppearance() == null) return false;
                pump.run();
                var latest = observerRooms.snapshot;
                var member = latest == null ? java.util.Optional.<com.micaftic.morpher.peer.PeerRoomCoordinator.Member>empty() : latest.members().stream()
                        .filter(m -> m.session().minecraftUuid().equals(publisherId) && m.appearance() != null && !m.appearance().cleared())
                        .findFirst();
                if (member.isPresent() && receivedAssets.isEmpty() && downloadErrors.isEmpty()) {
                    observerRooms.runtime.download(member.get(), () -> true, (asset, lease) -> {
                        try { receivedAssets.add(new ReceivedAsset(asset)); } finally { lease.close(); }
                    }, failure -> downloadErrors.add(failure));
                }
                return !receivedAssets.isEmpty();
            }, "existing peer room transfer");
            ReceivedAsset received = receivedAssets.getFirst();
            assertNotNull(received, "model must arrive through the existing peer room");
            assertTrue(received.asset().manifest().totalBytes() > 0);
            assertTrue(Files.readString(received.asset().entrypoint()).contains(marker));

            // The Cloud transcript contains the bounded invitation signal, never the model payload.
            List<HttpRecord> metadata = new ArrayList<>(records);
            assertFalse(metadata.isEmpty());
            boolean sawPut = false;
            for (HttpRecord record : metadata) {
                assertTrue(record.path().equals("/v1/players/me/peer-offer") || record.path().equals("/v1/players/appearances/query"), record.path());
                assertEquals("Bearer isolated-test-session", record.auth());
                assertFalse(record.body().contains(marker), "model bytes must never enter a Cloud request");
                assertTrue(record.body().length() < 16 * 1024, "only bounded metadata is sent");
                if (record.method().equals("PUT")) {
                    sawPut = true;
                    assertEquals(invite.encode(), JsonParser.parseString(record.body()).getAsJsonObject().get("invitation").getAsString());
                }
            }
            assertTrue(sawPut);
            assertTrue(metadata.stream().noneMatch(record -> record.path().contains("/assets") || record.path().contains("upload") || record.path().contains("download")));
            assertTrue(offers.get(publisherId.toString()).invitation().length() < 8 * 1024);

            // Hot-disable on the server: renewal is rejected, the client withdraws through DELETE (allowed while off), and both rooms close.
            modeEnabled.set(false);
            publisher.tickPublisher(new CloudPeerDeliveryCoordinator.PublisherInput(true, policy, true, identity, publisherId, null, invite, 15_000, now + 60_000));
            await(pump, () -> offers.isEmpty() && !hostRooms.brokeredHostRunning(), "hot-disabled publisher withdraws offer and closes room");
            assertTrue(publisher.publisherSuspended());

            CompletableFuture<Map<UUID, CloudPlayerDiscoveryEntry>> afterOff = presence.queryDetailed(List.of(publisherId), false);
            await(pump, afterOff::isDone, "observer query after hot disable");
            var offEntries = afterOff.get(5, TimeUnit.SECONDS);
            assertNull(offEntries.get(publisherId).peerOffer());
            observer.observe(new CloudPeerDeliveryCoordinator.ObserverInput(true, true, observerId, java.util.Set.of(publisherId, observerId), offEntries.values(), now + 60_100));
            pump.run();
            assertFalse(observerRooms.brokeredObserverRunning(), "observer closes the brokered room when the offer disappears");
            assertNull(observer.observedTarget());

            List<HttpRecord> finalRecords = new ArrayList<>(records);
            assertTrue(finalRecords.stream().anyMatch(record -> record.method().equals("DELETE")
                    && record.path().equals("/v1/players/me/peer-offer")
                    && JsonParser.parseString(record.body()).getAsJsonObject().get("entity_uuid").getAsString().equals(publisherId.toString())));
            for (HttpRecord record : finalRecords) {
                assertFalse(record.body().contains(marker));
                assertTrue(record.body().length() < 16 * 1024);
            }
            assertTrue(offers.isEmpty());
            assertFalse(observerRooms.brokeredObserverRunning());
            assertFalse(hostRooms.brokeredHostRunning());
        } finally {
            if (publisherCoordinator != null) publisherCoordinator.dispose();
            if (observerCoordinator != null) observerCoordinator.dispose();
            hostRooms.stopBrokeredHost();
            observerRooms.stopBrokeredObserver();
            cloud.stop(0);
        }
    }

    private static void await(Runnable pump, java.util.function.BooleanSupplier condition, String description) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            pump.run();
            Thread.sleep(10);
        }
        assertTrue(condition.getAsBoolean(), "timed out waiting for " + description);
    }
}
