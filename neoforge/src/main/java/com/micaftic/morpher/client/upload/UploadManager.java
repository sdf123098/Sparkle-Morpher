package com.micaftic.morpher.client.upload;

import com.micaftic.morpher.ResourceCleanupHelper;
import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.compat.ClientRenderCompatibilityRegistry;
import net.minecraft.client.renderer.texture.TextureHandle;
import com.micaftic.morpher.client.texture.OuterFileTexture;
import com.micaftic.morpher.client.texture.ITextureMap;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.google.common.collect.Queues;
import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.Pair;
import it.unimi.dsi.fastutil.objects.ReferenceIntMutablePair;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.apache.commons.lang3.time.StopWatch;

import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class UploadManager {

    private static final int UPLOAD_TIME_LIMIT_MS = 20;

    private static long textureCounter = 0;

    private static final AtomicLong locationGeneration = new AtomicLong();

    /** Prevents delayed cleanup of an old texture instance from releasing its replacement. */
    private static final ConcurrentHashMap<Identifier, Long> activeLocationGenerations = new ConcurrentHashMap<>();

    private static final IdentityHashMap<OuterFileTexture, WeakReference<TextureLocatable>> textureCache = new IdentityHashMap<>();

    private static final Queue<Pair<TextureLocatable, OuterFileTexture>> pendingUploads = new ArrayDeque<>();

    private static final ConcurrentHashMap<OuterFileTexture, ReferenceIntMutablePair<Identifier>> expiredTextures = new ConcurrentHashMap<>();

    private static final Queue<Identifier> pendingReleases = Queues.newArrayDeque();

    public static IResourceLocatable getOrCreateLocatable(OuterFileTexture texture, boolean register) {
        return getOrCreateLocatableWithSize(texture, register, 200);
    }

    public static IResourceLocatable getOrCreateLocatableWithSize(OuterFileTexture texture, boolean register, int sizeHint) {
        RenderSystem.assertOnRenderThread();
        WeakReference<TextureLocatable> weakReference = textureCache.get(texture);
        if (weakReference != null) {
            TextureLocatable locatable = weakReference.get();
            if (locatable != null) {
                if (register && !locatable.registered) {
                    registerTexture(texture, locatable);
                }
                return locatable;
            }
            textureCache.remove(texture);
        }
        ReferenceIntMutablePair<Identifier> removed = expiredTextures.remove(texture);
        TextureLocatable locatable;
        if (removed != null) {
            locatable = new TextureLocatable(removed.first(), sizeHint, null);
        } else {
            locatable = new TextureLocatable(texture, sizeHint);
        }
        if (texture instanceof ITextureMap) {
            for (OuterFileTexture suffixTexture : ((ITextureMap) texture).getSuffixTextures().values()) {
                if (locatable.suffixTextures == null)
                    locatable.suffixTextures = new ArrayList<>(2);

                locatable.suffixTextures.add(getOrCreateLocatableWithSize(suffixTexture, register, sizeHint));
            }
        }
        textureCache.put(texture, new WeakReference<>(locatable));
        if (register) {
            registerTexture(texture, locatable);
        } else {
            pendingUploads.add(Pair.of(locatable, texture));
        }
        return locatable;
    }

    public static void removeTexture(OuterFileTexture abstractTexture) {
        RenderSystem.assertOnRenderThread();
        textureCache.remove(abstractTexture);
    }

    /** Notifies optional render integrations after GPU-cache trimming recreates a texture view. */
    public static void onTextureUploaded(OuterFileTexture texture) {
        RenderSystem.assertOnRenderThread();
        WeakReference<TextureLocatable> reference = textureCache.get(texture);
        TextureLocatable locatable = reference == null ? null : reference.get();
        if (locatable != null && locatable.registered) {
            ClientRenderCompatibilityRegistry.onTextureUploaded(locatable.textureIdentifier, texture);
        }
    }

    public static void processPendingUploads() {
        RenderSystem.assertOnRenderThread();
        // Fast idle path: most ticks have no queued GPU texture work.
        if (pendingUploads.isEmpty() && pendingReleases.isEmpty() && expiredTextures.isEmpty()) {
            return;
        }
        if (!expiredTextures.isEmpty()) {
            Iterator<Map.Entry<OuterFileTexture, ReferenceIntMutablePair<Identifier>>> it = expiredTextures.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<OuterFileTexture, ReferenceIntMutablePair<Identifier>> next = it.next();
                int iSecondInt = next.getValue().secondInt();
                if (iSecondInt <= 0) {
                    pendingReleases.add(next.getValue().first());
                    it.remove();
                } else {
                    next.getValue().second(iSecondInt - 1);
                }
            }
        }
        long deadlineNanos = System.nanoTime() + UPLOAD_TIME_LIMIT_MS * 1_000_000L;
        do {
            Pair<TextureLocatable, OuterFileTexture> pairPoll = pendingUploads.poll();
            if (pairPoll != null) {
                registerTexture(pairPoll.right(), pairPoll.left());
            } else {
                TextureManager textureManager = Minecraft.getInstance().getTextureManager();
                do {
                    Identifier resourceLocationPoll = pendingReleases.poll();
                    if (resourceLocationPoll != null) {
                        if (!activeLocationGenerations.containsKey(resourceLocationPoll)) {
                            if (!reviveSharedLocation(resourceLocationPoll)) {
                                ClientRenderCompatibilityRegistry.onTextureInactive(resourceLocationPoll);
                                textureManager.release(resourceLocationPoll);
                            }
                        }
                    } else {
                        return;
                    }
                } while (System.nanoTime() < deadlineNanos);
                return;
            }
        } while (System.nanoTime() < deadlineNanos);
    }

    /**
     * A content-hashed PBR location can be shared by multiple cached model assemblies. If the
     * TextureManager owner is collected first, hand the location to another live claimant instead
     * of releasing a texture that its model still renders with.
     */
    private static boolean reviveSharedLocation(Identifier textureIdentifier) {
        Iterator<Map.Entry<OuterFileTexture, WeakReference<TextureLocatable>>> iterator =
                textureCache.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<OuterFileTexture, WeakReference<TextureLocatable>> entry = iterator.next();
            TextureLocatable claimant = entry.getValue().get();
            if (claimant == null) {
                iterator.remove();
                continue;
            }
            if (claimant.registered && claimant.textureIdentifier.equals(textureIdentifier)) {
                claimant.registered = false;
                registerTexture(entry.getKey(), claimant);
                return true;
            }
        }
        return false;
    }

    private static void registerTexture(OuterFileTexture texture, TextureLocatable locatable) {
        if (!locatable.registered) {
            if (texture instanceof OuterFileTexture peer && peer.isPeerTexture()
                    && !com.micaftic.morpher.client.peer.PeerRenderFrames.executing(peer)) {
                com.micaftic.morpher.client.peer.PeerRenderFrames.schedule(peer, () -> registerTexture(texture, locatable));
                return;
            }
            if (texture instanceof OuterFileTexture outerFileTexture) {
                outerFileTexture.doLoad();
                if (outerFileTexture.isPeerTexture() && !outerFileTexture.isPeerUploaded())
                    throw new IllegalStateException("Peer texture upload did not complete");
            }
            long generation = locationGeneration.incrementAndGet();
            activeLocationGenerations.put(locatable.textureIdentifier, generation);
            TextureManager textureManager = Minecraft.getInstance().getTextureManager();
            TextureHandle previous = textureManager.getTexture(locatable.textureIdentifier);
            if (texture instanceof OuterFileTexture outer) {
                textureManager.registerProvider(locatable.textureIdentifier, new com.micaftic.morpher.client.texture.OuterFileTextureProvider(outer));
                if (!outer.isLoaded()) outer.doLoad();
                if (outer.isPeerTexture() && !outer.isPeerUploaded()) throw new IllegalStateException("Peer texture upload did not complete");
                if (previous instanceof OuterFileTexture && previous != outer) {
                    textureManager.release(locatable.textureIdentifier);
                    textureManager.registerProvider(locatable.textureIdentifier, new com.micaftic.morpher.client.texture.OuterFileTextureProvider(outer));
                }
            }
            if (texture instanceof OuterFileTexture outerFileTexture) {
                ClientRenderCompatibilityRegistry.onTextureRegistered(locatable.textureIdentifier,
                        outerFileTexture, previous instanceof OuterFileTexture && previous != texture);
            }
            ResourceCleanupHelper.registerBiCleanup(locatable, locatable.textureIdentifier, locatable.resolution, (textureId, num) -> {
                if (activeLocationGenerations.remove(textureId, generation)) {
                    expiredTextures.put(texture, ReferenceIntMutablePair.of(textureId, num));
                }
            });
            locatable.markRegistered();
        }
    }

    private static class TextureLocatable implements IResourceLocatable {

        private final Identifier textureIdentifier;

        private final int resolution;

        private List<IResourceLocatable> suffixTextures;

        private volatile boolean registered;

        public TextureLocatable(Identifier textureIdentifier, int resolution) {
            this.textureIdentifier = textureIdentifier;
            this.resolution = resolution;
        }

        TextureLocatable(OuterFileTexture texture, int resolution) { this(resolveIdentifier(texture), resolution, texture); }
    private TextureLocatable(Identifier id, int resolution, OuterFileTexture ignored) { this.textureIdentifier = id; this.resolution = resolution; this.registered = false; }
    private static Identifier resolveIdentifier(OuterFileTexture texture) {
            Identifier pbrLocation = ClientRenderCompatibilityRegistry.resolveTextureLocation(texture);
            return pbrLocation != null ? pbrLocation
                    : com.micaftic.morpher.core.api.resource.ResourceApi.nativeId(YesSteveModel.MOD_ID, "textures/" + ++textureCounter);
        }

        @Override
        public Optional<Identifier> getResourceLocation() {
            return this.registered ? Optional.of(this.textureIdentifier) : Optional.empty();
        }

        @Override
        public Identifier getResourceLocationOrNull() {
            return this.registered ? this.textureIdentifier : null;
        }

        public void markRegistered() {
            this.registered = true;
        }
    }
}
