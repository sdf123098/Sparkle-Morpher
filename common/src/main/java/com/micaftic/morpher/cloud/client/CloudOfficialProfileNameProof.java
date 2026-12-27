package com.micaftic.morpher.cloud.client;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import net.minecraft.client.Minecraft;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Public Mojang-signed metadata; no game access token or private key leaves the client. */
final class CloudOfficialProfileNameProof {
    private CloudOfficialProfileNameProof() {
    }

    static CompletableFuture<JsonObject> fetch(UUID profileId) {
        Minecraft client = Minecraft.getInstance();
        return com.micaftic.morpher.core.network.NetworkAccess.cloud(() -> CompletableFuture.supplyAsync(() -> {
            try {
                var service = MinecraftSessionServiceJoiner.sessionService(client);
                GameProfile filled = service.fillProfileProperties(new GameProfile(profileId, null), true);
                Property property = filled == null ? null : filled.getProperties().get("textures").stream().findFirst().orElse(null);
                if (property == null || !property.hasSignature() || property.getValue().length() > 16384
                        || property.getSignature().length() > 2048) {
                    throw new IllegalStateException("sparkle_morpher:profile_proof_unavailable");
                }
                JsonObject proof = new JsonObject();
                proof.addProperty("value", property.getValue());
                proof.addProperty("signature", property.getSignature());
                return proof;
            } catch (ReflectiveOperationException error) {
                throw new CompletionException(error);
            }
        }));
    }
}
