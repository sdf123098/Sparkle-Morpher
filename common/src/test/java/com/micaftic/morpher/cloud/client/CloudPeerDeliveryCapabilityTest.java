package com.micaftic.morpher.cloud.client;

import com.micaftic.morpher.cloud.CloudInstanceConfig;
import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;

class CloudPeerDeliveryCapabilityTest {
    private static final CloudInstanceConfig INSTANCE = CloudInstanceConfig.v1("test", URI.create("https://cloud.example"));
    private static String response(String fields) {
        return "{\"instance_id\":\"test\",\"origin\":\"https://cloud.example\",\"protocol\":\"spm.cloud.v1\"" + fields + "}";
    }

    @Test void legacyInstanceWithoutCapabilityOrMetadataStaysOff() {
        var info = CloudHttpClient.parseInstanceResponse(INSTANCE, response(""));
        assertNull(info.peerDelivery());
        assertFalse(info.supportsPeerDelivery());
        assertFalse(info.supports("peer_delivery_v1"));
    }

    @Test void capabilityWithoutPolicyOrPolicyWithoutCapabilityStaysOff() {
        var capabilityOnly = CloudHttpClient.parseInstanceResponse(INSTANCE,
                response(",\"capabilities\":[\"peer_delivery_v1\",\"future_capability\"]"));
        assertFalse(capabilityOnly.supportsPeerDelivery());
        assertNull(capabilityOnly.peerDelivery());
        var policyOnly = CloudHttpClient.parseInstanceResponse(INSTANCE,
                response(",\"peer_delivery\":{\"mode\":\"prefer_peer\",\"invite_ttl_seconds\":60,\"max_offers_per_identity\":4}"));
        assertFalse(policyOnly.supportsPeerDelivery());
        assertNull(policyOnly.peerDelivery());
    }

    @Test void enabledInstanceExposesBoundedPolicyAndIgnoresUnknownFields() {
        var info = CloudHttpClient.parseInstanceResponse(INSTANCE,
                response(",\"capabilities\":[\"player_motion_v1\",\"peer_delivery_v1\",\"future_capability\"],"
                        + "\"peer_delivery\":{\"mode\":\"prefer_peer\",\"invite_ttl_seconds\":30,\"max_offers_per_identity\":2,\"future_option\":true},"
                        + "\"future_root\":{\"nested\":[1,2,3]}"));
        assertTrue(info.supportsPeerDelivery());
        assertTrue(info.supports("future_capability"));
        assertEquals("prefer_peer", info.peerDelivery().mode());
        assertEquals(30, info.peerDelivery().inviteTtlSeconds());
        assertEquals(2, info.peerDelivery().maxOffersPerIdentity());
        assertEquals(10_000, info.peerDelivery().renewIntervalMillis());
        assertEquals(64, info.maxEntityQueryCount());
    }

    @Test void enabledPolicyDefaultsRenewalCadenceToAppearanceHeartbeat() {
        var info = CloudHttpClient.parseInstanceResponse(INSTANCE,
                response(",\"capabilities\":[\"peer_delivery_v1\"],\"peer_delivery\":{\"mode\":\"prefer_peer\"}"));
        assertTrue(info.supportsPeerDelivery());
        assertEquals(60, info.peerDelivery().inviteTtlSeconds());
        assertEquals(4, info.peerDelivery().maxOffersPerIdentity());
        assertEquals(15_000, info.peerDelivery().renewIntervalMillis());
    }

    @Test void offOrFutureModesDoNotEnablePhaseA() {
        for (String mode : new String[]{"\"off\"", "\"cloud_only\"", "\"future_mode\""}) {
            var info = CloudHttpClient.parseInstanceResponse(INSTANCE,
                    response(",\"capabilities\":[\"peer_delivery_v1\"],\"peer_delivery\":{\"mode\":" + mode + ",\"invite_ttl_seconds\":60,\"max_offers_per_identity\":4}"));
            assertFalse(info.supportsPeerDelivery(), mode);
            assertNull(info.peerDelivery(), mode);
        }
    }

    @Test void malformedOptionalPolicyDisablesFeatureWithoutBreakingDiscovery() {
        String[] policies = {
                "\"peer_delivery\":null", "\"peer_delivery\":[]", "\"peer_delivery\":\"prefer_peer\"",
                "\"peer_delivery\":{}", "\"peer_delivery\":{\"mode\":7}", "\"peer_delivery\":{\"mode\":\"prefer_peer\",\"invite_ttl_seconds\":0}",
                "\"peer_delivery\":{\"mode\":\"prefer_peer\",\"invite_ttl_seconds\":1.5}", "\"peer_delivery\":{\"mode\":\"prefer_peer\",\"invite_ttl_seconds\":\"60\"}",
                "\"peer_delivery\":{\"mode\":\"prefer_peer\",\"max_offers_per_identity\":-1}", "\"peer_delivery\":{\"mode\":\"prefer_peer\",\"max_offers_per_identity\":true}",
                "\"peer_delivery\":{\"mode\":\"prefer_peer\",\"invite_ttl_seconds\":9999999999999999999999999}"
        };
        for (String policy : policies) {
            var info = CloudHttpClient.parseInstanceResponse(INSTANCE,
                    response(",\"capabilities\":[\"peer_delivery_v1\"],\"limits\":{\"max_entity_query_count\":17}," + policy));
            assertFalse(info.supportsPeerDelivery(), policy);
            assertNull(info.peerDelivery(), policy);
            assertEquals(17, info.maxEntityQueryCount(), policy);
        }
    }

    @Test void legacyConstructorsDefaultPolicyToNull() {
        assertNull(new CloudInstanceInfo(INSTANCE, 1, 2, 3, 4, 5, 6, 7).peerDelivery());
        assertFalse(new CloudInstanceInfo(INSTANCE, 1, 2, 3, 4, 5, 6, 7, true).supportsPeerDelivery());
        var withCapabilityOnly = new CloudInstanceInfo(INSTANCE, 1, 2, 3, 4, 5, 6, 7, true, null, 64,
                java.util.Set.of("peer_delivery_v1"), 8192, 32);
        assertFalse(withCapabilityOnly.supportsPeerDelivery());
    }
}
