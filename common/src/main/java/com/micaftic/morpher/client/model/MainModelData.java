package com.micaftic.morpher.client.model;

import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationControllerSet;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.texture.OuterFileTexture;
import com.micaftic.morpher.util.data.OrderedStringMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

public class MainModelData {

    private final List<BuiltModel> models;

    private final Map<String, AnimationClipSet> animations;

    private final List<AnimationControllerSet> animationControllers;

    private final OrderedStringMap<String, OuterFileTexture> textureMap;

    private final SpecialHandLocatorProfile specialHandLocatorProfile;

    /**
     * 宿主模型 id（{@code peer:} 前缀 = 网络来源）。解码上限策略据此在
     * {@code AnimationDecodeLimits.peer()} 与 {@code localYsm()} 之间选择；
     * {@code null} 表示调用方未提供，按本机来源处理。
     */
    private final @Nullable String modelId;

    private @Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime coreClipRuntime;
    private @Nullable com.micaftic.morpher.client.model.core.CpmRuntimeTemplate cpmRuntimeTemplate;

    public MainModelData(BuiltModel[] models, Map<String, AnimationClipSet> animations, AnimationControllerSet[] animationControllerFiles, OrderedStringMap<String, OuterFileTexture> textureMap) {
        this(models, animations, animationControllerFiles, textureMap, SpecialHandLocatorProfile.NONE, null);
    }

    public MainModelData(BuiltModel[] models, Map<String, AnimationClipSet> animations, AnimationControllerSet[] animationControllerFiles, OrderedStringMap<String, OuterFileTexture> textureMap, SpecialHandLocatorProfile specialHandLocatorProfile) {
        this(models, animations, animationControllerFiles, textureMap, specialHandLocatorProfile, null);
    }

    public MainModelData(BuiltModel[] models, Map<String, AnimationClipSet> animations, AnimationControllerSet[] animationControllerFiles, OrderedStringMap<String, OuterFileTexture> textureMap, SpecialHandLocatorProfile specialHandLocatorProfile, @Nullable String modelId) {
        this.models = ObjectArrayList.wrap(models);
        this.animations = animations;
        this.animationControllers = ObjectArrayList.wrap(animationControllerFiles);
        this.textureMap = textureMap;
        this.specialHandLocatorProfile = specialHandLocatorProfile == null ? SpecialHandLocatorProfile.NONE : specialHandLocatorProfile;
        this.modelId = modelId;
    }

    /** 宿主模型 id；{@code null} = 未提供（按本机来源处理）。 */
    public @Nullable String getModelId() {
        return this.modelId;
    }

    public Map<String, AnimationClipSet> getAnimations() {
        return this.animations;
    }

    public List<BuiltModel> getModels() {
        return this.models;
    }

    public List<AnimationControllerSet> getAnimationControllers() {
        return this.animationControllers;
    }

    public OrderedStringMap<String, OuterFileTexture> getTextureMap() {
        return this.textureMap;
    }

    public SpecialHandLocatorProfile getSpecialHandLocatorProfile() {
        return this.specialHandLocatorProfile;
    }

    public @Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime getCoreClipRuntime() {
        return this.coreClipRuntime;
    }

    public void setCoreClipRuntime(@Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime coreClipRuntime) {
        this.coreClipRuntime = coreClipRuntime;
    }

    public @Nullable com.micaftic.morpher.client.model.core.CpmRuntimeTemplate getCpmRuntimeTemplate() {
        return this.cpmRuntimeTemplate;
    }

    public void setCpmRuntimeTemplate(@Nullable com.micaftic.morpher.client.model.core.CpmRuntimeTemplate cpmRuntimeTemplate) {
        this.cpmRuntimeTemplate = cpmRuntimeTemplate;
    }
}
