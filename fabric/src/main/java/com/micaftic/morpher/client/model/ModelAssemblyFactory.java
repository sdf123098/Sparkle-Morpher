package com.micaftic.morpher.client.model;

import com.micaftic.morpher.client.ClientModelInfo;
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
import it.unimi.dsi.fastutil.objects.*;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import org.apache.commons.lang3.StringUtils;

import java.util.*;

public class ModelAssemblyFactory {

    private static final String FIRST_PERSON_ARM_BONE = "fp_arm";
    private static final String BBMODEL_IMPORT_EXTRA = "sparkle_morpher:bbmodel_import";

    /**
     * bbmodel 动作预设里的 vanilla 规范骨骼名（归一化后）到语义部位的映射，
     * 用于把预设动画重映射到目标模型的实际骨骼名。
     */
    private static final Map<String, String> PRESET_BONE_SEMANTICS = Map.ofEntries(
            Map.entry("head", "HEAD"),
            Map.entry("allhead", "HEAD"),
            Map.entry("body", "BODY"),
            Map.entry("waist", "BODY"),
            Map.entry("torso", "BODY"),
            Map.entry("upperbody", "BODY"),
            Map.entry("chest", "BODY"),
            Map.entry("leftarm", "LEFT_UPPER_ARM"),
            Map.entry("rightarm", "RIGHT_UPPER_ARM"),
            Map.entry("armleft", "LEFT_UPPER_ARM"),
            Map.entry("armright", "RIGHT_UPPER_ARM"),
            Map.entry("leftforearm", "LEFT_FOREARM"),
            Map.entry("rightforearm", "RIGHT_FOREARM"),
            Map.entry("lefthand", "LEFT_HAND"),
            Map.entry("righthand", "RIGHT_HAND"),
            Map.entry("leftleg", "LEFT_UPPER_LEG"),
            Map.entry("rightleg", "RIGHT_UPPER_LEG"),
            Map.entry("legleft", "LEFT_UPPER_LEG"),
            Map.entry("legright", "RIGHT_UPPER_LEG"),
            Map.entry("leftlowerleg", "LEFT_LOWER_LEG"),
            Map.entry("rightlowerleg", "RIGHT_LOWER_LEG"),
            Map.entry("leftfoot", "LEFT_FOOT"),
            Map.entry("rightfoot", "RIGHT_FOOT"),
            Map.entry("leftitem", "LEFT_HAND_LOCATOR"),
            Map.entry("rightitem", "RIGHT_HAND_LOCATOR"),
            Map.entry("lefthandlocator", "LEFT_HAND_LOCATOR"),
            Map.entry("righthandlocator", "RIGHT_HAND_LOCATOR")
    );

    private static final Map<String, String> FIRST_PERSON_WEAPON_ARM_BONE_TARGETS = Map.ofEntries(
            Map.entry("LeftArm", "LeftArm"),
            Map.entry("LeftForeArm", "LeftForeArm"),
            Map.entry("LeftHand", "LeftHand"),
            Map.entry("LeftHandLocator", "LeftHandLocator"),
            Map.entry("LeftItem", "LeftHandLocator"),
            Map.entry("RightArm", "RightArm"),
            Map.entry("RightForeArm", "RightForeArm"),
            Map.entry("RightHand", "RightHand"),
            Map.entry("RightHandLocator", "RightHandLocator"),
            Map.entry("RightItem", "RightHandLocator"),
            Map.entry("leftArm", "LeftArm"),
            Map.entry("leftarm", "LeftArm"),
            Map.entry("leftForeArm", "LeftForeArm"),
            Map.entry("leftforearm", "LeftForeArm"),
            Map.entry("leftHand", "LeftHand"),
            Map.entry("lefthand", "LeftHand"),
            Map.entry("leftHandLocator", "LeftHandLocator"),
            Map.entry("lefthandlocator", "LeftHandLocator"),
            Map.entry("leftItem", "LeftHandLocator"),
            Map.entry("leftitem", "LeftHandLocator"),
            Map.entry("rightArm", "RightArm"),
            Map.entry("rightarm", "RightArm"),
            Map.entry("rightForeArm", "RightForeArm"),
            Map.entry("rightforearm", "RightForeArm"),
            Map.entry("rightHand", "RightHand"),
            Map.entry("righthand", "RightHand"),
            Map.entry("rightHandLocator", "RightHandLocator"),
            Map.entry("righthandlocator", "RightHandLocator"),
            Map.entry("rightItem", "RightHandLocator"),
            Map.entry("rightitem", "RightHandLocator")
    );
    private static final Map<String, String> FIRST_PERSON_WEAPON_ARM_NORMALIZED_TARGETS = Map.ofEntries(
            Map.entry("leftarm", "LeftArm"),
            Map.entry("leftupperarm", "LeftArm"),
            Map.entry("leftuparm", "LeftArm"),
            Map.entry("leftshoulder", "LeftArm"),
            Map.entry("leftbicep", "LeftArm"),
            Map.entry("leftforearm", "LeftForeArm"),
            Map.entry("leftlowerarm", "LeftForeArm"),
            Map.entry("leftelbow", "LeftForeArm"),
            Map.entry("lefthand", "LeftHand"),
            Map.entry("leftwrist", "LeftHand"),
            Map.entry("leftpalm", "LeftHand"),
            Map.entry("lefthandlocator", "LeftHandLocator"),
            Map.entry("leftitem", "LeftHandLocator"),
            Map.entry("rightarm", "RightArm"),
            Map.entry("rightupperarm", "RightArm"),
            Map.entry("rightuparm", "RightArm"),
            Map.entry("rightshoulder", "RightArm"),
            Map.entry("rightbicep", "RightArm"),
            Map.entry("rightforearm", "RightForeArm"),
            Map.entry("rightlowerarm", "RightForeArm"),
            Map.entry("rightelbow", "RightForeArm"),
            Map.entry("righthand", "RightHand"),
            Map.entry("rightwrist", "RightHand"),
            Map.entry("rightpalm", "RightHand"),
            Map.entry("righthandlocator", "RightHandLocator"),
            Map.entry("rightitem", "RightHandLocator")
    );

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
        ModelSourceFormat sourceFormat = resolveSourceFormat(bbModelImport, isPrimary);
        SemanticSkeleton semanticSkeleton = buildSemanticSkeleton(mainModel);
        boolean useBuiltinDefaultActionPreset = shouldUseBuiltinDefaultActionPreset(sourceFormat, externalPlayerModel);
        boolean useBbmodelActionPreset = shouldUseBbmodelActionPreset(sourceFormat);
        if (useBuiltinDefaultActionPreset) {
            applyBuiltinDefaultActionPreset(object2ReferenceOpenHashMap, armAnimations);
        }
        if (useBbmodelActionPreset) {
            applyBbmodelActionPreset(object2ReferenceOpenHashMap, armAnimations, semanticSkeleton);
        }
        if (!externalPlayerModel || useBuiltinDefaultActionPreset || useBbmodelActionPreset) {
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
        String defaultTextureName = (StringUtils.isEmpty(clientModelInfo.getInfo().getModelProperties().getDefaultTexture()) || !hierarchyData.getTextureMap().containsKey(clientModelInfo.getInfo().getModelProperties().getDefaultTexture())) ? hierarchyData.getTextureMap().getKeyAt(0) : clientModelInfo.getInfo().getModelProperties().getDefaultTexture();
        ModelActionProfile actionProfile = resolveActionProfile(sourceFormat);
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
                hierarchyData.getModelId());
    }

    private static ModelSourceFormat resolveSourceFormat(boolean bbModelImport, boolean primary) {
        if (bbModelImport) {
            return ModelSourceFormat.BBMODEL;
        }
        return primary ? ModelSourceFormat.BUILTIN_SAMPLE : ModelSourceFormat.YSM_NATIVE;
    }

    private static boolean shouldUseBuiltinDefaultActionPreset(ModelSourceFormat sourceFormat, boolean externalPlayerModel) {
        return externalPlayerModel && sourceFormat == ModelSourceFormat.YSM_NATIVE;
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
     * 把 bbmodel 专属动作预设注入模型动画表。预设动画以 vanilla 规范骨骼名作者化，
     * 注入前按 {@link SemanticSkeleton} 重映射到当前模型的实际骨骼名；
     * 使用 {@code computeIfAbsent} 保证不覆盖模型自带的同名动画。
     */
    private static void applyBbmodelActionPreset(Object2ReferenceLinkedOpenHashMap<String, ClipSpec> mainAnimations,
                                                 Object2ReferenceLinkedOpenHashMap<String, ClipSpec> armAnimations,
                                                 SemanticSkeleton semanticSkeleton) {
        for (Object2ReferenceMap.Entry<String, ClipSpec> entry : BuiltinBbmodelActionPreset.mainAnimations().object2ReferenceEntrySet()) {
            mainAnimations.computeIfAbsent(entry.getKey(), key -> remapPresetAnimationBones(entry.getValue(), semanticSkeleton));
        }
        for (Object2ReferenceMap.Entry<String, ClipSpec> entry : BuiltinBbmodelActionPreset.armAnimations().object2ReferenceEntrySet()) {
            armAnimations.computeIfAbsent(entry.getKey(), key -> remapPresetAnimationBones(entry.getValue(), semanticSkeleton));
        }
    }

    private static ClipSpec remapPresetAnimationBones(ClipSpec source, SemanticSkeleton semanticSkeleton) {
        if (source == null || source.isEmpty() || semanticSkeleton.getBoneTargets().isEmpty()) {
            return source;
        }
        // 预设以 vanilla 人形参照系作者化（右肢 −X）；模型左右相反时符号必须一起镜像，
        // 否则挥手朝反方向摆、腾空双腿由张开变内收。判据在 SemanticSkeleton 里（可单测）。
        return source.withMirroredBoneRemap(
                boneName -> presetBoneTarget(boneName, semanticSkeleton),
                semanticSkeleton::mirrorsPresetBone);
    }

    private static String presetBoneTarget(String presetBoneName, SemanticSkeleton semanticSkeleton) {
        String semantic = PRESET_BONE_SEMANTICS.get(normalizeBoneName(presetBoneName));
        if (semantic != null) {
            String actual = semanticSkeleton.getTarget(semantic);
            if (actual != null) {
                return actual;
            }
        }
        return presetBoneName;
    }

    private static ModelActionProfile resolveActionProfile(ModelSourceFormat sourceFormat) {
        if (sourceFormat == ModelSourceFormat.BBMODEL || sourceFormat == ModelSourceFormat.FIGURA_BBMODEL) {
            return ModelActionProfile.VANILLA_HUMANOID;
        }
        return ModelActionProfile.YSM_AUTHORED;
    }

    private static SemanticSkeleton buildSemanticSkeleton(BuiltModel mainModel) {
        LinkedHashMap<String, String> normalizedToActual = new LinkedHashMap<>();
        LinkedHashMap<String, Float> sideByActual = new LinkedHashMap<>();
        if (mainModel != null && mainModel.bones != null) {
            for (ModelBone bone : mainModel.bones) {
                String actual = bone.getName();
                if (actual == null || actual.isEmpty()) {
                    continue;
                }
                String normalized = normalizeBoneName(actual);
                if (!normalized.isEmpty()) {
                    normalizedToActual.putIfAbsent(normalized, actual);
                    // 侧向 = 枢轴 X 的符号（模型空间，1/16 格）。0 表示正中骨骼，按“不镜像”处理。
                    sideByActual.putIfAbsent(actual, Math.signum(bone.getPivotX()));
                }
            }
        }
        LinkedHashMap<String, String> bones = new LinkedHashMap<>();
        registerSemanticBone(normalizedToActual, bones, "HEAD", "head", "allhead", "vanillahead");
        registerSemanticBone(normalizedToActual, bones, "BODY", "body", "torso", "chest", "upperbody", "vanillabody", "waist");
        registerSemanticBone(normalizedToActual, bones, "LEFT_UPPER_ARM", "leftarm", "leftupperarm", "leftshoulder", "vanillaleftarm", "armleft");
        registerSemanticBone(normalizedToActual, bones, "RIGHT_UPPER_ARM", "rightarm", "rightupperarm", "rightshoulder", "vanillarightarm", "armright");
        registerSemanticBone(normalizedToActual, bones, "LEFT_FOREARM", "leftforearm", "leftlowerarm", "leftelbow");
        registerSemanticBone(normalizedToActual, bones, "RIGHT_FOREARM", "rightforearm", "rightlowerarm", "rightelbow");
        registerSemanticBone(normalizedToActual, bones, "LEFT_HAND", "lefthand", "leftwrist", "leftpalm");
        registerSemanticBone(normalizedToActual, bones, "RIGHT_HAND", "righthand", "rightwrist", "rightpalm");
        registerSemanticBone(normalizedToActual, bones, "LEFT_UPPER_LEG", "leftleg", "leftupperleg", "leftthigh", "vanillaleftleg", "legleft");
        registerSemanticBone(normalizedToActual, bones, "RIGHT_UPPER_LEG", "rightleg", "rightupperleg", "rightthigh", "vanillarightleg", "legright");
        registerSemanticBone(normalizedToActual, bones, "LEFT_LOWER_LEG", "leftlowerleg", "leftshin", "leftcalf");
        registerSemanticBone(normalizedToActual, bones, "RIGHT_LOWER_LEG", "rightlowerleg", "rightshin", "rightcalf");
        registerSemanticBone(normalizedToActual, bones, "LEFT_FOOT", "leftfoot", "leftboot");
        registerSemanticBone(normalizedToActual, bones, "RIGHT_FOOT", "rightfoot", "rightboot");
        registerSemanticBone(normalizedToActual, bones, "LEFT_HAND_LOCATOR", "lefthandlocator", "leftitem");
        registerSemanticBone(normalizedToActual, bones, "RIGHT_HAND_LOCATOR", "righthandlocator", "rightitem");
        return bones.isEmpty() ? SemanticSkeleton.EMPTY : new SemanticSkeleton(bones, sideByActual);
    }

    private static void registerSemanticBone(Map<String, String> normalizedToActual, Map<String, String> out, String semanticName, String... candidates) {
        for (String candidate : candidates) {
            String actual = normalizedToActual.get(candidate);
            if (actual != null) {
                out.putIfAbsent(semanticName, actual);
                return;
            }
        }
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
        String direct = FIRST_PERSON_WEAPON_ARM_BONE_TARGETS.get(boneName);
        if (direct != null) {
            return direct;
        }
        return FIRST_PERSON_WEAPON_ARM_NORMALIZED_TARGETS.get(normalizeBoneName(boneName));
    }

    private static String normalizeBoneName(String name) {
        if (name == null || name.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = Character.toLowerCase(name.charAt(i));
            if (Character.isLetterOrDigit(c)) {
                out.append(c);
            }
        }
        return out.toString();
    }
}
