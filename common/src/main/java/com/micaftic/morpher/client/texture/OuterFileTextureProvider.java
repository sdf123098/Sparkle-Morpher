package com.micaftic.morpher.client.texture;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureProvider;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.nio.file.Path;

/** TextureManager owns reload/release dispatch; the model owns its decoded bitmap and image source. */
@SuppressWarnings("removal")
public final class OuterFileTextureProvider implements TextureProvider<OuterFileTextureProvider.Prepared, TextureHandle> {
    private final OuterFileTexture texture;

    public OuterFileTextureProvider(OuterFileTexture texture) {
        this.texture = texture;
    }

    public static final class Prepared implements TextureProvider.IntermediaryResources {
        private OuterFileTexture texture;
        @Override public void close() { texture = null; }
    }

    private Prepared state() {
        Prepared state = new Prepared();
        state.texture = texture;
        return state;
    }

    @Override public Prepared prepareState(ResourceManager resources, Identifier location) {
        return state();
    }
    @Override public Prepared missingState() { return state(); }

    @Override
    public TextureHandle createTexture(Prepared state, Identifier location) {
        OuterFileTexture texture = state.texture;
        if (texture == null || texture.isSourceReleased()) return null;
        RenderSystem.assertOnRenderThread();
        texture.doLoad();
        return texture.isLoaded() ? (TextureHandle) texture : null;
    }

    @Override public void dumpContents(Identifier location, Path directory, TextureHandle handle) {
        // Model textures are private to the mod, not resource pack directories.
    }

    @Override public void releaseTexture(TextureHandle handle) {
        // Preserve model-owned images on resource reload and replacement.
    }
}