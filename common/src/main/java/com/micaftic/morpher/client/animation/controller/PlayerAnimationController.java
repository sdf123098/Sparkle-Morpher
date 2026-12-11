package com.micaftic.morpher.client.animation.controller;

import com.micaftic.morpher.client.action.ActionMainChannelPredicate;
import com.micaftic.morpher.client.animation.FollowAnimationClips;
import com.micaftic.morpher.client.animation.StopAnimationPredicate;
import dev.spm.core.api.action.ActionCatalog;
import dev.spm.core.api.action.ActionChannel;
import com.micaftic.morpher.client.animation.condition.ConditionArmor;
import com.micaftic.morpher.client.animation.predicate.ArmorPredicate;
import com.micaftic.morpher.client.animation.predicate.InteractionHandAnimationPredicate;
import com.micaftic.morpher.client.animation.predicate.ItemHoldAnimationPredicate;
import com.micaftic.morpher.client.animation.predicate.LivingMovementAnimationPredicate;
import com.micaftic.morpher.client.animation.predicate.MainHandHoldPredicate;
import com.micaftic.morpher.client.animation.predicate.NamedAnimationPredicate;
import com.micaftic.morpher.client.animation.predicate.OffHandHoldPredicate;
import com.micaftic.morpher.client.animation.predicate.OffhandAttackAnimationPredicate;
import com.micaftic.morpher.client.animation.predicate.PlayerBaseAnimationPredicate;
import com.micaftic.morpher.client.animation.predicate.PlayerCustomAnimationPredicate;
import com.micaftic.morpher.client.animation.predicate.PlayerIdleAnimationPredicate;
import com.micaftic.morpher.client.core.HostActionPredicate;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostAnimationAssets.ControllerSpec;
import com.micaftic.morpher.client.core.HostControllerSlot;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.entity.IPreviewAnimatable;
import com.micaftic.morpher.client.model.AnimationDataProvider;
import com.micaftic.morpher.client.model.ModelActionProfile;
import com.micaftic.morpher.client.model.ModelResourceBundle;
import com.micaftic.morpher.client.model.ModelSourceFormat;
import com.micaftic.morpher.client.model.PlayerModelBundle;
import com.micaftic.morpher.client.model.processor.ArmorSlotProcessor;
import com.micaftic.morpher.client.model.processor.ControllerSlotBinder;
import com.micaftic.morpher.client.model.processor.ModelProcessor;
import com.micaftic.morpher.client.model.processor.NamedModelProcessor;
import com.micaftic.morpher.client.model.processor.ParallelProcessor;
import com.micaftic.morpher.client.model.processor.ProcessorPipeline;
import com.micaftic.morpher.core.compat.carryon.CarryOnCompat;
import com.micaftic.morpher.core.compat.gun.common.ItemUseAnimationPredicate;
import com.micaftic.morpher.core.compat.parcool.ParcoolCompat;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import net.minecraft.world.entity.EquipmentSlot;
import org.apache.commons.lang3.function.TriFunction;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class PlayerAnimationController {

    private static final ProcessorPipeline<CustomPlayerEntity, PlayerModelBundle> REGISTRY = new ProcessorPipeline<>();

    private static final String PLAYER_PREFIX = "player";

    public static final String CAP_CONTROLLER_KEY = String.format("%s.%s", PLAYER_PREFIX, "cap");

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void registerControllers() {
        registerParallelController("pre_parallel", (animationEntryKey, entity, linkedAnimationName) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, linkedAnimationName != null ? new NamedAnimationPredicate<>(linkedAnimationName) : new StopAnimationPredicate<>()));
        ParcoolCompat.getControllerFactory().ifPresent(controllerFactory -> {
            registerController("parcool", controllerFactory);
        });
        registerController("vehicle", (animationEntryKey, entity) -> new HostControllerSlot(entity, animationEntryKey, 2.0f, new LivingMovementAnimationPredicate()));
        registerSlotController("pre_main", (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new StopAnimationPredicate<>()));
        // The main locomotion slot cross-fades for models that ship authored animation (0.1 s, see
        // AUTHORED_LOCOMOTION_TRANSITION_TICKS) and keeps the historical hard cut for everything else.
        // It used to stay at 0 for every source because a transition made a +0.5 rad arm "bump" visible
        // at the start of every walk. That bump was the straight Euler path of the host sub-step
        // interpolation, not the cross-fade itself: Euler triples are not a vector space, so a linear
        // blend between two stepped poses leaves the actual rotation between its endpoints.
        // HostAnimationProcessor.interpolatedSubStepPose now blends with quaternion nlerp (same arc as
        // the core's PoseRotation.blend), which is what makes the authored fade safe to default on.
        //
        // Any pack or user can still override the value with
        // -Dsm.anim.locomotionTransitionTicks=<ticks>; 0 restores the hard cut exactly.
        registerAuthoredLocomotionController("main", ActionMainChannelPredicate::new);
        registerSlotController("post_main", (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new StopAnimationPredicate<>()));
        registerSlotController("pre_hold", (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new StopAnimationPredicate<>()));
        registerController("hold_offhand", (animationEntryKey, entity) -> new HostControllerSlot(entity, animationEntryKey, 2.0f, new OffHandHoldPredicate()));
        registerController("hold_mainhand", (animationEntryKey, entity) -> new HostControllerSlot(entity, animationEntryKey, 2.0f, new MainHandHoldPredicate()));
        registerSlotController("post_hold", (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new StopAnimationPredicate<>()));
        if (ItemUseAnimationPredicate.isLoaded()) {
            registerController("fire", (animationEntryKey, entity) -> new HostControllerSlot(entity, animationEntryKey, 0.0f, new ItemUseAnimationPredicate()));
        }
        registerSlotController("pre_swing", (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new StopAnimationPredicate<>()));
        registerController("swing", (animationEntryKey, entity) -> new HostControllerSlot(entity, animationEntryKey, 0.0f, new ItemHoldAnimationPredicate()));
        registerSlotController("post_swing", (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new StopAnimationPredicate<>()));
        registerSlotController("pre_use", (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new StopAnimationPredicate<>()));
        registerController("use", (animationEntryKey, entity) -> new HostControllerSlot(entity, animationEntryKey, 2.0f, new InteractionHandAnimationPredicate()));
        registerSlotController("post_use", (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new StopAnimationPredicate<>()));
        registerController("passenger", (animationEntryKey, entity) -> new HostControllerSlot(entity, animationEntryKey, 2.0f, new OffhandAttackAnimationPredicate()));
        CarryOnCompat.getControllerFactory().ifPresent(controllerFactory -> registerController("carry_on", controllerFactory));
        registerController("cap", (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new PlayerBaseAnimationPredicate()));
        registerController("gui_hover", true, (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new PlayerCustomAnimationPredicate()));
        registerController("gui_focus", true, (animationEntryKey, entity) -> new HostControllerSlot<>(entity, animationEntryKey, 0.0f, new PlayerIdleAnimationPredicate()));
        registerAuthoredParallelController("parallel");
        registerArmorController("armor", (animationEntryKey, entity, equipmentSlot) -> new HostControllerSlot(entity, animationEntryKey, 0.0f, new ArmorPredicate(equipmentSlot)));
        registerFollowAnimationController();
    }

    /**
     * Permanent slot for the pack's detached-follower integrator clip ({@code follow_animation}).
     *
     * <p>These clips are never referenced by a controller: YSM plays them continuously, and they are the
     * only writer of the {@code v.follow_*} targets that place world-anchored parts (临战爱丽丝's
     * 扫地机器人, and every pack built from the same template). Nothing else in the host can reach such a
     * clip, so without this slot the follower's position expression reads {@code v.follow_* == 0} and the
     * part parks near the world origin instead of following the player.</p>
     *
     * <p>The slot is created only when the pack actually ships such a clip, so ordinary packs get no
     * extra member slot and no extra per-frame command.</p>
     */
    private static void registerFollowAnimationController() {
        REGISTRY.register((modelData, resourceBundle) -> {
            Object2ReferenceMap<String, ClipSpec> animations = PlayerAnimationDataProvider.INSTANCE
                    .getAnimations(modelData, resourceBundle);
            String clip = FollowAnimationClips.pick(animations == null ? null : animations.keySet());
            if (clip == null) {
                return (entity, consumer) -> {
                };
            }
            String slotName = String.format("%s.follow_animation", PLAYER_PREFIX);
            java.util.Set<String> drivenBones = new java.util.LinkedHashSet<>();
            var rawClip = animations.get(clip) == null ? null : animations.get(clip).raw();
            if (rawClip != null && rawClip.boneAnimations != null) {
                for (var bone : rawClip.boneAnimations) {
                    if (bone != null && bone.boneName != null && !bone.boneName.isBlank()) {
                        drivenBones.add(bone.boneName);
                    }
                }
            }
            return (entity, consumer) -> consumer.accept(new FollowClampSlot(
                    entity, slotName, new NamedAnimationPredicate<>(clip), drivenBones));
        });
    }

    /** System property that overrides the locomotion cross-fade length, in ticks, for every source. */
    public static final String LOCOMOTION_TRANSITION_PROPERTY = "sm.anim.locomotionTransitionTicks";

    /** 0.1 s at 20 ticks/s: the shortest fade that still hides the idle <-> walk pose step. */
    public static final float AUTHORED_LOCOMOTION_TRANSITION_TICKS = 2.0f;

    /**
     * Whether a model's locomotion slots cross-fade by default.
     *
     * <p>Only sources that carry authored animation (YSM native packs, Blockbench models, Figura
     * models) have two authored poses worth fading between. {@code VANILLA_HUMANOID} poses come from
     * the host vanilla pose stack, so a cross-fade there would blend two poses that were never authored
     * as a state pair — it stays on the hard cut. {@code BUILTIN_SAMPLE} / {@code UNKNOWN} stay on the
     * hard cut as well: they are host-generated or unidentified, and the property can still force a
     * value for them.</p>
     */
    static boolean defaultsToAuthoredLocomotionTransition(ModelSourceFormat sourceFormat, ModelActionProfile actionProfile) {
        if (actionProfile == ModelActionProfile.VANILLA_HUMANOID) {
            return false;
        }
        if (sourceFormat == null) {
            return false;
        }
        return switch (sourceFormat) {
            case YSM_NATIVE, BBMODEL, FIGURA_BBMODEL -> true;
            case BUILTIN_SAMPLE, UNKNOWN -> false;
        };
    }

    /**
     * Cross-fade length for the main/parallel locomotion slots, in ticks. 0 keeps the historical hard
     * cut. {@code override} is the raw {@link #LOCOMOTION_TRANSITION_PROPERTY} value: a finite,
     * non-negative number wins over the per-source default (so {@code 0} forces the hard cut), and an
     * absent / blank / unparsable value falls back to the per-source default.
     */
    static float resolveLocomotionTransitionTicks(
            ModelSourceFormat sourceFormat,
            ModelActionProfile actionProfile,
            @Nullable String override) {
        float fallback = defaultsToAuthoredLocomotionTransition(sourceFormat, actionProfile)
                ? AUTHORED_LOCOMOTION_TRANSITION_TICKS
                : 0.0f;
        if (override == null || override.isBlank()) {
            return fallback;
        }
        try {
            float value = Float.parseFloat(override.trim());
            return Float.isFinite(value) && value >= 0.0f ? value : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static float locomotionTransitionTicks(@Nullable PlayerModelBundle model) {
        return resolveLocomotionTransitionTicks(
                model == null ? null : model.getSourceFormat(),
                model == null ? null : model.getActionProfile(),
                System.getProperty(LOCOMOTION_TRANSITION_PROPERTY));
    }

    /**
     * Registers a locomotion slot whose cross-fade length depends on the assembled model's source
     * format. The value is resolved once per model (the pipeline builds the factory per model), not
     * per entity or per frame.
     */
    private static void registerAuthoredLocomotionController(
            String controllerName,
            Supplier<HostActionPredicate<CustomPlayerEntity>> predicateFactory) {
        String controllerKey = String.format("%s.%s", PLAYER_PREFIX, controllerName);
        REGISTRY.register((modelData, resourceBundle) -> {
            float transitionTicks = locomotionTransitionTicks(modelData);
            return (entity, consumer) -> consumer.accept(
                    new HostControllerSlot<>(entity, controllerKey, transitionTicks, predicateFactory.get()));
        });
    }

    /**
     * Same per-source cross-fade rule for the additive parallel slots. {@link ParallelProcessor} keys
     * the slots from the animation entries, so the default has to be baked into the tri-function it
     * receives, which is why this wraps it instead of using {@link #registerParallelController}.
     */
    private static void registerAuthoredParallelController(String slotName) {
        REGISTRY.register((modelData, resourceBundle) -> {
            float transitionTicks = locomotionTransitionTicks(modelData);
            ParallelProcessor<CustomPlayerEntity, PlayerModelBundle> processor = new ParallelProcessor<>(
                    PLAYER_PREFIX, slotName, true, PlayerAnimationDataProvider.INSTANCE,
                    (controllerKey, entity, linkedAnimationName) -> new HostControllerSlot<>(
                            entity, controllerKey, transitionTicks,
                            linkedAnimationName != null
                                    ? new NamedAnimationPredicate<>(linkedAnimationName)
                                    : new StopAnimationPredicate<>(),
                            true));
            return processor.process(modelData, resourceBundle);
        });
    }

    public static java.util.List<ActionChannel> deriveChannelOrder(ActionCatalog catalog) {
        ActionCatalog effective = catalog != null ? catalog : ActionCatalog.defaultCatalog();
        java.util.List<ActionChannel> ordered = new java.util.ArrayList<>();
        for (ActionChannel channel : ActionChannel.values()) {
            if (!effective.channel(channel).isEmpty() && channel != ActionChannel.FIRST_PERSON) {
                ordered.add(channel);
            }
        }
        return java.util.List.copyOf(ordered);
    }

    public static Consumer<CustomPlayerEntity> buildControllers(PlayerModelBundle modelBundle, ModelResourceBundle resourceBundle) {
        REGISTRY.initializeOnce(PlayerAnimationController::registerControllers);
        return REGISTRY.buildAll(modelBundle, resourceBundle);
    }

    public static void registerController(String controllerName, BiFunction<String, CustomPlayerEntity, HostControllerSlot<CustomPlayerEntity>> controllerFactory) {
        registerController(controllerName, false, controllerFactory);
    }

    private static void registerController(String controllerName, boolean guiOnly, BiFunction<String, CustomPlayerEntity, HostControllerSlot<CustomPlayerEntity>> controllerFactory) {
        String controllerKey = String.format("%s.%s", PLAYER_PREFIX, controllerName);
        ModelProcessor<CustomPlayerEntity, PlayerModelBundle> processor = (modelData, resourceBundle) -> (entity, consumer) -> {
            consumer.accept(controllerFactory.apply(controllerKey, entity));
        };
        if (guiOnly) {
            processor = processor.withFilter(entity -> entity instanceof IPreviewAnimatable);
        }
        REGISTRY.register(processor);
    }

    private static void registerSlotController(String slotName, BiFunction<String, CustomPlayerEntity, HostControllerSlot<CustomPlayerEntity>> controllerFactory) {
        REGISTRY.register(new ControllerSlotBinder<>(PLAYER_PREFIX, slotName, PlayerAnimationDataProvider.INSTANCE, controllerFactory));
    }

    private static void registerNamedController(String slotName, String[] requiredAnimations, boolean checkAnimationEntries, BiFunction<String, CustomPlayerEntity, HostControllerSlot<CustomPlayerEntity>> controllerFactory) {
        REGISTRY.register(new NamedModelProcessor<>(PLAYER_PREFIX, slotName, requiredAnimations, checkAnimationEntries, PlayerAnimationDataProvider.INSTANCE, controllerFactory));
    }

    private static void registerParallelController(String slotName, TriFunction<String, CustomPlayerEntity, String, HostControllerSlot<CustomPlayerEntity>> controllerFactory) {
        REGISTRY.register(new ParallelProcessor<>(PLAYER_PREFIX, slotName, true, PlayerAnimationDataProvider.INSTANCE, controllerFactory));
    }

    private static void registerArmorController(String category, TriFunction<String, CustomPlayerEntity, EquipmentSlot, HostControllerSlot<CustomPlayerEntity>> controllerFactory) {
        REGISTRY.register(new ArmorSlotProcessor<>(PLAYER_PREFIX, category, PlayerAnimationDataProvider.INSTANCE, controllerFactory));
    }

    private static class PlayerAnimationDataProvider implements AnimationDataProvider<PlayerModelBundle> {

        public static final PlayerAnimationDataProvider INSTANCE = new PlayerAnimationDataProvider();

        private PlayerAnimationDataProvider() {
        }

        @Override
        public Object2ReferenceMap<String, ControllerSpec> getAnimationEntries(PlayerModelBundle modelBundle, ModelResourceBundle resourceBundle) {
            return modelBundle.getAnimationEntries();
        }

        @Override
        public Object2ReferenceMap<String, ClipSpec> getAnimations(PlayerModelBundle modelBundle, ModelResourceBundle resourceBundle) {
            return modelBundle.getMainAnimations();
        }

        @Override
        public ConditionArmor getConditionArmor(PlayerModelBundle modelBundle, ModelResourceBundle resourceBundle) {
            return modelBundle.getConditionManager().getArmor();
        }
    }
}
