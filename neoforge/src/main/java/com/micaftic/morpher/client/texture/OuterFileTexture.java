package com.micaftic.morpher.client.texture;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.util.ModelMemoryProfiler;
import com.micaftic.morpher.util.ResourceLifecycleStats;
import com.micaftic.morpher.client.upload.UploadManager;
import com.micaftic.morpher.core.compat.oculus.ShadersTextureType;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMaps;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jetbrains.annotations.NotNull;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Map;
import java.util.Objects;

public class OuterFileTexture implements TextureHandle, ITextureMap {
    private final byte[] data;
    private final String modelId;

    private Map<ShadersTextureType, OuterFileTexture> suffixTextures = Reference2ReferenceMaps.emptyMap();

    private final boolean peerTexture;
    private boolean uploaded;
    private boolean closed;
    private GpuTexture texture;
    private GpuTextureView textureView;
    private com.mojang.renderpearl.api.textures.GpuSampler sampler;

    public OuterFileTexture(byte[] data) {
        this(data, null);
    }

    public OuterFileTexture(byte[] data, String modelId) {
        this.data = Objects.requireNonNull(data, "Texture source data must not be null");
        if (data.length == 0) {
            throw new IllegalArgumentException("Texture source data must not be empty");
        }
        this.modelId = modelId;
        // 「这个贴图是不是对等网来源」只有一处判定：AnimationDecodeLimitsPolicy 的同一个 Origin。
        // 以前这里自己写 modelId.startsWith("peer:")，与动画解码上限各判一次，容易漂移。
        this.peerTexture = com.micaftic.morpher.peer.PeerDecodeScope.active()
                || com.micaftic.morpher.client.core.AnimationDecodeLimitsPolicy.peerScope(modelId);
    }

    public void load(@NotNull ResourceManager resourceManager) {
        doLoad();
    }

    public void doLoad() {

        RenderSystem.assertOnRenderThread();
        if (this.uploaded && this.textureView != null) {
            return;
        }
        NativeImage image = null;
        byte[] textureData = this.data;
        try {
            ModelMemoryProfiler.logBytes("texture-decode-start", null, textureData);
            image = NativeImage.read(new ByteArrayInputStream(textureData));
        } catch (IOException e) {
            if (peerTexture) throw new IllegalStateException("Peer texture decode failed", e);
            YesSteveModel.LOGGER.warn("Failed to decode YSM texture, using fallback texture", e);
            image = createFallbackImage();
        }
        uploadTexture(image);
        UploadManager.onTextureUploaded(this);
    }

    public void loadPeerIfNeeded() {
        if (!isLoaded() && !isSourceReleased() && RenderSystem.isOnRenderThread()) doLoad();
    }

    public boolean isLoaded() {
        return this.uploaded && this.textureView != null;
    }

    @Override
    public GpuTextureView textureView() {
        if (!isLoaded() && RenderSystem.isOnRenderThread()) {
            doLoad();
        }
        if (peerTexture && !isLoaded()) return null;
        return this.textureView;
    }

    @Override
    public com.mojang.renderpearl.api.textures.GpuSampler sampler() {
        return this.sampler;
    }

    /** Decode/load compatibility entry for existing integrations. */
    public void uploadImage(NativeImage image) { intakeImage(image); }

    /** TextureManager calls this through the provider; ownership stays with the model. */
    public void uploadTexture(NativeImage image) { intakeImage(image); }

    private void intakeImage(NativeImage image) {
        try (image) {
            int width = Math.max(1, image.getWidth());
            int height = Math.max(1, image.getHeight());
            long sourceBytes = this.data.length;
            closeResources();
            var device = RenderSystem.getDevice();
            this.texture = device.createTexture(
                    () -> "YSM outer texture",
                    GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
                    GpuFormat.RGBA8_UNORM,
                    width,
                    height,
                    1,
                    1);
            this.sampler = RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST);
            this.textureView = device.createTextureView(this.texture);
            image.writeToGpuTexture(device.createCommandEncoder(), this.texture);
            this.uploaded = true;
            this.closed = false;
            ResourceLifecycleStats.onTextureUploaded(modelId, width, height, sourceBytes);
            ModelMemoryProfiler.log("texture-uploaded", null);
        }
    }

    private static NativeImage createFallbackImage() {
        NativeImage image = new NativeImage(1, 1, false);
        image.setPixel(0, 0, 0xFFFF00FF);
        return image;
    }

    public void setSuffixTextures(Map<ShadersTextureType, OuterFileTexture> map) {
        this.suffixTextures = Reference2ReferenceMaps.unmodifiable(new Reference2ReferenceOpenHashMap<>(map));
    }

    public Map<ShadersTextureType, OuterFileTexture> getSuffixTextures() {
        return this.suffixTextures;
    }

    public boolean isPeerTexture() { return peerTexture; }
    public boolean isPeerUploaded() { return uploaded; }
    public String peerModelId() { return modelId; }
    public boolean isSourceReleased() { return closed; }
    public long peerUploadBytes() {
        if (data.length >= 24 && data[0] == (byte) 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            int w = java.nio.ByteBuffer.wrap(data, 16, 8).getInt();
            int h = java.nio.ByteBuffer.wrap(data, 20, 4).getInt();
            if (w > 0 && w <= 4096 && h > 0 && h <= 4096) return Math.max(data.length, (long) w * h * 4);
        }
        return Math.max(data.length, 64L * 1024 * 1024);
    }

    /** Original PNG data exposed to optional runtime material integrations. */
    public byte[] getResourceData() {
        return this.data;
    }

    public void close() {
        releaseGpuBinding();
    }

    public void closeAndReleaseSource() {
        if (closed) {
            return;
        }
        closed = true;
        com.micaftic.morpher.peer.PeerFrameWork.PEER.cancel(this);
        releaseGpuBinding();
        for (OuterFileTexture texture : this.suffixTextures.values()) {
            if (texture != null) {
                texture.closeAndReleaseSource();
            }
        }
        this.suffixTextures = Reference2ReferenceMaps.emptyMap();
        long retainedBytes = this.data.length;
        if (retainedBytes > 0L) {
            ResourceLifecycleStats.onTextureSourceBytesReleased(modelId, retainedBytes);
        }
    }

    private void releaseGpuBinding() {
        for (OuterFileTexture texture : this.suffixTextures.values()) {
            if (texture != null) {
                texture.releaseGpuBinding();
            }
        }
        boolean hadGpuBinding = this.uploaded || this.texture != null || this.textureView != null || this.sampler != null;
        closeResources();
        this.uploaded = false;
        if (hadGpuBinding) {
            ResourceLifecycleStats.onTextureClosed(modelId);
        }
    }

    private void closeResources() {
        if (this.texture != null) this.texture.close();
        this.texture = null;
        this.textureView = null;
        this.sampler = null;
    }
}
