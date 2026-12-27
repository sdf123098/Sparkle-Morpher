package com.micaftic.morpher.client.model;

import com.micaftic.morpher.client.animation.BedrockAnimationMapping;
import com.micaftic.morpher.client.animation.RidingAnimationPlan;
import com.micaftic.morpher.client.animation.condition.ArmorConditions;
import com.micaftic.morpher.client.animation.condition.ConditionManager;
import com.micaftic.morpher.client.animation.controller.FirstPersonArmAnimationController;
import com.micaftic.morpher.client.animation.controller.UnifiedPlayerActionController;
import com.micaftic.morpher.client.compat.touhoulittlemaid.TouhouLittleMaidClientCompat;
import com.micaftic.morpher.client.core.AnimationDecodeLimitsPolicy;
import com.micaftic.morpher.client.core.HostAnimationAssets;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.entity.SpmPlayerEntity;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import com.micaftic.morpher.util.data.OrderedStringMap;
import dev.spm.core.api.action.ActionAvailabilityReport;
import dev.spm.core.api.action.ActionBindingTable;
import dev.spm.core.api.action.ActionCatalog;
import dev.spm.core.api.action.ActionFormatKind;
import dev.spm.core.api.action.ActionPerspective;
import dev.spm.core.api.action.ActionResolver;
import dev.spm.core.scene.PoseAnimationLibrary;
import it.unimi.dsi.fastutil.objects.Object2ReferenceLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import net.minecraft.client.renderer.texture.AbstractTexture;

import java.util.Set;
import java.util.function.Consumer;

public class PlayerModelBundle {

    private final BuiltModel mainModel;

    private final BuiltModel armModel;

    private final Object2ReferenceMap<String, ClipSpec> mainAnimations;

    private final Object2ReferenceMap<String, ClipSpec> armAnimations;

    private final PoseAnimationLibrary mainAnimationLibrary;

    private final PoseAnimationLibrary armAnimationLibrary;

    private final ConditionManager conditionManager;

    private final ArmorConditions modelProcessor;

    private final Object2ReferenceMap<String, ControllerSpec> animationEntries;

    private final OrderedStringMap<String, ? extends AbstractTexture> textures;

    private final String defaultTextureName;

    private final AbstractTexture defaultTexture;

    private final ModelSourceFormat sourceFormat;

    private final ModelActionProfile actionProfile;

    private final SemanticSkeleton semanticSkeleton;

    private final HandLocatorProfile handLocatorProfile;

    private final @org.jetbrains.annotations.Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime coreClipRuntime;
    private final @org.jetbrains.annotations.Nullable com.micaftic.morpher.client.model.core.CpmRuntimeTemplate cpmRuntimeTemplate;

    /** Clip names the rest of the pipeline already accepts as the elytra-fly pose (GltfAnimationController). */
    private static final String[] ELYTRA_FLY_CLIP_ALIASES = {"elytra", "glide", "gliding", "fall_flying"};

    private final boolean fallFlyingPitchHandledByAnimation;

    private final RidingAnimationPlan ridingAnimationPlan;

    private final ActionCatalog actionCatalog;

    private final ActionBindingTable actionBindingTable;

    private final ActionAvailabilityReport actionAvailabilityReport;

    private final Consumer<CustomPlayerEntity> playerControllerInstaller;

    private final Consumer<SpmPlayerEntity> armControllerInstaller;

    private final Object maidControllerInstaller;

    public PlayerModelBundle(BuiltModel mainModel,
                             BuiltModel armModel,
                             Object2ReferenceMap<String, ClipSpec> mainAnimations,
                             Object2ReferenceMap<String, ClipSpec> armAnimations,
                             ConditionManager conditionManager,
                             ArmorConditions modelProcessor,
                             Object2ReferenceMap<String, ControllerSpec> animationEntries,
                             OrderedStringMap<String, ? extends AbstractTexture> textures,
                             String defaultTextureName, AbstractTexture defaultTexture, ModelResourceBundle modelResourceBundle,
                             ModelSourceFormat sourceFormat, ModelActionProfile actionProfile,
                             SemanticSkeleton semanticSkeleton, HandLocatorProfile handLocatorProfile,
                             @org.jetbrains.annotations.Nullable String modelId) {
        this(mainModel, armModel, mainAnimations, armAnimations, conditionManager, modelProcessor,
                animationEntries, textures, defaultTextureName, defaultTexture, modelResourceBundle,
                sourceFormat, actionProfile, semanticSkeleton, handLocatorProfile, modelId,
                null, null, null);
    }

    public PlayerModelBundle(BuiltModel mainModel,
                             BuiltModel armModel,
                             Object2ReferenceMap<String, ClipSpec> mainAnimations,
                             Object2ReferenceMap<String, ClipSpec> armAnimations,
                             ConditionManager conditionManager,
                             ArmorConditions modelProcessor,
                             Object2ReferenceMap<String, ControllerSpec> animationEntries,
                             OrderedStringMap<String, ? extends AbstractTexture> textures,
                             String defaultTextureName, AbstractTexture defaultTexture, ModelResourceBundle modelResourceBundle,
                             ModelSourceFormat sourceFormat, ModelActionProfile actionProfile,
                             SemanticSkeleton semanticSkeleton, HandLocatorProfile handLocatorProfile,
                             @org.jetbrains.annotations.Nullable String modelId,
                             @org.jetbrains.annotations.Nullable ActionCatalog actionCatalog,
                             @org.jetbrains.annotations.Nullable ActionBindingTable actionBindingTable,
                             @org.jetbrains.annotations.Nullable ActionAvailabilityReport actionAvailabilityReport) {
        this(mainModel, armModel, mainAnimations, armAnimations, conditionManager, modelProcessor,
                animationEntries, textures, defaultTextureName, defaultTexture, modelResourceBundle,
                sourceFormat, actionProfile, semanticSkeleton, handLocatorProfile, modelId,
                actionCatalog, actionBindingTable, actionAvailabilityReport, null);
    }

    public PlayerModelBundle(BuiltModel mainModel,
                             BuiltModel armModel,
                             Object2ReferenceMap<String, ClipSpec> mainAnimations,
                             Object2ReferenceMap<String, ClipSpec> armAnimations,
                             ConditionManager conditionManager,
                             ArmorConditions modelProcessor,
                             Object2ReferenceMap<String, ControllerSpec> animationEntries,
                             OrderedStringMap<String, ? extends AbstractTexture> textures,
                             String defaultTextureName, AbstractTexture defaultTexture, ModelResourceBundle modelResourceBundle,
                             ModelSourceFormat sourceFormat, ModelActionProfile actionProfile,
                             SemanticSkeleton semanticSkeleton, HandLocatorProfile handLocatorProfile,
                             @org.jetbrains.annotations.Nullable String modelId,
                             @org.jetbrains.annotations.Nullable ActionCatalog actionCatalog,
                             @org.jetbrains.annotations.Nullable ActionBindingTable actionBindingTable,
                             @org.jetbrains.annotations.Nullable ActionAvailabilityReport actionAvailabilityReport,
                             @org.jetbrains.annotations.Nullable com.micaftic.morpher.client.model.core.CpmRuntimeTemplate cpmRuntimeTemplate) {
        this.mainModel = mainModel;
        this.armModel = armModel;
        this.mainAnimations = mainAnimations;
        this.armAnimations = armAnimations;
        // 解码上限按来源选：本机模型 localProfile()（在 localYsm() 之上放宽表达式体量），
        // 网络/P2P（模型 id 带 peer: 前缀）peer()。开关在 AnimationDecodeLimitsPolicy 里。
        var decodeLimits = AnimationDecodeLimitsPolicy.limitsForModelId(modelId);
        // YSM 原版 ExpressionSet.MAIN 把「除 fp_arm 外的所有 animation 文件」放进同一个库
        // （main/arm/extra/tac/slashblade/parcool/swem/tlm/carryon），控制器里引用的片段名因此能跨文件
        // 解析。这里按同一语义给控制器编译用的库单独建一个合并 map：main 文件优先，其余文件按
        // animations 的插入顺序补充，同名冲突保留 main 并 warn 一次。
        // getMainAnimations() 的返回语义（按文件分组的 main 集合）保持不变，动作解析不受影响；
        // armAnimations / armAnimationLibrary 也不动。
        var controllerAnimations = mergeYsmMainAnimationFiles("ysm:main", mainAnimations, modelId);
        var controllerManagedActions = HostAnimationAssets.findControllerManagedActions(
                animationEntries, controllerAnimations);
        this.mainAnimationLibrary = mainModel != null
                ? HostAnimationAssets.compileLibrary("ysm:main", controllerAnimations,
                HostAnimationAssets.buildSkeleton(mainModel), HostAnimationAssets.buildBindPose(mainModel),
                decodeLimits, controllerManagedActions, modelId)
                : null;
        this.armAnimationLibrary = armModel != null
                ? HostAnimationAssets.compileLibrary("ysm:arm", armAnimations,
                HostAnimationAssets.buildSkeleton(armModel), HostAnimationAssets.buildBindPose(armModel),
                decodeLimits, Set.of(), modelId)
                : null;
        this.conditionManager = conditionManager;
        this.animationEntries = animationEntries;
        // YSM 原生发丝 / 丝带物理（ribbonphy_*、v.L*）在 SPM 里不计算，相关骨骼停在绑定姿态。
        // 装配完成后扫一次已解析的表达式文本，按模型去重打一条 [SM-ANIM] 日志，让这个降级可见；
        // 顺带报出「控制器引用了 hair_physics 这类物理专用 clip 但包里没定义」的情况。
        com.micaftic.morpher.client.core.YsmNativePhysicsLog.reportAssembly(
                modelId, controllerAnimations, armAnimations, animationEntries);
        this.modelProcessor = modelProcessor;
        this.textures = textures;
        this.defaultTextureName = defaultTextureName;
        this.defaultTexture = defaultTexture;
        this.sourceFormat = sourceFormat;
        this.actionProfile = actionProfile;
        this.semanticSkeleton = semanticSkeleton;
        this.handLocatorProfile = handLocatorProfile;
        this.coreClipRuntime = findCoreClipRuntime(mainAnimations);
        this.cpmRuntimeTemplate = cpmRuntimeTemplate;
        this.fallFlyingPitchHandledByAnimation = detectsFallFlyingRootRotation(mainModel, mainAnimations);
        this.ridingAnimationPlan = RidingAnimationPlan.analyze(action -> {
            ClipSpec animation = mainAnimations.get(action);
            return animation != null ? animation
                    : BedrockAnimationMapping.findByAction(mainAnimations, action);
        });
        this.actionCatalog = actionCatalog != null ? actionCatalog : ActionCatalog.defaultCatalog();
        this.actionBindingTable = actionBindingTable != null ? actionBindingTable : ActionBindingTable.empty();
        if (actionAvailabilityReport != null) {
            this.actionAvailabilityReport = actionAvailabilityReport;
        } else {
            String safeModelId = (modelId == null || modelId.isEmpty()) ? "unknown" : modelId;
            this.actionAvailabilityReport = new ActionResolver(this.actionCatalog)
                    .inspect(safeModelId, toActionFormatKind(sourceFormat), this.actionBindingTable,
                            ActionPerspective.THIRD_PERSON);
        }
        this.playerControllerInstaller = UnifiedPlayerActionController.buildControllers(this, modelResourceBundle);
        this.armControllerInstaller = FirstPersonArmAnimationController.buildControllers(this, modelResourceBundle);
        this.maidControllerInstaller = (actionProfile == ModelActionProfile.VANILLA_HUMANOID
                || actionProfile == ModelActionProfile.CPM_LEGACY
                || actionProfile == ModelActionProfile.CPM_REMAKE)
                ? null : TouhouLittleMaidClientCompat.buildControllers(this, modelResourceBundle);
    }

    /** YSM 主动画文件名：{@code ExpressionSet.MAIN} 里优先级最高的那个 animation 文件。 */
    private static final String YSM_MAIN_ANIMATION_FILE = "main";

    private static final int REPORTED_MERGE_CONFLICTS_LIMIT = 8192;
    private static final java.util.Set<String> REPORTED_MERGE_CONFLICTS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 为「控制器编译用的主库」构建 YSM {@code ExpressionSet.MAIN} 语义的合并 map。
     *
     * <p>YSM 原版把<b>除 {@code fp_arm} 外的所有 animation 文件</b>放进同一个库，控制器条目里的片段名
     * 因此可以解析到 {@code arm} / {@code extra} / {@code tac} / {@code slashblade} / {@code parcool} /
     * {@code swem} / {@code tlm} / {@code carryon} 里的片段（triage 报告 6.1 的 E1 定论）。
     * 宿主侧这些文件在 {@code ModelAssemblyFactory} 里已经被拍平进同一个 map，但拍平用的是
     * {@code putAll}，后出现的文件会<b>反向覆盖</b> {@code main} 的同名片段——语义正好相反。</p>
     *
     * <p>因此这里按「{@code main} 文件优先，其余文件按插入顺序补充」重建一次，只用于
     * {@code mainAnimationLibrary} 的编译；{@link #getMainAnimations()} 的返回语义（按文件分组的
     * main 集合）保持不变，动作解析与别名解析不受影响。同名冲突保留 {@code main} 并向日志报一次
     * （每个模型 + 片段名只报一次），因为这种冲突在 YSM 里同样是「一个名字只能解析成一个片段」。</p>
     */
    static Object2ReferenceMap<String, ClipSpec> mergeYsmMainAnimationFiles(
            String identity,
            Object2ReferenceMap<String, ClipSpec> animations,
            @org.jetbrains.annotations.Nullable String modelId) {
        if (animations == null || animations.size() < 2) {
            return animations;
        }
        Object2ReferenceMap<String, ClipSpec> merged = new Object2ReferenceLinkedOpenHashMap<>(animations.size() * 2);
        // 第一遍：main 文件的片段（无论如何先占位，后续文件不得覆盖）。
        for (java.util.Map.Entry<String, ClipSpec> entry : animations.entrySet()) {
            ClipSpec clip = entry.getValue();
            if (clip != null && YSM_MAIN_ANIMATION_FILE.equals(clip.sourceKey())) {
                merged.put(entry.getKey(), clip);
            }
        }
        // 第二遍：其余文件（arm / extra / tac / … / 别名 / 预设）按 animations 的插入顺序补充。
        for (java.util.Map.Entry<String, ClipSpec> entry : animations.entrySet()) {
            ClipSpec clip = entry.getValue();
            if (clip == null || YSM_MAIN_ANIMATION_FILE.equals(clip.sourceKey())) {
                continue;
            }
            ClipSpec existing = merged.get(entry.getKey());
            if (existing != null) {
                reportMergeConflict(identity, modelId, entry.getKey(), existing, clip);
                continue;
            }
            merged.put(entry.getKey(), clip);
        }
        return merged;
    }

    private static void reportMergeConflict(String identity,
                                            @org.jetbrains.annotations.Nullable String modelId,
                                            String clipName,
                                            ClipSpec kept,
                                            ClipSpec dropped) {
        String dedupeKey = identity + '\u0000' + (modelId == null ? "" : modelId) + '\u0000' + clipName;
        if (REPORTED_MERGE_CONFLICTS.size() > REPORTED_MERGE_CONFLICTS_LIMIT) {
            REPORTED_MERGE_CONFLICTS.clear();
        }
        if (!REPORTED_MERGE_CONFLICTS.add(dedupeKey)) {
            return;
        }
        com.micaftic.morpher.YesSteveModel.LOGGER.warn(
                "[SM-ANIM] Animation '{}' is declared in several animation files of '{}'; keeping the '{}' "
                        + "definition and ignoring the '{}' one (YSM ExpressionSet.MAIN resolves one clip per name)",
                clipName, modelId == null ? identity : modelId, fileOf(kept), fileOf(dropped));
    }

    private static String fileOf(ClipSpec clip) {
        String source = clip == null ? null : clip.sourceKey();
        return source == null || source.isBlank() ? "alias/preset" : source;
    }

    private static @org.jetbrains.annotations.Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime findCoreClipRuntime(
            Object2ReferenceMap<String, ClipSpec> mainAnimations) {
        if (mainAnimations == null || mainAnimations.isEmpty()) {
            return null;
        }
        for (ClipSpec clip : mainAnimations.values()) {
            if (clip != null && clip.coreRuntime() != null) {
                return clip.coreRuntime();
            }
        }
        return null;
    }

    public @org.jetbrains.annotations.Nullable com.micaftic.morpher.client.model.core.CoreClipRuntime getCoreClipRuntime() {
        return this.coreClipRuntime;
    }

    public BuiltModel getMainModel() {
        return this.mainModel;
    }

    public BuiltModel getArmModel() {
        return this.armModel;
    }

    public Object2ReferenceMap<String, ClipSpec> getMainAnimations() {
        return this.mainAnimations;
    }

    public Object2ReferenceMap<String, ClipSpec> getArmAnimations() {
        return this.armAnimations;
    }

    public PoseAnimationLibrary getMainAnimationLibrary() {
        return this.mainAnimationLibrary;
    }

    public PoseAnimationLibrary getArmAnimationLibrary() {
        return this.armAnimationLibrary;
    }

    public ConditionManager getConditionManager() {
        return this.conditionManager;
    }

    public ArmorConditions getModelProcessor() {
        return this.modelProcessor;
    }

    public Object2ReferenceMap<String, ControllerSpec> getAnimationEntries() {
        return this.animationEntries;
    }

    public OrderedStringMap<String, ? extends AbstractTexture> getTextures() {
        return this.textures;
    }

    public String getDefaultTextureName() {
        return this.defaultTextureName;
    }

    public AbstractTexture getDefaultTexture() {
        return this.defaultTexture;
    }

    public boolean isImportedPlayerModel() {
        return this.sourceFormat == ModelSourceFormat.BBMODEL
                || this.sourceFormat == ModelSourceFormat.FIGURA_BBMODEL
                || this.sourceFormat == ModelSourceFormat.CPM_LEGACY
                || this.sourceFormat == ModelSourceFormat.CPM_REMAKE;
    }

    public @org.jetbrains.annotations.Nullable com.micaftic.morpher.client.model.core.CpmRuntimeTemplate getCpmRuntimeTemplate() {
        return this.cpmRuntimeTemplate;
    }

    public boolean hasVanillaPoseFallback() {
        return this.actionProfile == ModelActionProfile.HYBRID_AUTHORED_WITH_VANILLA_FALLBACK
                || this.actionProfile == ModelActionProfile.VANILLA_HUMANOID;
    }

    public ModelSourceFormat getSourceFormat() {
        return this.sourceFormat;
    }

    public ModelActionProfile getActionProfile() {
        return this.actionProfile;
    }

    public SemanticSkeleton getSemanticSkeleton() {
        return this.semanticSkeleton;
    }

    public HandLocatorProfile getHandLocatorProfile() {
        return this.handLocatorProfile;
    }

    public boolean isFallFlyingPitchHandledByAnimation() {
        return this.fallFlyingPitchHandledByAnimation;
    }

    public RidingAnimationPlan getRidingAnimationPlan() {
        return this.ridingAnimationPlan;
    }

    public ActionCatalog getActionCatalog() {
        return this.actionCatalog;
    }

    public ActionBindingTable getActionBindingTable() {
        return this.actionBindingTable;
    }

    public ActionAvailabilityReport getActionAvailabilityReport() {
        return this.actionAvailabilityReport;
    }

    private static @org.jetbrains.annotations.Nullable ActionFormatKind toActionFormatKind(
            @org.jetbrains.annotations.Nullable ModelSourceFormat sourceFormat) {
        if (sourceFormat == null) {
            return null;
        }
        return switch (sourceFormat) {
            case YSM_NATIVE, BUILTIN_SAMPLE -> ActionFormatKind.YSM;
            case BBMODEL, CPM_LEGACY, CPM_REMAKE -> ActionFormatKind.BBMODEL;
            case FIGURA_BBMODEL -> ActionFormatKind.FIGURA;
            case UNKNOWN -> null;
        };
    }

    private static boolean detectsFallFlyingRootRotation(BuiltModel model, Object2ReferenceMap<String, ClipSpec> animations) {
        if (model == null || animations == null) {
            return false;
        }
        // Same alias set the glTF pipeline accepts (GltfAnimationController.ELYTRA_FLY). Looking for the
        // literal "elytra_fly" only meant any pack that names the clip elytra / glide / gliding /
        // fall_flying was treated as "the animation does not pitch the body", so the pose stack added
        // its own -(90 + xRot) on top of the authored one: the model appeared to flip or over-rotate.
        ClipSpec animation = animations.get("elytra_fly");
        if (animation == null) {
            for (String alias : ELYTRA_FLY_CLIP_ALIASES) {
                animation = animations.get(alias);
                if (animation != null) {
                    break;
                }
            }
        }
        if (animation != null && pitchesOnBody(model, animation)) {
            return true;
        }
        // 别名片段存在但**自己没有躯干旋转**时不能就此收工：火花 v1.0 的 `elytra_fly` 是个空片段
        // （0 骨），真正的飞行姿势写在 `elytra_fly1` / `elytra_fly2` 里，由 pre_parallel_2 的状态驱动。
        // 所以再扫一遍「名字像飞行的片段」，任意一个在躯干链上写了旋转，就认为作者自己管角度。
        for (var entry : animations.entrySet()) {
            String name = entry.getKey();
            if (name == null || !looksLikeFlightClip(name)) {
                continue;
            }
            ClipSpec candidate = entry.getValue();
            if (candidate != null && pitchesOnBody(model, candidate)) {
                return true;
            }
        }
        return false;
    }

    /** 名字像飞行姿态的片段（elytra / glide / fly / elyfly …）。 */
    private static boolean looksLikeFlightClip(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("ely") || lower.contains("glide") || lower.contains("fly");
    }

    /** 该片段是否在躯干链（根骨 / AllBody / UpBody / Body / Head）上写了旋转。 */
    private static boolean pitchesOnBody(BuiltModel model, ClipSpec animation) {
        if (animation == null || !animation.hasKeyframes()) {
            return false;
        }
        if (animation.isCoreBacked()) {
            for (ModelBone bone : model.bones) {
                if (!animation.drivesBoneRotation(bone.getName())) {
                    continue;
                }
                if (bone.parentIdx < 0 || bone.parentName == null || bone.parentName.isEmpty()
                        || isBodyPitchChainBone(bone.getName())) {
                    return true;
                }
            }
            return false;
        }
        if (animation.raw().boneAnimations == null) {
            return false;
        }
        for (RawYsmModel.RawBoneAnimation boneAnimation : animation.raw().boneAnimations) {
            if (boneAnimation.rotation == null || boneAnimation.rotation.isEmpty()) {
                continue;
            }
            for (ModelBone bone : model.bones) {
                if (!bone.getName().equals(boneAnimation.boneName)) {
                    continue;
                }
                // 只看「根骨」会漏掉把俯仰写在 AllBody/UpBody 上的包（火花 v1.0 的 elytra_fly 就是
                // AllBody: [4,0,-7]），漏判之后原版俯仰会被叠到作者角度上。躯干链上的骨同样算
                // 「动画接管了俯仰」——YSM 原版对这类模型根本不加原版俯仰。
                if (bone.parentIdx < 0 || bone.parentName == null || bone.parentName.isEmpty()
                        || isBodyPitchChainBone(bone.getName())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 躯干链上的骨名（俯仰落在这些骨上，同样视为作者自己控制飞行角度）。 */
    private static boolean isBodyPitchChainBone(String name) {
        if (name == null) {
            return false;
        }
        switch (name.toLowerCase(java.util.Locale.ROOT)) {
            case "allbody":
            case "upbody":
            case "body":
            case "bodys":
            case "torso":
            case "head":
                return true;
            default:
                return false;
        }
    }

    public Consumer<CustomPlayerEntity> getPlayerControllerInstaller() {
        return this.playerControllerInstaller;
    }

    public Consumer<SpmPlayerEntity> getArmControllerInstaller() {
        return this.armControllerInstaller;
    }

    public Object getMaidControllerInstaller() {
        return this.maidControllerInstaller;
    }
}
