package com.micaftic.morpher.cloud.client;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.nio.charset.StandardCharsets;

/** Authenticated Cloud-only player discovery. No Minecraft payload or server handshake. */
public final class CloudPlayerPresenceClient {
    private final CloudHttpClient http;
    public CloudPlayerPresenceClient(CloudHttpClient http) { this.http = Objects.requireNonNull(http); }

    public CompletableFuture<Long> revision(String identityId) {
        return http.getJson("/v1/players/me/appearance?identity_id=" + CloudScopeClient.segment(identityId))
                .thenApply(body -> JsonParser.parseString(body).getAsJsonObject().get("revision").getAsLong());
    }

    public CompletableFuture<Long> publish(String identityId, UUID entityId, long expected, CloudPlayerSelection selection) {
        return publish(identityId, entityId, expected, selection, null);
    }

    public CompletableFuture<Long> publish(String identityId, UUID entityId, long expected, CloudPlayerSelection selection, JsonObject nameProof) {
        return publish(identityId, entityId, expected, selection, nameProof, null);
    }

    public CompletableFuture<Long> publish(String identityId, UUID entityId, long expected, CloudPlayerSelection selection, JsonObject nameProof, CloudPlayerMotion motion) {
        return publish(identityId, entityId, expected, selection, nameProof, motion, null);
    }

    public CompletableFuture<Long> publish(String identityId, UUID entityId, long expected, CloudPlayerSelection selection, JsonObject nameProof, CloudPlayerMotion motion, JsonObject displayState) {
        JsonObject body = new JsonObject();
        body.addProperty("identity_id", CloudScopeClient.segment(identityId));
        body.addProperty("entity_uuid", entityId.toString()); body.addProperty("expected_revision", expected);
        if (nameProof != null) body.add("profile_name_proof", nameProof.deepCopy());
        body.add("motion", selection == null || motion == null ? JsonNull.INSTANCE : motion.toJson());
        if (selection != null && displayState != null) body.add("display_state", displayState.deepCopy());
        if (selection == null) body.add("asset_id", JsonNull.INSTANCE);
        else {
            body.addProperty("asset_id", selection.ref().assetId()); body.addProperty("asset_revision", selection.ref().revision());
            body.addProperty("raw_sha256", selection.ref().rawSha256()); body.addProperty("texture_id", selection.textureId());
        }
        return http.visualJson("PUT", "/v1/players/me/appearance", body.toString(), 64 * 1024)
                .thenApply(result -> JsonParser.parseString(result).getAsJsonObject().get("revision").getAsLong());
    }

    public CompletableFuture<Map<UUID, CloudPlayerSelection>> query(Collection<UUID> ids) {
        if (ids.size() > 64) throw new IllegalArgumentException("Cloud player batches are limited to 64 UUIDs");
        JsonObject body = new JsonObject(); JsonArray uuids = new JsonArray();
        ids.forEach(id -> uuids.add(id.toString())); body.add("entity_uuids", uuids);
        Set<UUID> requested = Set.copyOf(ids);
        return http.visualJson("POST", "/v1/players/appearances/query", body.toString(), 16 * 1024 * 1024).thenApply(response -> {
            Map<UUID, CloudPlayerSelection> result = parse(response);
            if (!requested.containsAll(result.keySet())) throw new IllegalArgumentException("Unrequested Cloud player UUID");
            return result;
        });
    }

    public CompletableFuture<Map<UUID,CloudPlayerDiscoveryEntry>> queryDetailed(Collection<UUID> ids,boolean includeOffline){
        if(ids.size()>64)throw new IllegalArgumentException("Cloud player batches are limited to 64 UUIDs");
        Set<UUID> requested=Set.copyOf(ids);JsonObject body=new JsonObject();JsonArray uuids=new JsonArray();
        requested.forEach(id->uuids.add(id.toString()));body.add("entity_uuids",uuids);body.addProperty("include_offline",includeOffline);
        return http.visualJson("POST","/v1/players/appearances/query",body.toString(),16*1024*1024).thenApply(response->{
            var result=parseDetailed(response);
            if(!requested.equals(result.keySet()))throw new IllegalArgumentException("Cloud discovery UUID set mismatch");return result;
        });
    }

    Map<UUID,CloudPlayerDiscoveryEntry> parseDetailed(String body){
        Map<UUID,CloudPlayerSelection> selections=parse(body);Map<UUID,CloudPlayerDiscoveryEntry> result=new HashMap<>();
        for(var element:JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("entries")){
            JsonObject row=element.getAsJsonObject();UUID id=UUID.fromString(row.get("entity_uuid").getAsString());
            String publisher=optional(row,"publisher_id"),kind=optional(row,"identity_kind"),status=optional(row,"discovery_status");
            if(publisher==null&&selections.get(id)!=null)publisher="legacy:"+id;
            result.put(id,new CloudPlayerDiscoveryEntry(id,row.has("revision")?row.get("revision").getAsLong():0,selections.get(id),publisher,kind,status==null?(selections.get(id)==null?CloudPlayerDiscoveryEntry.Status.NONE:CloudPlayerDiscoveryEntry.Status.ACTIVE):CloudPlayerDiscoveryEntry.Status.valueOf(status),parsePeerOffer(row)));
        }
        return Collections.unmodifiableMap(result);
    }

    /** Optional signal attached by a peer-delivery-enabled server. Malformed offers never break appearance discovery. */
    static com.micaftic.morpher.peer.PeerDeliveryOffer parsePeerOffer(JsonObject row) {
        try {
            JsonElement raw = row.get("peer_offer");
            if (raw == null || raw.isJsonNull() || !raw.isJsonObject()) return null;
            JsonObject value = raw.getAsJsonObject();
            JsonElement version = value.get("version");
            if (version == null || !version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber()) return null;
            java.math.BigDecimal versionNumber = version.getAsBigDecimal();
            if (versionNumber.stripTrailingZeros().scale() > 0) return null;
            int parsedVersion = versionNumber.intValueExact();
            JsonElement invitation = value.get("invitation");
            if (invitation == null || !invitation.isJsonPrimitive() || !invitation.getAsJsonPrimitive().isString()) return null;
            String encoded = invitation.getAsString();
            if (encoded.isEmpty() || encoded.length() > com.micaftic.morpher.peer.PeerLimits.INVITE_BYTES) return null;
            JsonElement expiry = value.get("expires_at_unix_ms");
            if (expiry == null || !expiry.isJsonPrimitive() || !expiry.getAsJsonPrimitive().isNumber()) return null;
            long expiresAt = expiry.getAsBigDecimal().longValueExact();
            if (expiresAt <= 0) return null;
            JsonElement rawCapabilities = value.get("capabilities");
            if (rawCapabilities == null || !rawCapabilities.isJsonArray() || rawCapabilities.getAsJsonArray().size() > 32) return null;
            Set<String> capabilities = new HashSet<>();
            for (JsonElement capability : rawCapabilities.getAsJsonArray()) {
                if (!capability.isJsonPrimitive() || !capability.getAsJsonPrimitive().isString() || capability.getAsString().length() > 128) return null;
                capabilities.add(capability.getAsString());
            }
            return new com.micaftic.morpher.peer.PeerDeliveryOffer(parsedVersion, encoded, expiresAt, capabilities);
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    /** Registers or renews the publisher's existing invitation. Only the acknowledgement is returned. */
    public CompletableFuture<com.micaftic.morpher.peer.PeerDeliveryReceipt> putPeerOffer(String identityId, UUID entityUuid, String invitation, JsonObject profileNameProof) {
        String identity = CloudScopeClient.segment(identityId);
        Objects.requireNonNull(entityUuid, "entityUuid");
        if (invitation == null || invitation.length() > com.micaftic.morpher.peer.PeerLimits.INVITE_BYTES || !invitation.startsWith("spm-peer:"))
            throw new IllegalArgumentException("Invalid peer invitation");
        com.micaftic.morpher.peer.PeerInvitation.decode(invitation);
        JsonObject body = new JsonObject();
        body.addProperty("identity_id", identity);
        body.addProperty("entity_uuid", entityUuid.toString());
        body.addProperty("invitation", invitation);
        if (profileNameProof != null) body.add("profile_name_proof", profileNameProof.deepCopy());
        return http.visualJson("PUT", "/v1/players/me/peer-offer", body.toString(), 16 * 1024).thenApply(CloudPlayerPresenceClient::parsePeerOfferReceipt);
    }

    /** Withdraws an offer bound to this identity and entity; safe to repeat and allowed while the server mode is off. */
    public CompletableFuture<Void> withdrawPeerOffer(String identityId, UUID entityUuid) {
        String identity = CloudScopeClient.segment(identityId);
        Objects.requireNonNull(entityUuid, "entityUuid");
        JsonObject body = new JsonObject();
        body.addProperty("identity_id", identity);
        body.addProperty("entity_uuid", entityUuid.toString());
        return http.visualJson("DELETE", "/v1/players/me/peer-offer", body.toString(), 16 * 1024).thenApply(ignored -> null);
    }

    static com.micaftic.morpher.peer.PeerDeliveryReceipt parsePeerOfferReceipt(String body) {
        try {
            JsonElement raw = JsonParser.parseString(body).getAsJsonObject().get("peer_offer");
            if (raw == null || !raw.isJsonObject()) throw new IllegalArgumentException("Missing peer_offer receipt");
            JsonObject value = raw.getAsJsonObject();
            JsonElement version = value.get("version");
            JsonElement expiry = value.get("expires_at_unix_ms");
            JsonElement capabilities = value.get("capabilities");
            if (version == null || expiry == null || capabilities == null || !version.isJsonPrimitive() || !expiry.isJsonPrimitive()
                    || !version.getAsJsonPrimitive().isNumber() || !expiry.getAsJsonPrimitive().isNumber() || !capabilities.isJsonArray())
                throw new IllegalArgumentException("Malformed peer_offer receipt");
            java.math.BigDecimal versionNumber = version.getAsBigDecimal();
            if (versionNumber.stripTrailingZeros().scale() > 0) throw new IllegalArgumentException("Malformed peer_offer receipt");
            long expiresAt = expiry.getAsBigDecimal().longValueExact();
            Set<String> names = new HashSet<>();
            if (capabilities.getAsJsonArray().size() > 32) throw new IllegalArgumentException("Malformed peer_offer receipt");
            for (JsonElement capability : capabilities.getAsJsonArray()) {
                if (!capability.isJsonPrimitive() || !capability.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Malformed peer_offer receipt");
                names.add(capability.getAsString());
            }
            var receipt = new com.micaftic.morpher.peer.PeerDeliveryReceipt(versionNumber.intValueExact(), expiresAt, names);
            if (!receipt.supported() || receipt.expiresAtUnixMs() <= 0) throw new IllegalArgumentException("Unsupported peer_offer receipt");
            return receipt;
        } catch (IllegalArgumentException invalid) {
            throw invalid;
        } catch (RuntimeException malformed) {
            throw new IllegalArgumentException("Malformed peer_offer receipt");
        }
    }
    private static String optional(JsonObject row,String name){return row.has(name)&&!row.get(name).isJsonNull()?row.get(name).getAsString():null;}

    Map<UUID, CloudPlayerSelection> parse(String body) {
        Map<UUID, CloudPlayerSelection> result = new HashMap<>();
        String instance = http.instance().instanceId();
        String origin = CloudAssetCache.sha256(http.instance().origin().toString().getBytes(StandardCharsets.UTF_8));
        JsonArray entries = JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("entries");
        if (entries.size() > 64) throw new IllegalArgumentException("Cloud player response exceeds batch limit");
        for (JsonElement element : entries) {
            JsonObject row = element.getAsJsonObject(); UUID id = UUID.fromString(row.get("entity_uuid").getAsString());
            CloudPlayerSelection selection = null;
            if (!row.get("selection").isJsonNull()) {
                JsonObject value = row.getAsJsonObject("selection");
                selection = new CloudPlayerSelection(instance, origin, new CloudAssetRef(value.get("asset_id").getAsString(),
                        value.get("asset_revision").getAsLong(), value.get("raw_sha256").getAsString()),
                        value.get("format").getAsString(), value.get("texture_id").getAsString(),
                        CloudPlayerMotion.fromJson(value.get("motion")), row.has("revision") ? row.get("revision").getAsLong() : 0,
                        CloudPlayerDisplayState.fromJson(value.get("display_state")));
            }
            if (result.containsKey(id)) throw new IllegalArgumentException("Duplicate Cloud player UUID");
            result.put(id, selection);
        }
        return Collections.unmodifiableMap(result);
    }
}
