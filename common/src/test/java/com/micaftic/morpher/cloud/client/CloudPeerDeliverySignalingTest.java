package com.micaftic.morpher.cloud.client;

import com.google.gson.JsonParser;
import com.micaftic.morpher.cloud.CloudInstanceConfig;
import com.micaftic.morpher.peer.PeerContentRoot;
import com.micaftic.morpher.peer.PeerDelivery;
import com.micaftic.morpher.peer.PeerEndpoint;
import com.micaftic.morpher.peer.PeerDeliveryOffer;
import com.micaftic.morpher.peer.PeerInvitation;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class CloudPeerDeliverySignalingTest {
    private static final String A = "aaaaaaaa-aaaa-4aaa-aaaa-aaaaaaaaaaaa";
    private static final String B = "bbbbbbbb-bbbb-4bbb-bbbb-bbbbbbbbbbbb";

    private record Request(String method, String path, String auth, String body) {}

    private static PeerInvitation invitation(long ttlSeconds) {
        return new PeerInvitation(UUID.randomUUID(), List.of(PeerEndpoint.parse("127.0.0.1:26437")),
                PeerContentRoot.digest(new byte[]{1, 2, 3}), Instant.now().plusSeconds(ttlSeconds), new byte[32]);
    }

    @Test void publisherPutDeleteAndObserverOfferUseOnlyTheMetadataContract() throws Exception {
        PeerInvitation invite = invitation(300);
        String encoded = invite.encode();
        long expiresAt = System.currentTimeMillis() + 60_000;
        var requests = new CopyOnWriteArrayList<Request>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String entries = "{\"entries\":["
                + "{\"entity_uuid\":\"" + B + "\",\"revision\":7,\"selection\":null,\"publisher_id\":\"verified:identity_pub\","
                + "\"identity_kind\":\"VERIFIED\",\"discovery_status\":\"ACTIVE\",\"future_entry_field\":1,"
                + "\"peer_offer\":{\"version\":1,\"invitation\":\"" + encoded + "\",\"expires_at_unix_ms\":" + expiresAt
                + ",\"capabilities\":[\"peer_delivery_v1\",\"future_offer_capability\"],\"future_offer_field\":\"x\"}},"
                + "{\"entity_uuid\":\"" + A + "\",\"revision\":1,\"selection\":null}"
                + "]}";
        server.createContext("/v1/players", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().getPath();
            requests.add(new Request(exchange.getRequestMethod(), path, exchange.getRequestHeaders().getFirst("Authorization"), body));
            String result;
            int status = 200;
            if (path.endsWith("/query")) result = entries;
            else if (exchange.getRequestMethod().equals("PUT")) {
                result = "{\"peer_offer\":{\"version\":1,\"expires_at_unix_ms\":" + expiresAt + ",\"capabilities\":[\"peer_delivery_v1\"]}}";
            } else result = "{\"ok\":true,\"withdrawn\":true}";
            byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try (HttpClient delegate = HttpClient.newHttpClient()) {
            var instance = CloudInstanceConfig.v1("official", URI.create("https://cloud.example.test"));
            var client = new CloudPlayerPresenceClient(new CloudHttpClient(instance,
                    new CloudPlayerPresenceClientTest.LoopbackClient(delegate, URI.create("http://127.0.0.1:" + server.getAddress().getPort())), "isolated-test-session"));
            UUID entity = UUID.fromString(B);
            var proof = JsonParser.parseString("{\"value\":\"public-signed-property\",\"signature\":\"public-signature\",\"future\":1}").getAsJsonObject();
            var receipt = client.putPeerOffer("identity_current", entity, encoded, proof).get(10, TimeUnit.SECONDS);
            assertTrue(receipt.supported());
            assertEquals(expiresAt, receipt.expiresAtUnixMs());
            assertEquals(1, receipt.version());
            assertEquals(java.util.Set.of("peer_delivery_v1"), receipt.capabilities());

            client.putPeerOffer("identity_current", entity, encoded, null).get(10, TimeUnit.SECONDS);
            client.withdrawPeerOffer("identity_current", entity).get(10, TimeUnit.SECONDS);

            var parsed = client.queryDetailed(List.of(entity, UUID.fromString(A)), false).get(10, TimeUnit.SECONDS);
            var offered = parsed.get(entity);
            assertEquals("verified:identity_pub", offered.publisherId());
            assertEquals(CloudPlayerDiscoveryEntry.Status.ACTIVE, offered.status());
            assertEquals(new com.micaftic.morpher.peer.PeerDeliveryOffer(1, encoded, expiresAt, java.util.Set.of("peer_delivery_v1", "future_offer_capability")), offered.peerOffer());
            assertNull(parsed.get(UUID.fromString(A)).peerOffer());

            List<Request> recorded = new ArrayList<>(requests);
            assertEquals(4, recorded.size());
            assertEquals("PUT", recorded.get(0).method());
            assertEquals("/v1/players/me/peer-offer", recorded.get(0).path());
            var first = JsonParser.parseString(recorded.get(0).body()).getAsJsonObject();
            assertEquals("identity_current", first.get("identity_id").getAsString());
            assertEquals(B, first.get("entity_uuid").getAsString());
            assertEquals(encoded, first.get("invitation").getAsString());
            assertEquals("public-signed-property", first.getAsJsonObject("profile_name_proof").get("value").getAsString());
            assertFalse(first.has("invitation_hint"));
            var second = JsonParser.parseString(recorded.get(1).body()).getAsJsonObject();
            assertFalse(second.has("profile_name_proof"));
            assertEquals("DELETE", recorded.get(2).method());
            assertEquals("/v1/players/me/peer-offer", recorded.get(2).path());
            var withdrawal = JsonParser.parseString(recorded.get(2).body()).getAsJsonObject();
            assertEquals("identity_current", withdrawal.get("identity_id").getAsString());
            assertEquals(B, withdrawal.get("entity_uuid").getAsString());
            assertEquals(2, withdrawal.size());
            assertEquals("POST", recorded.get(3).method());
            assertEquals("/v1/players/appearances/query", recorded.get(3).path());
            for (var request : recorded) assertEquals("Bearer isolated-test-session", request.auth());
            for (int i = 0; i < 3; i++) {
                assertTrue(recorded.get(i).body().length() < 16 * 1024);
                assertFalse(recorded.get(i).path().contains("assets"));
            }
        } finally {
            server.stop(0);
        }
    }

    @Test void malformedReceiptsAreRejectedWithoutEchoingInvitation() {
        for (String body : new String[]{
                "{}", "{\"peer_offer\":null}", "{\"peer_offer\":{\"version\":2,\"expires_at_unix_ms\":5,\"capabilities\":[\"peer_delivery_v1\"]}}",
                "{\"peer_offer\":{\"version\":1,\"expires_at_unix_ms\":5,\"capabilities\":[\"other\"]}}",
                "{\"peer_offer\":{\"version\":1,\"expires_at_unix_ms\":0,\"capabilities\":[\"peer_delivery_v1\"]}}",
                "{\"peer_offer\":{\"version\":\"1\",\"expires_at_unix_ms\":5,\"capabilities\":[\"peer_delivery_v1\"]}}"
        }) {
            assertThrows(IllegalArgumentException.class, () -> CloudPlayerPresenceClient.parsePeerOfferReceipt(body), body);
        }
        var receipt = CloudPlayerPresenceClient.parsePeerOfferReceipt("{\"peer_offer\":{\"version\":1,\"expires_at_unix_ms\":5,\"capabilities\":[\"peer_delivery_v1\"]}}");
        assertEquals(5, receipt.expiresAtUnixMs());
    }

    @Test void invalidInvitationRequestsAreRejectedLocallyWithoutLeakingTheValue() {
        var api = new CloudPlayerPresenceClient(new CloudHttpClient(
                CloudInstanceConfig.v1("official", URI.create("https://cloud.example.test"))));
        UUID id = UUID.randomUUID();
        for (String bad : new String[]{null, "", "spm-peer:not-base64!", "x".repeat(10), "spm-peer:" + "A".repeat(9000)}) {
            var error = assertThrows(IllegalArgumentException.class, () -> api.putPeerOffer("identity_current", id, bad, null));
            if (bad != null && bad.length() > 24) assertFalse(String.valueOf(error.getMessage()).contains(bad));
        }
        assertThrows(IllegalArgumentException.class, () -> api.putPeerOffer("bad identity", id, "spm-peer:abc", null));
        assertThrows(IllegalArgumentException.class, () -> api.putPeerOffer(null, id, "spm-peer:abc", null));
        assertThrows(NullPointerException.class, () -> api.putPeerOffer("identity_current", null, "spm-peer:abc", null));
        assertThrows(NullPointerException.class, () -> api.withdrawPeerOffer("identity_current", null));
    }

    @Test void malformedOrMissingOffersDoNotBreakAppearanceDiscoveryAndRedactionHolds() {
        var api = new CloudPlayerPresenceClient(new CloudHttpClient(
                CloudInstanceConfig.v1("official", URI.create("https://cloud.example.test"))));
        PeerInvitation invite = invitation(120);
        String encoded = invite.encode();
        long expires = System.currentTimeMillis() + 60_000;
        String goodOffer = "\"peer_offer\":{\"version\":1,\"invitation\":\"" + encoded + "\",\"expires_at_unix_ms\":" + expires + ",\"capabilities\":[\"peer_delivery_v1\"]}";
        String selection = "\"asset_id\":\"m\",\"asset_revision\":2,\"raw_sha256\":\"" + "a".repeat(64) + "\",\"format\":\"ysm\",\"texture_id\":\"default\"";
        for (String badOffer : new String[]{
                "\"peer_offer\":null", "\"peer_offer\":[]", "\"peer_offer\":{}",
                "\"peer_offer\":{\"version\":\"1\",\"invitation\":\"" + encoded + "\",\"expires_at_unix_ms\":1,\"capabilities\":[\"peer_delivery_v1\"]}",
                "\"peer_offer\":{\"version\":1,\"invitation\":7,\"expires_at_unix_ms\":1,\"capabilities\":[\"peer_delivery_v1\"]}",
                "\"peer_offer\":{\"version\":1,\"invitation\":\"spm-peer:x\",\"expires_at_unix_ms\":0,\"capabilities\":[\"peer_delivery_v1\"]}",
                "\"peer_offer\":{\"version\":1,\"invitation\":\"spm-peer:x\",\"expires_at_unix_ms\":1,\"capabilities\":\"peer_delivery_v1\"}",
                "\"peer_offer\":{\"version\":1,\"invitation\":\"spm-peer:x\",\"expires_at_unix_ms\":1,\"capabilities\":[7]}"
        }) {
            var parsed = api.parseDetailed("{\"entries\":[{\"entity_uuid\":\"" + A + "\",\"revision\":3,\"selection\":{" + selection + "}," + badOffer + "}]}");
            var entry = parsed.get(UUID.fromString(A));
            assertNull(entry.peerOffer(), badOffer);
            assertNotNull(entry.selection(), "appearance must survive a malformed optional offer: " + badOffer);
        }
        var withGood = api.parseDetailed("{\"entries\":[{\"entity_uuid\":\"" + A + "\",\"revision\":3,\"selection\":{" + selection + "}," + goodOffer + "}]}");
        assertEquals(encoded, withGood.get(UUID.fromString(A)).peerOffer().invitation());
        assertFalse(withGood.get(UUID.fromString(A)).peerOffer().toString().contains(encoded));
        assertFalse(invite.toString().contains(encoded.substring(9, 30)));
        assertFalse(PeerDelivery.fingerprint(withGood.get(UUID.fromString(A)).peerOffer()).contains(encoded.substring(9, 30)));
    }
}
