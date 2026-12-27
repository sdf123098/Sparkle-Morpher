package com.micaftic.morpher.client.model;

import com.micaftic.morpher.client.ClientModelInfo;
import com.micaftic.morpher.client.action.binding.ModelBindingCompiler;
import com.micaftic.morpher.client.animation.condition.ArmorConditions;
import com.micaftic.morpher.client.animation.condition.ConditionManager;
import com.micaftic.morpher.client.compat.ClientRenderCompatibilityRegistry;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationClipSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.AnimationControllerSet;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ProjectileBundleSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.VehicleBundleSpec;
import com.micaftic.morpher.client.core.HostMolangScript;
import com.micaftic.morpher.client.gui.metadata.ModelDisplayAssets;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.client.texture.OuterFileTexture;
import com.micaftic.morpher.resource.models.Metadata;
import com.micaftic.morpher.util.FileTypeUtil;
import dev.spm.core.api.action.ActionBindingTable;
import dev.spm.core.api.action.ActionCatalog;
import dev.spm.core.api.action.ActionDescriptor;
import dev.spm.core.api.action.ActionFormatKind;
import dev.spm.core.api.action.ActionId;
import dev.spm.core.api.action.ActionResolutionSource;
import dev.spm.core.api.action.ActionResolver;
import dev.spm.core.api.action.ResolvedClipName;
import dev.spm.core.api.skeleton.BoneAliasTable;
import dev.spm.core.api.skeleton.BoneNode;
import dev.spm.core.api.skeleton.BoneSemantic;
import dev.spm.core.api.skeleton.SkeletonBinding;
import it.unimi.dsi.fastutil.objects.*;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

import java.util.*;

public class ModelAssemblyFactory {

    private static final String FIRST_PERSON_ARM_BONE = "fp_arm";
    private static final String BBMODEL_IMPORT_EXTRA = "sparkle_morpher:bbmodel_import";

    private static final String MACE_MAINHAND_HOLD_ID = "hold_mainhand$minecraft:mace";
    private static final String MACE_OFFHAND_HOLD_ID = "hold_offhand$minecraft:mace";
    private static final String MACE_SWING_ID = "swing$minecraft:mace";
    private static final String MACE_MAINHAND_HOLD = "hold_mainhand:mace";
    private static final String MACE_OFFHAND_HOLD = "hold_offhand:mace";
    private static final String MACE_SWING = "swing:mace";
    private static final String LANCE_MAINHAND_HOLD = "hold_mainhand:lance";
    private static final String LANCE_OFFHAND_HOLD = "hold_offhand:lance";
    private static final String LANCE_SWING = "swing:lance";
    private static final String LANCE_MAINHAND_USE = "use_mainhand:lance";
    private static final String LANCE_OFFHAND_USE = "use_offhand:lance";
    private static final String LANCE_STAND = "lance_stand";
    private static final String LANCE_JAB = "lance_jab";
    private static final String LANCE_LUNGE = "lance_lunge";
    private static final String LANCE_CHARGE = "lance_charge";
    private static final String LANCE_RIDING_IDLE = "lance_riding_idle";
    private static final String LANCE_RIDING_CHARGE = "lance_riding_charge";
    private static final String LANCE_FALL_FLYING_CHARGE = "lance_fall_flying_charge";
    private static final String SPEAR_MAINHAND_HOLD = "hold_mainhand:spear";
    private static final String SPEAR_OFFHAND_HOLD = "hold_offhand:spear";
    private static final String SPEAR_SWING = "swing:spear";
    private static final String SPEAR_MAINHAND_USE = "use_mainhand:spear";
    private static final String SPEAR_OFFHAND_USE = "use_offhand:spear";
    private static final String[] FIRST_PERSON_LANCE_ANIMATIONS = {
            LANCE_MAINHAND_HOLD,
            LANCE_OFFHAND_HOLD,
            LANCE_SWING,
            LANCE_MAINHAND_USE,
            LANCE_OFFHAND_USE,
            LANCE_STAND,
            LANCE_JAB,
            LANCE_LUNGE,
            LANCE_CHARGE,
            LANCE_RIDING_IDLE,
            LANCE_RIDING_CHARGE,
            LANCE_FALL_FLYING_CHARGE
    };

    private static ModelAssembly primaryAssembly;

    public static ModelAssembly buildAssembly(ClientModelInfo clientModelInfo, boolean isPrimary, boolean isAuth) {
        ArrayList<AbstractTexture> textureList = new ArrayList<>();
        ModelResourceBundle resourceBundle = buildResourceBundle(clientModelInfo);
        ModelAssembly assembly = new ModelAssembly(
                buildPlayerModelBundle(clientModelInfo, resourceBundle, isPrimary, textureList),
                buildProjectileModels(clientModelInfo, resourceBundle, isPrimary, textureList),
                buildVehicleModels(clientModelInfo, resourceBundle, isPrimary, textureList),
                resourceBundle, clientModelInfo.getInfo(),
                buildTextureRegistry(clientModelInfo, isAuth, textureList), textureList
        );
        ClientRenderCompatibilityRegistry.onModelAssemblyCreated(assembly);
        if (isPrimary) {
            primaryAssembly = assembly;
            primaryAssembly.getAnimationBundle().getMainAnimations().values().forEach(animation -> {
                animation.setFromPrimaryAssembly(true);
            });
        }
        return assembly;
    }

    public static PlayerModelBundle buildPlayerModelBundle(ClientModelInfo clientModelInfo, ModelResourceBundle resourceBundle, boolean isPrimary, List<AbstractTexture> textureList) {
        MainModelData hierarchyData = clientModelInfo.getMainModelData();
        BuiltModel mainModel = hierarchyData.getModels().get(0);
        BuiltModel armModel = hierarchyData.getModels().get(1);
        Object2ReferenceLinkedOpenHashMap<String, ClipSpec> object2ReferenceOpenHashMap = new Object2ReferenceLinkedOpenHashMap<>();
        Object2ReferenceLinkedOpenHashMap<String, ClipSpec> armAnimations = new Object2ReferenceLinkedOpenHashMap<>();
        for (String str : hierarchyData.getAnimations().keySet()) {
            AnimationClipSet animationFile = hierarchyData.getAnimations().get(str);
            for (ClipSpec animation : animationFile.getAnimations().values()) {
                if (animation.sourceKey() == null) animation.setSourceKey(str);
            }
            if (FIRST_PERSON_ARM_BONE.equals(str)) {
                armAnimations.putAll(animationFile.getAnimations());
            } else {
                object2ReferenceOpenHashMap.putAll(animationFile.getAnimations());
            }
        }
        boolean bbModelImport = isBbModelImport(clientModelInfo);
        boolean externalPlayerModel = !isPrimary;
        ModelSourceFormat sourceFormat = resolveSourceFormat(clientModelInfo, hierarchyData, bbModelImport, isPrimary);
        SemanticSkeleton semanticSkeleton = buildSemanticSkeleton(mainModel);
        boolean useBuiltinDefaultActionPreset = shouldUseBuiltinDefaultActionPreset(sourceFormat, externalPlayerModel);
        boolean useBbmodelActionPreset = shouldUseBbmodelActionPreset(sourceFormat);
        boolean isCpm = sourceFormat == ModelSourceFormat.CPM_LEGACY || sourceFormat == ModelSourceFormat.CPM_REMAKE;
        if (useBuiltinDefaultActionPreset) {
            applyBuiltinDefaultActionPreset(object2ReferenceOpenHashMap, armAnimations);
        }
        if (useBbmodelActionPreset) {
            applyBbmodelActionPreset(object2ReferenceOpenHashMap, armAnimations, semanticSkeleton,
                    sourceFormat, hierarchyData.getModelId());
        }
        if (!isCpm && (!externalPlayerModel || useBuiltinDefaultActionPreset || useBbmodelActionPreset)) {
            addWeaponAnimationAliases(object2ReferenceOpenHashMap);
            addFirstPersonWeaponArmAnimations(object2ReferenceOpenHashMap, armAnimations);
            addWeaponAnimationAliases(armAnimations);
        }
        ConditionManager conditionManager = new ConditionManager();
        ObjectSet<String> objectSetKeySet = object2ReferenceOpenHashMap.keySet();
        Objects.requireNonNull(conditionManager);
        objectSetKeySet.forEach(conditionManager::addTest);
        ArmorConditions armorRegistry = new ArmorConditions();
        ObjectSet<String> objectSetKeySet2 = armAnimations.keySet();
        Objects.requireNonNull(armorRegistry);
        objectSetKeySet2.forEach(armorRegistry::addCondition);
        // 控制器合并：模型自带的控制器优先（computeIfAbsent 语义）。bbmodel 的控制器由
        // CoreControllerAdapter 从内核 BbmodelControllerLibrary 产出，与 YSM 原生控制器共用这条槽；
        // 同名冲突时保留先注册的（模型先于任何预设），并留一条可见告警而不是静默覆盖。
        Object2ReferenceOpenHashMap<String, ControllerSpec> animationControllers = new Object2ReferenceOpenHashMap<>();
        for (AnimationControllerSet animationControllerFile : hierarchyData.getAnimationControllers()) {
            for (Map.Entry<String, ControllerSpec> controllerEntry
                    : animationControllerFile.getAnimationControllers().entrySet()) {
                ControllerSpec existing = animationControllers.putIfAbsent(controllerEntry.getKey(),
                        controllerEntry.getValue());
                if (existing != null && existing != controllerEntry.getValue()) {
                    com.micaftic.morpher.YesSteveModel.LOGGER.warn(
                            "[SM-ANIM] Controller '{}' declared twice; keeping the model's own definition",
                            controllerEntry.getKey());
                }
            }
        }
        for (OuterFileTexture texture : hierarchyData.getTextureMap().values()) {
            textureList.add(texture);
            textureList.addAll(texture.getSuffixTextures().values());
        }
        String defaultTextureName = (StringUtils.isEmpty(clientModelInfo.getInfo().getModelProperties().getDefaultTexture()) || !hierarchyData.getTextureMap().containsKey(clientModelInfo.getInfo().getModelProperties().getDefaultTexture())) ? (hierarchyData.getTextureMap().isEmpty() ? "" : hierarchyData.getTextureMap().getKeyAt(0)) : clientModelInfo.getInfo().getModelProperties().getDefaultTexture();
        ModelActionProfile actionProfile = resolveActionProfile(sourceFormat);
        ModelBindingCompiler.CompiledModelActions compiledActions = ModelBindingCompiler.compile(
                hierarchyData.getModelId(),
                sourceFormat,
                object2ReferenceOpenHashMap.keySet(),
                armAnimations.keySet());
        return new PlayerModelBundle(
                mainModel,
                armModel,
                object2ReferenceOpenHashMap,
                armAnimations,
                conditionManager,
                armorRegistry,
                animationControllers,
                hierarchyData.getTextureMap(),
                defaultTextureName,
                hierarchyData.getTextureMap().get(defaultTextureName),
                resourceBundle,
                sourceFormat,
                actionProfile,
                semanticSkeleton,
                actionProfile == ModelActionProfile.VANILLA_HUMANOID
                        ? HandLocatorProfile.VANILLA_EQUIPMENT
                        : HandLocatorProfile.ysmAuthored(hierarchyData.getSpecialHandLocatorProfile()),
                // 模型 id 决定解码上限（peer: 前缀 → AnimationDecodeLimits.peer()）。
                hierarchyData.getModelId(),
                compiledActions.catalog(),
                compiledActions.bindingTable(),
                compiledActions.thirdPersonReport(),
                hierarchyData.getCpmRuntimeTemplate());
    }

    private static ModelSourceFormat resolveSourceFormat(ClientModelInfo clientModelInfo,
                                                         MainModelData hierarchyData,
                                                         boolean bbModelImport,
                                                         boolean primary) {
        var cpmTemplate = hierarchyData.getCpmRuntimeTemplate();
        if (cpmTemplate != null) {
            return cpmTemplate.series() == com.micaftic.morpher.client.model.core.CpmRuntimeTemplate.Series.LEGACY
                    ? ModelSourceFormat.CPM_LEGACY : ModelSourceFormat.CPM_REMAKE;
        }
        String extra = clientModelInfo != null && clientModelInfo.getInfo() != null
                ? clientModelInfo.getInfo().getExtra() : null;
        if (com.micaftic.morpher.client.model.core.CpmRuntimeTemplate.CPM_LEGACY_EXTRA.equals(extra)) {
            return ModelSourceFormat.CPM_LEGACY;
        }
        if (com.micaftic.morpher.client.model.core.CpmRuntimeTemplate.CPM_REMAKE_EXTRA.equals(extra)) {
            return ModelSourceFormat.CPM_REMAKE;
        }
        if (bbModelImport) {
            return ModelSourceFormat.BBMODEL;
        }
        return primary ? ModelSourceFormat.BUILTIN_SAMPLE : ModelSourceFormat.YSM_NATIVE;
    }

    private static boolean shouldUseBuiltinDefaultActionPreset(ModelSourceFormat sourceFormat, boolean externalPlayerModel) {
        return externalPlayerModel
                && (sourceFormat == ModelSourceFormat.YSM_NATIVE || sourceFormat == ModelSourceFormat.BUILTIN_SAMPLE);
    }

    private static void applyBuiltinDefaultActionPreset(Object2ReferenceLinkedOpenHashMap<String, ClipSpec> mainAnimations,
                                                        Object2ReferenceLinkedOpenHashMap<String, ClipSpec> armAnimations) {
        Object2ReferenceMap<String, ClipSpec> builtinMainAnimations = BuiltinDefaultActionPreset.mainAnimations();
        for (Object2ReferenceMap.Entry<String, ClipSpec> entry : builtinMainAnimations.object2ReferenceEntrySet()) {
            mainAnimations.computeIfAbsent(entry.getKey(), key -> entry.getValue());
        }
        for (Object2ReferenceMap.Entry<String, ClipSpec> entry : BuiltinDefaultActionPreset.armAnimations().object2ReferenceEntrySet()) {
            armAnimations.computeIfAbsent(entry.getKey(), key -> entry.getValue());
        }
    }

    private static boolean shouldUseBbmodelActionPreset(ModelSourceFormat sourceFormat) {
        return sourceFormat == ModelSourceFormat.BBMODEL || sourceFormat == ModelSourceFormat.FIGURA_BBMODEL;
    }

    /**
     * 2.4.0 按 {@link ActionId} 经内核 {@link ActionResolver} 解析并注入 bbmodel 专属动作预设。
     *
     * <p>模型自有片段优先（{@code computeIfAbsent} 不覆盖）；注入前按 {@link SemanticSkeleton}
     * 将 vanilla 规范骨骼名重映射到当前模型的实际骨骼并做侧向镜像修正。</p>
     */
    private static void applyBbmodelActionPreset(Object2ReferenceLinkedOpenHashMap<String, ClipSpec> mainAnimations,
                                                 Object2ReferenceLinkedOpenHashMap<String, ClipSpec> armAnimations,
                                                 SemanticSkeleton semanticSkeleton,
                                                 ModelSourceFormat sourceFormat,
                                                 @Nullable String modelId) {
        ModelBindingCompiler.CompiledModelActions initial = ModelBindingCompiler.compile(
                modelId,
                sourceFormat,
                mainAnimations.keySet(),
                armAnimations.keySet(),
                Map.of(),
                Map.of(),
                BuiltinBbmodelActionPreset.engineActionLibrary());
        ActionCatalog catalog = initial.catalog();
        ActionResolver resolver = initial.resolver();
        ActionFormatKind format = initial.format();
        ActionBindingTable bindings = initial.bindingTable();
        Map<ActionId, ClipSpec> mainById = BuiltinBbmodelActionPreset.mainActionsById();
        Map<ActionId, ClipSpec> armById = BuiltinBbmodelActionPreset.armActionsById();
        Object2ReferenceMap<String, ClipSpec> rawMainPreset = BuiltinBbmodelActionPreset.mainAnimations();
        Object2ReferenceMap<String, ClipSpec> rawArmPreset = BuiltinBbmodelActionPreset.armAnimations();

        for (ActionDescriptor descriptor : catalog.descriptors()) {
            ActionId id = descriptor.id();
            if (!descriptor.supports(format)) {
                continue;
            }
            ResolvedClipName tpResolved = resolver.resolveThirdPerson(id, format, bindings);
            if (tpResolved.source() == ActionResolutionSource.ENGINE_LIBRARY && tpResolved.clipName() != null) {
                ClipSpec presetClip = mainById.get(id);
                if (presetClip == null) {
                    presetClip = rawMainPreset.get(tpResolved.clipName());
                }
                if (presetClip != null) {
                    ClipSpec finalClip = presetClip;
                    mainAnimations.computeIfAbsent(tpResolved.clipName(),
                            key -> remapPresetAnimationBones(finalClip, semanticSkeleton));
                    injectOffhandCounterpart(mainAnimations, rawMainPreset, tpResolved.clipName(), semanticSkeleton);
                }
            }
            ResolvedClipName fpResolved = resolver.resolveFirstPerson(id, format, bindings);
            if (fpResolved.source() == ActionResolutionSource.ENGINE_LIBRARY && fpResolved.clipName() != null) {
                ClipSpec presetClip = armById.get(id);
                if (presetClip == null) {
                    presetClip = rawArmPreset.get(fpResolved.clipName());
                }
                if (presetClip != null) {
                    ClipSpec finalClip = presetClip;
                    armAnimations.computeIfAbsent(fpResolved.clipName(),
                            key -> remapPresetAnimationBones(finalClip, semanticSkeleton));
                    injectOffhandCounterpart(armAnimations, rawArmPreset, fpResolved.clipName(), semanticSkeleton);
                }
            }
        }
        // 补齐副手/并行槽伴生片段（hold_offhand:* / use_offhand:* / swing_offhand / parallel0..7），
        // 保持 LEGACY 逃生阀与双持路径等价。
        for (Object2ReferenceMap.Entry<String, ClipSpec> entry : rawMainPreset.object2ReferenceEntrySet()) {
            if (isAuxiliaryPresetClip(entry.getKey())) {
                mainAnimations.computeIfAbsent(entry.getKey(),
                        key -> remapPresetAnimationBones(entry.getValue(), semanticSkeleton));
            }
        }
        for (Object2ReferenceMap.Entry<String, ClipSpec> entry : rawArmPreset.object2ReferenceEntrySet()) {
            if (isAuxiliaryPresetClip(entry.getKey())) {
                armAnimations.computeIfAbsent(entry.getKey(),
                        key -> remapPresetAnimationBones(entry.getValue(), semanticSkeleton));
            }
        }
    }

    private static void injectOffhandCounterpart(
            Object2ReferenceLinkedOpenHashMap<String, ClipSpec> target,
            Object2ReferenceMap<String, ClipSpec> presetSource,
            String mainClipName,
            SemanticSkeleton semanticSkeleton) {
        String offhandName = null;
        if (mainClipName.startsWith("hold_mainhand")) {
            offhandName = "hold_offhand" + mainClipName.substring("hold_mainhand".length());
        } else if (mainClipName.startsWith("use_mainhand")) {
            offhandName = "use_offhand" + mainClipName.substring("use_mainhand".length());
        } else if ("swing_hand".equals(mainClipName)) {
            offhandName = "swing_offhand";
        }
        if (offhandName != null) {
            ClipSpec offhandClip = presetSource.get(offhandName);
            if (offhandClip != null) {
                target.computeIfAbsent(offhandName, key -> remapPresetAnimationBones(offhandClip, semanticSkeleton));
            }
        }
    }

    private static boolean isAuxiliaryPresetClip(String clipName) {
        return clipName.startsWith("hold_offhand")
                || clipName.startsWith("use_offhand")
                || "swing_offhand".equals(clipName)
                || clipName.startsWith("parallel");
    }

    private static ClipSpec remapPresetAnimationBones(ClipSpec source, SemanticSkeleton semanticSkeleton) {
        if (source == null || source.isEmpty() || semanticSkeleton.getBoneTargets().isEmpty()) {
            return source;
        }
        // 预设以 vanilla 人形参照系作者化（右肢 −X）；模型左右相反时符号必须一起镜像，
        // 否则挥手朝反方向摆、腾空双腿由张开变内收。判据在 SemanticSkeleton / 内核 SkeletonBinding 里。
        return source.withMirroredBoneRemap(
                boneName -> presetBoneTarget(boneName, semanticSkeleton),
                semanticSkeleton::mirrorsPresetBone);
    }

    private static String presetBoneTarget(String presetBoneName, SemanticSkeleton semanticSkeleton) {
        BoneSemantic semantic = BoneAliasTable.semanticOf(presetBoneName);
        if (semantic != null) {
            String actual = semanticSkeleton.getTarget(semantic);
            if (actual != null) {
                return actual;
            }
        }
        return presetBoneName;
    }

    private static ModelActionProfile resolveActionProfile(ModelSourceFormat sourceFormat) {
        if (sourceFormat == ModelSourceFormat.CPM_LEGACY) {
            return ModelActionProfile.CPM_LEGACY;
        }
        if (sourceFormat == ModelSourceFormat.CPM_REMAKE) {
            return ModelActionProfile.CPM_REMAKE;
        }
        if (sourceFormat == ModelSourceFormat.BBMODEL || sourceFormat == ModelSourceFormat.FIGURA_BBMODEL) {
            return ModelActionProfile.VANILLA_HUMANOID;
        }
        return ModelActionProfile.YSM_AUTHORED;
    }

    private static SemanticSkeleton buildSemanticSkeleton(BuiltModel mainModel) {
        if (mainModel == null || mainModel.bones == null || mainModel.bones.isEmpty()) {
            return SemanticSkeleton.EMPTY;
        }
        List<BoneNode> nodes = new ArrayList<>(mainModel.bones.size());
        for (ModelBone bone : mainModel.bones) {
            String actual = bone.getName();
            if (actual == null || actual.isBlank()) {
                continue;
            }
            float pivotX = Float.isFinite(bone.getPivotX()) ? bone.getPivotX() : 0.0f;
            nodes.add(new BoneNode(actual, bone.parentName, pivotX));
        }
        if (nodes.isEmpty()) {
            return SemanticSkeleton.EMPTY;
        }
        // 2.4.0 阶段 BoneWeightProbe 传 null（1.4.0 蒙皮阶段再接真值）。
        SkeletonBinding binding = SkeletonBinding.resolve(nodes, null);
        return SemanticSkeleton.fromBinding(binding);
    }

    /**
     * BBMODEL / FIGURA 分支的唯一判据：导入期由 {@code CoreModelImporter}（内核
     * {@code SpmModelParser} + Core 适配层）写入的 footer 标记。
     *
     * <p>宿主 legacy 的 bbmodel/figura 解析链（{@code BBModelParser} / {@code BBToRawConverter}
     * / {@code ZipModelSniffer}）已删除，这里不再有第二套判型：标记存在即代表该模型来自内核原生导入，
     * 动作预设走 {@link BuiltinBbmodelActionPreset} + vanilla humanoid 骨骼语义。</p>
     */
    private static boolean isBbModelImport(ClientModelInfo clientModelInfo) {
        return clientModelInfo != null
                && clientModelInfo.getInfo() != null
                && BBMODEL_IMPORT_EXTRA.equals(clientModelInfo.getInfo().getExtra());
    }

    private static Map<ResourceLocation, ProjectileModelBundle> buildProjectileModels(ClientModelInfo clientModelInfo, ModelResourceBundle resourceBundle, boolean isPrimary, List<AbstractTexture> textureList) {
        Object2ReferenceOpenHashMap<ResourceLocation, ProjectileModelBundle> projectileMap = new Object2ReferenceOpenHashMap<>();
        for (ProjectileBundleSpec projectileFiles : clientModelInfo.getExtraItemModels()) {
            BuiltModel model = projectileFiles.model();
            AnimationClipSet animationFile = projectileFiles.animations();
            AnimationControllerSet controllerFile = projectileFiles.animationController();
            Object2ReferenceOpenHashMap<String, ClipSpec> animations = new Object2ReferenceOpenHashMap<>(animationFile != null ? animationFile.getAnimations() : Object2ReferenceMaps.emptyMap());
            Object2ReferenceMap<String, ControllerSpec> controllers = Object2ReferenceMaps.emptyMap();
            if (controllerFile != null) {
                controllers = new Object2ReferenceOpenHashMap<>(controllerFile.getAnimationControllers());
            }
            textureList.add(projectileFiles.texture());
            textureList.addAll(projectileFiles.texture().getSuffixTextures().values());
            ProjectileModelBundle projectileBundle = new ProjectileModelBundle(model, animations, controllers, projectileFiles.texture(), resourceBundle);
            Iterator<ResourceLocation> typeIterator = FileTypeUtil.resolveEntityTypes(projectileFiles.textureNames()).iterator();
            while (typeIterator.hasNext()) {
                projectileMap.put(typeIterator.next(), projectileBundle);
            }
        }
        return projectileMap;
    }

    private static Map<ResourceLocation, VehicleModelBundle> buildVehicleModels(ClientModelInfo clientModelInfo, ModelResourceBundle resourceBundle, boolean isPrimary, List<AbstractTexture> textureList) {
        Object2ReferenceOpenHashMap<ResourceLocation, VehicleModelBundle> vehicleMap = new Object2ReferenceOpenHashMap<>();
        for (VehicleBundleSpec vehicleFiles : clientModelInfo.getVehicleModelFiles()) {
            BuiltModel model = vehicleFiles.model();
            AnimationClipSet animationFile = vehicleFiles.animations();
            AnimationControllerSet controllerFile = vehicleFiles.animationController();
            Object2ReferenceOpenHashMap<String, ClipSpec> animations = new Object2ReferenceOpenHashMap<>(animationFile != null ? animationFile.getAnimations() : Object2ReferenceMaps.emptyMap());
            Object2ReferenceMap<String, ControllerSpec> controllers = Object2ReferenceMaps.emptyMap();
            if (controllerFile != null) {
                controllers = new Object2ReferenceOpenHashMap<>(controllerFile.getAnimationControllers());
            }
            textureList.add(vehicleFiles.texture());
            textureList.addAll(vehicleFiles.texture().getSuffixTextures().values());
            VehicleModelBundle vehicleBundle = new VehicleModelBundle(model, animations, controllers, vehicleFiles.texture(), resourceBundle);
            for (ResourceLocation rl : FileTypeUtil.resolveEntityTypes(vehicleFiles.textureNames())) {
                vehicleMap.put(rl, vehicleBundle);
            }
        }
        return vehicleMap;
    }

    private static ModelResourceBundle buildResourceBundle(ClientModelInfo clientModelInfo) {
        return new ModelResourceBundle(clientModelInfo.getExtraResources().getAudioTracks(), buildMolangFunctions(clientModelInfo), extractMolangEvents(clientModelInfo), clientModelInfo.getExtraResources().getTranslations());
    }

    private static ModelDisplayAssets buildTextureRegistry(ClientModelInfo clientModelInfo, boolean isAuth, List<AbstractTexture> textureList) {
        Map<String, AbstractTexture> extraTextures = extractExtraTextures(clientModelInfo, textureList);
        if (clientModelInfo.getAvatarTextures() != null) {
            textureList.addAll(clientModelInfo.getAvatarTextures().values());
        }
        Metadata metadata = clientModelInfo.getInfo().getExtraInfo();
        return new ModelDisplayAssets(metadata != null ? metadata.getName() : "", isAuth, clientModelInfo.getAvatarTextures(), extraTextures);
    }

    private static Object2ReferenceOpenHashMap<String, HostMolangScript> buildMolangFunctions(ClientModelInfo clientModelInfo) {
        Object2ReferenceOpenHashMap<String, HostMolangScript> functions = new Object2ReferenceOpenHashMap<>(clientModelInfo.getExtraResources().getFunctions().size());
        for (Map.Entry<String, HostMolangScript> entry : clientModelInfo.getExtraResources().getFunctions().entrySet()) {
            String key = entry.getKey();
            int atIndex = key.indexOf('@');
            if (atIndex != 0) {
                if (atIndex != -1) {
                    key = key.substring(0, atIndex);
                }
                functions.put(key, entry.getValue());
            }
        }
        return functions;
    }

    private static Object2ReferenceOpenHashMap<String, List<HostMolangScript>> extractMolangEvents(ClientModelInfo clientModelInfo) {
        Object2ReferenceOpenHashMap<String, List<HostMolangScript>> events = new Object2ReferenceOpenHashMap<>();
        for (Map.Entry<String, HostMolangScript> entry : clientModelInfo.getExtraResources().getFunctions().entrySet()) {
            int atIndex = entry.getKey().indexOf('@');
            if (atIndex != -1 && atIndex + 1 < entry.getKey().length()) {
                events.computeIfAbsent(entry.getKey().substring(atIndex + 1).toLowerCase(), obj -> {
                    return new ReferenceArrayList<>();
                }).add(entry.getValue());
            }
        }
        return events;
    }

    public static Map<String, AbstractTexture> extractExtraTextures(ClientModelInfo clientModelInfo, List<AbstractTexture> textureList) {
        Object2ObjectOpenHashMap<String, AbstractTexture> extraTextures = new Object2ObjectOpenHashMap<>();
        if (clientModelInfo.getInfo().getModelProperties() != null) {
            for (Map.Entry<String, OuterFileTexture> entry : clientModelInfo.getGuiTextures().entrySet()) {
                OuterFileTexture texture = entry.getValue();
                if (texture != null) {
                    textureList.add(texture);
                    extraTextures.put(entry.getKey(), texture);
                }
            }
        }
        return Object2ObjectMaps.unmodifiable(extraTextures);
    }

    private static void addWeaponAnimationAliases(Object2ReferenceMap<String, ClipSpec> animations) {
        aliasAnimation(animations, LANCE_STAND, LANCE_MAINHAND_HOLD);
        aliasAnimation(animations, LANCE_JAB, LANCE_SWING);
        aliasAnimation(animations, LANCE_LUNGE, LANCE_SWING);
        aliasAnimation(animations, LANCE_CHARGE, LANCE_MAINHAND_USE);
        aliasAnimation(animations, LANCE_RIDING_IDLE, LANCE_MAINHAND_HOLD);
        aliasAnimation(animations, LANCE_RIDING_CHARGE, LANCE_MAINHAND_USE);
        aliasAnimation(animations, LANCE_FALL_FLYING_CHARGE, LANCE_MAINHAND_USE);
        aliasAnimation(animations, MACE_MAINHAND_HOLD, MACE_MAINHAND_HOLD_ID);
        aliasAnimation(animations, MACE_OFFHAND_HOLD, MACE_OFFHAND_HOLD_ID);
        aliasAnimation(animations, MACE_SWING, MACE_SWING_ID);
    }

    private static void aliasAnimation(Object2ReferenceMap<String, ClipSpec> animations, String alias, String source) {
        ClipSpec animation = animations.get(source);
        if (animation != null) {
            animations.putIfAbsent(alias, animation);
        }
    }

    private static void addFirstPersonWeaponArmAnimations(Object2ReferenceMap<String, ClipSpec> sourceAnimations, Object2ReferenceMap<String, ClipSpec> armAnimations) {
        for (String animationName : FIRST_PERSON_LANCE_ANIMATIONS) {
            addFirstPersonArmAnimation(sourceAnimations, armAnimations, animationName);
        }
    }

    private static void addFirstPersonArmAnimation(Object2ReferenceMap<String, ClipSpec> sourceAnimations, Object2ReferenceMap<String, ClipSpec> armAnimations, String animationName) {
        ClipSpec existing = armAnimations.get(animationName);
        if (existing != null && !existing.isEmpty()) {
            return;
        }
        ClipSpec source = sourceAnimations.get(animationName);
        ClipSpec derived = deriveFirstPersonArmAnimation(animationName, source);
        if (derived != null) {
            armAnimations.put(animationName, derived);
        }
    }

    private static ClipSpec deriveFirstPersonArmAnimation(String animationName, ClipSpec source) {
        if (source == null || source.isEmpty()) {
            return null;
        }
        return source.deriveForBones(animationName, ModelAssemblyFactory::firstPersonArmTarget);
    }

    private static String firstPersonArmTarget(String boneName) {
        return BoneAliasTable.firstPersonArmTarget(boneName);
    }
}
