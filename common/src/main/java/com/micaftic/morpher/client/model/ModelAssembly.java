package com.micaftic.morpher.client.model;

import com.micaftic.morpher.audio.AudioStreamCache;
import com.micaftic.morpher.audio.AudioTrackData;
import com.micaftic.morpher.client.texture.OuterFileTexture;
import com.micaftic.morpher.client.upload.UploadManager;
import com.micaftic.morpher.resource.models.Metadata;
import com.micaftic.morpher.resource.gltf.GltfModel;
import com.micaftic.morpher.client.gui.metadata.ModelDisplayAssets;
import com.micaftic.morpher.model.format.ModelMetadata;
import com.micaftic.morpher.client.gui.ModelMetadataPresenter;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Map;
import it.unimi.dsi.fastutil.objects.Object2ReferenceOpenHashMap;

public class ModelAssembly {

    private volatile PlayerModelBundle animationBundle;

    private volatile Map<Identifier, ProjectileModelBundle> projectileModels;

    private volatile Map<Identifier, VehicleModelBundle> vehicleModels;

    private volatile ModelResourceBundle expressionCache;

    private final ModelMetadata modelData;

    private final ModelDisplayAssets textureRegistry;

    private volatile List<OuterFileTexture> textures;
    private volatile List<String> textureNames;

    private volatile GltfModel gltfModel;
    private volatile com.micaftic.morpher.resource.gltf.GltfSceneEvaluator gltfEvaluator;
    private volatile boolean gltfBackend;
    private volatile ModelPresentationCapabilities presentationCapabilities;
    private com.micaftic.morpher.peer.PeerResidentReservation peerReservation;
    public synchronized void ownPeerReservation(com.micaftic.morpher.peer.PeerResidentReservation reservation){if(peerReservation!=null)throw new IllegalStateException("Assembly already has a Peer reservation");peerReservation=reservation;if(expressionCache!=null)for(var track:expressionCache.getSoundEffects().values())if(track!=null)track.ownPeerReservation(reservation);}

    public ModelAssembly(PlayerModelBundle animationBundle, Map<Identifier, ProjectileModelBundle> projectileModels, Map<Identifier, VehicleModelBundle> vehicleModels, ModelResourceBundle expressionCache, ModelMetadata modelData, ModelDisplayAssets textureRegistry, List<OuterFileTexture> list) {
        this.animationBundle = animationBundle;
        this.projectileModels = projectileModels;
        this.vehicleModels = vehicleModels;
        this.expressionCache = expressionCache;
        this.modelData = modelData;
        this.textureRegistry = textureRegistry;
        this.textures = list;
        this.gltfModel = null;
        this.textureNames = legacyTextureNames(animationBundle);
        refreshPresentationCapabilities();
    }

    /** Creates a runtime assembly for the independent glTF path. */
    public static ModelAssembly forGltf(GltfModel model, List<OuterFileTexture> imageTextures) {
        if (model == null) throw new IllegalArgumentException("glTF model must not be null");
        ModelResourceBundle resources = new ModelResourceBundle(
                Map.of(), new Object2ReferenceOpenHashMap<>(), new Object2ReferenceOpenHashMap<>(), Map.of());
        ModelAssembly assembly = new ModelAssembly(null, Map.of(), Map.of(), resources, null,
                new ModelDisplayAssets(null, false, new java.util.LinkedHashMap<>(), new java.util.HashMap<>()), imageTextures);
        assembly.gltfBackend = true;
        assembly.gltfModel = model;
        assembly.textureNames = gltfTextureNames(model);
        assembly.refreshPresentationCapabilities();
        return assembly;
    }

    private static List<String> legacyTextureNames(PlayerModelBundle bundle) {
        return bundle == null || bundle.getTextures() == null
                ? List.of()
                : List.copyOf(bundle.getTextures().keySet());
    }

    private static List<String> gltfTextureNames(GltfModel model) {
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        for (int i = 0; i < model.images().size(); i++) {
            String name = model.images().get(i).name();
            names.add(name == null || name.isBlank() ? "image" + i : name);
        }
        return List.copyOf(names);
    }

    public PlayerModelBundle getAnimationBundle() {
        return this.animationBundle;
    }

    /**
     * Bone names this pack reads through {@code ysm.bone_pivot_abs('<bone>')}.
     *
     * <p>Harvesting walks <b>every keyframe of every clip</b> plus every controller condition, so it is a
     * property of the <em>model</em>, not of the entity. It used to run inside
     * {@code HostAnimatable.initAnimationControllers}, i.e. once per animatable bind, on the render
     * thread: joining a server that hand you several packs meant several of those scans inside a couple
     * of frames and the client sat at ~1 fps until they finished (field log 2026-12-08: 305 watchdog
     * dumps, 57 of them with this scan as the innermost frame). Computed once per bundle here and
     * reused by every entity that binds the same model.</p>
     */
    public java.util.Set<String> getTrackedLocatorBones() {
        PlayerModelBundle bundle = this.animationBundle;
        if (bundle == null) {
            return java.util.Set.of();
        }
        TrackedLocatorCache cached = this.trackedLocators;
        if (cached != null && cached.bundle() == bundle) {
            return cached.names();
        }
        synchronized (this) {
            cached = this.trackedLocators;
            if (cached != null && cached.bundle() == bundle) {
                return cached.names();
            }
            java.util.Set<String> names = contentCacheGet(locatorCacheKey());
            if (names == null) {
                names = com.micaftic.morpher.client.core.TrackedLocatorBones.collect(
                        bundle.getMainAnimations().values(), bundle.getAnimationEntries().values());
                names = names.isEmpty() ? java.util.Set.of() : java.util.Set.copyOf(names);
                contentCachePut(locatorCacheKey(), names);
            }
            this.trackedLocators = new TrackedLocatorCache(bundle, names);
            return names;
        }
    }

    /**
     * Content key for the cross-assembly analysis caches.
     *
     * <p>Servers that re-send model state (or the lazy CPU cache evicting a pack) hand the client a
     * <em>new</em> {@link ModelAssembly} for a pack it has already analysed — the field log of
     * 2026-12-08 shows {@code model=火花} re-installed five times in four minutes. Keying by the pack
     * hash makes those re-binds free instead of re-walking every keyframe again.</p>
     */
    private Integer locatorCacheKey() {
        ModelMetadata data = this.modelData;
        if (data == null) {
            return null;
        }
        int hashId = data.getHashId();
        return hashId == 0 ? null : hashId;
    }

    private static final int CONTENT_CACHE_LIMIT = 128;
    private static final java.util.Map<Integer, java.util.Set<String>> TRACKED_LOCATOR_CACHE =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<Integer, java.util.Set<String>> eldest) {
                    return size() > CONTENT_CACHE_LIMIT;
                }
            });

    private static java.util.Set<String> contentCacheGet(Integer key) {
        return key == null ? null : TRACKED_LOCATOR_CACHE.get(key);
    }

    private static void contentCachePut(Integer key, java.util.Set<String> names) {
        if (key != null) {
            TRACKED_LOCATOR_CACHE.put(key, names);
        }
    }

    /** Cached {@code ysm.bone_pivot_abs} literals together with the bundle they were harvested from. */
    private record TrackedLocatorCache(PlayerModelBundle bundle, java.util.Set<String> names) { }

    private volatile TrackedLocatorCache trackedLocators;

    public java.util.List<OuterFileTexture> getTextures() {
        return this.textures;
    }

    /** Returns stable texture labels for both legacy YSM and glTF assemblies. */
    public List<String> getTextureNames() {
        return textureNames;
    }

    public ModelResourceBundle getExpressionCache() {
        return this.expressionCache;
    }

    public Map<Identifier, ProjectileModelBundle> getProjectileModels() {
        return this.projectileModels;
    }

    public Map<Identifier, VehicleModelBundle> getVehicleModels() {
        return this.vehicleModels;
    }

    public GltfModel getGltfModel() {
        return this.gltfModel;
    }

    public com.micaftic.morpher.resource.gltf.GltfSceneEvaluator getOrCreateGltfEvaluator() {
        GltfModel model = this.gltfModel;
        if (model == null) return null;
        com.micaftic.morpher.resource.gltf.GltfSceneEvaluator existing = this.gltfEvaluator;
        if (existing != null && existing.model() == model) {
            return existing;
        }
        com.micaftic.morpher.resource.gltf.GltfSceneEvaluator created =
                new com.micaftic.morpher.resource.gltf.GltfSceneEvaluator(model);
        this.gltfEvaluator = created;
        return created;
    }

    public boolean isGltf() {
        return this.gltfModel != null;
    }

    /** Resolves a glTF material texture index to the corresponding image texture. */
    public OuterFileTexture getGltfTexture(int textureIndex) {
        if (gltfModel == null || textureIndex < 0 || textureIndex >= gltfModel.textures().size()) return null;
        int imageIndex = gltfModel.textures().get(textureIndex).imageIndex();
        return imageIndex >= 0 && imageIndex < textures.size() ? textures.get(imageIndex) : null;
    }

    public ModelMetadata getModelData() {
        return this.modelData;
    }

    public OuterFileTexture getGuiForeground() {
        return textureRegistry.getGuiForeground();
    }
    public OuterFileTexture getGuiBackground() {
        return textureRegistry.getGuiBackground();
    }
    public ModelDisplayAssets getTextureRegistry() {
        return this.textureRegistry;
    }

    public boolean isRuntimeResident() {
        return (animationBundle != null || gltfModel != null) && expressionCache != null;
    }

    /** Returns stable presentation capabilities, including after runtime payload release. */
    public ModelPresentationCapabilities getPresentationCapabilities() {
        return presentationCapabilities;
    }

    private void refreshPresentationCapabilities() {
        boolean resident = isRuntimeResident();
        boolean hasLegacyRuntime = resident && !gltfBackend && animationBundle != null;
        boolean hasTextureSelection = hasLegacyRuntime && !textureNames.isEmpty();
        presentationCapabilities = new ModelPresentationCapabilities(
                resident,
                modelData != null,
                !textureNames.isEmpty(),
                hasTextureSelection,
                hasLegacyRuntime,
                hasLegacyRuntime,
                hasLegacyRuntime,
                hasLegacyRuntime,
                hasLegacyRuntime);
    }

    public synchronized void unloadRuntime() {
        if (this.gltfModel != null) {
            this.gltfModel.closeCoreBridge();
        }
        animationBundle = null;
        projectileModels = null;
        vehicleModels = null;
        expressionCache = null;
        textures = List.of();
        gltfModel = null;
        gltfEvaluator = null;
        textureRegistry.clearTextureReferences();
        refreshPresentationCapabilities();
        if(peerReservation!=null){peerReservation.close();peerReservation=null;}
    }

    // ==================== R10.4 资源统一 ownership ====================
    // 释放逻辑从 ClientModelManager 收拢到装配自身：装配 owns 纹理 / audio provider /
    // GPU+原生 mesh / expression runtime，销毁走确定性 close()，GC Cleaner 仅是兜底。

    /** 释放本装配持有的全部纹理（UploadManager 注销 + close）。需渲染线程。 */
    public void releaseTextures() {
        for (OuterFileTexture tex : textures) {
            if (tex == null) {
                continue;
            }
            UploadManager.removeTexture(tex);
            if (tex instanceof OuterFileTexture outerFileTexture) {
                outerFileTexture.closeAndReleaseSource();
            }
        }
    }

    /** 释放本装配的 audio provider（AudioStreamCache 立即清空，随装配消亡）。 */
    public void releaseAudioProvider() {
        AudioStreamCache.clearForModel(this);
    }

    /** 释放本装配的 GPU mesh（保留 native 缓存，供 {@link #releaseGpuOnly} 之外的重渲染）。需渲染线程。 */
    public void releaseGpuMeshes() {
        if (projectileModels != null) {
            for (ProjectileModelBundle bundle : projectileModels.values()) {
                if (bundle.getModel() != null) {
                    bundle.getModel().freeGpuCache();
                }
            }
        }
        if (vehicleModels != null) {
            for (VehicleModelBundle bundle : vehicleModels.values()) {
                if (bundle.getModel() != null) {
                    bundle.getModel().freeGpuCache();
                }
            }
        }
        if (animationBundle != null) {
            if (animationBundle.getMainModel() != null) {
                animationBundle.getMainModel().freeGpuCache();
            }
            if (animationBundle.getArmModel() != null) {
                animationBundle.getArmModel().freeGpuCache();
            }
        }
        if (gltfModel != null) {
            com.micaftic.morpher.core.gpu.Blaze3DGltfRenderPath.disposeModel(gltfModel);
        }
    }

    /**
     * R10.4：释放本装配的 GPU + native mesh（main/arm/projectile/vehicle）。需渲染线程。
     * 完整释放（close）使用本方法；仅 GPU 修剪用 {@link #releaseGpuMeshes()}。
     */
    public void releaseGpuOnly() {
        if (projectileModels != null) {
            for (ProjectileModelBundle bundle : projectileModels.values()) {
                if (bundle.getModel() != null) {
                    bundle.getModel().freeNativeCache();
                }
            }
        }
        if (vehicleModels != null) {
            for (VehicleModelBundle bundle : vehicleModels.values()) {
                if (bundle.getModel() != null) {
                    bundle.getModel().freeNativeCache();
                }
            }
        }
        if (animationBundle != null) {
            if (animationBundle.getMainModel() != null) {
                animationBundle.getMainModel().freeNativeCache();
            }
            if (animationBundle.getArmModel() != null) {
                animationBundle.getArmModel().freeNativeCache();
            }
        }
    }

    /** 释放 CPU runtime（表达式缓存 + 声音数据 + bundle 引用清空）。不碰 GL。 */
    public void releaseRuntime() {
        if (expressionCache != null) {
            for (AudioTrackData trackData : expressionCache.getSoundEffects().values()) {
                if (trackData != null) {
                    trackData.close();
                }
            }
        }
        unloadRuntime();
    }

    /**
     * R10.4：完整确定性释放（纹理 + audio + GPU/native + runtime）。
     * 需渲染线程（GPU/native 释放需要 GL 上下文）；调用后装配不可再渲染。
     */
    public void close() {
        releaseTextures();
        releaseAudioProvider();
        releaseGpuOnly();
        releaseRuntime();
    }

    public String getDisplayName(String str) {
        if (getModelData() == null) {
            return str;
        }
        Metadata name = getModelData().getExtraInfo();
        if (name != null) {
            return ModelMetadataPresenter.getLocalizedModelString(this, "metadata.name", name.getName());
        }
        return str;
    }
}
