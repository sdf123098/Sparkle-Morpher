package com.micaftic.morpher.client.core;

import com.micaftic.morpher.api.SpmApiRegistry;
import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.audio.AudioPlayerManager;
import com.micaftic.morpher.capability.PlayerCapability;
import com.micaftic.morpher.client.animation.ControllerActionResolver;
import com.micaftic.morpher.client.animation.condition.InnerClassify;
import com.micaftic.morpher.client.animation.controller.UnifiedPlayerActionController;
import com.micaftic.morpher.client.animation.molang.PhysicsManager;
import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;
import com.micaftic.morpher.client.animation.particle.AnimationParticleLocator;
import com.micaftic.morpher.client.compat.touhoulittlemaid.TouhouLittleMaidClientCompat;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.entity.PlayerEntityFrameState;
import com.micaftic.morpher.client.input.InputStateKey;
import com.micaftic.morpher.client.render.BoneIds;
import com.micaftic.morpher.client.render.ModelBoneView;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.client.render.RenderContext;
import com.micaftic.morpher.core.api.attribute.ForgeAttributes;
import com.micaftic.morpher.core.api.item.LanceActionState;
import com.micaftic.morpher.core.api.item.MaceActionState;
import com.micaftic.morpher.core.api.item.TridentActionState;
import com.micaftic.morpher.core.api.item.WeaponActionBridge;
import com.micaftic.morpher.core.api.item.WeaponActionState;
import com.micaftic.morpher.core.api.item.WeaponKind;
import com.micaftic.morpher.core.api.resource.ResourceApi;
import com.micaftic.morpher.core.architectury.platform.Platform;
import com.micaftic.morpher.core.compat.bettercombat.BetterCombatCompat;
import com.micaftic.morpher.core.compat.carryon.CarryOnCompat;
import com.micaftic.morpher.core.compat.cosmeticarmorreworked.CosmeticArmorHelper;
import com.micaftic.morpher.core.compat.create.CreateCompat;
import com.micaftic.morpher.core.compat.curios.CuriosCompat;
import com.micaftic.morpher.core.compat.gun.tacz.TacCompat;
import com.micaftic.morpher.core.compat.immersivemelodies.ImmersiveMelodiesCompat;
import com.micaftic.morpher.core.compat.ironsspellbooks.SpellbooksCompat;
import com.micaftic.morpher.core.compat.parcool.ParcoolCompat;
import com.micaftic.morpher.core.compat.sbackpack.SBackpackCompat;
import com.micaftic.morpher.core.compat.slashblade.SlashBladeCompat;
import com.micaftic.morpher.core.compat.swem.SWEMCompat;
import com.micaftic.morpher.core.compat.touhoulittlemaid.TouhouLittleMaidCompat;
import com.micaftic.morpher.core.config.ConfigPolicies;
import com.micaftic.morpher.mixin.client.ArrowEntityAccessor;
import com.micaftic.morpher.mixin.client.FishingHookAccessor;
import com.micaftic.morpher.mixin.client.ThrowableItemProjectileAccessor;
import com.micaftic.morpher.util.CameraUtil;
import com.micaftic.morpher.util.InputUtil;
import com.micaftic.morpher.util.ParticleEffectUtil;
import com.micaftic.morpher.util.accessors.ProjectileStateAccessor;
import dev.spm.core.scene.CodedControllerCommand;
import dev.spm.core.scene.MolangBindings;
import dev.spm.core.scene.MolangHooks;
import dev.spm.core.scene.MolangValue;
import dev.spm.core.scene.SceneInputs;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrowableItemProjectile;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.boat.AbstractChestBoat;
import net.minecraft.world.entity.vehicle.boat.ChestRaft;
import net.minecraft.world.entity.vehicle.boat.Raft;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Samples immutable {@link SceneInputs} for {@code spm-core} from a live {@link HostActionEvent}
 * and resolves lazy {@link MolangBindings.Call} queries/functions on demand.
 */
public final class HostMolangBindings {

    private static final float BOAT_CHEST_BODY_Z_OFFSET = -0.15f * 16.0f;
    private static final float BOAT_DEFAULT_BODY_Y_OFFSET = 0.0f;
    private static final float BOAT_RAFT_BODY_Y_OFFSET = -((0.8888889f - 1.0f / 3.0f) * 0.5625f * 16.0f + 1.0f);
    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    private static final String[][] CTRL_STATE_ENTRIES = {
            {ControllerActionResolver.DEATH, "ctrl." + ControllerActionResolver.DEATH},
            {ControllerActionResolver.RIPTIDE, "ctrl." + ControllerActionResolver.RIPTIDE},
            {ControllerActionResolver.SLEEP, "ctrl." + ControllerActionResolver.SLEEP},
            {ControllerActionResolver.SWIM, "ctrl." + ControllerActionResolver.SWIM},
            {ControllerActionResolver.CLIMB, "ctrl." + ControllerActionResolver.CLIMB},
            {ControllerActionResolver.CLIMBING, "ctrl." + ControllerActionResolver.CLIMBING},
            {ControllerActionResolver.LADDER_UP, "ctrl." + ControllerActionResolver.LADDER_UP},
            {ControllerActionResolver.LADDER_STILLNESS, "ctrl." + ControllerActionResolver.LADDER_STILLNESS},
            {ControllerActionResolver.LADDER_DOWN, "ctrl." + ControllerActionResolver.LADDER_DOWN},
            {ControllerActionResolver.FLY, "ctrl." + ControllerActionResolver.FLY},
            {ControllerActionResolver.ELYTRA_FLY, "ctrl." + ControllerActionResolver.ELYTRA_FLY},
            {ControllerActionResolver.SWIM_STAND, "ctrl." + ControllerActionResolver.SWIM_STAND},
            {ControllerActionResolver.ATTACKED, "ctrl." + ControllerActionResolver.ATTACKED},
            {ControllerActionResolver.JUMP, "ctrl." + ControllerActionResolver.JUMP},
            {ControllerActionResolver.SNEAK, "ctrl." + ControllerActionResolver.SNEAK},
            {ControllerActionResolver.SNEAKING, "ctrl." + ControllerActionResolver.SNEAKING},
            {ControllerActionResolver.RUN, "ctrl." + ControllerActionResolver.RUN},
            {ControllerActionResolver.WALK, "ctrl." + ControllerActionResolver.WALK},
            {ControllerActionResolver.IDLE, "ctrl." + ControllerActionResolver.IDLE}
    };
    private static final Map<String, EquipmentSlot> SLOT_MAP = Map.of(
            "chest", EquipmentSlot.CHEST,
            "feet", EquipmentSlot.FEET,
            "head", EquipmentSlot.HEAD,
            "legs", EquipmentSlot.LEGS,
            "mainhand", EquipmentSlot.MAINHAND,
            "offhand", EquipmentSlot.OFFHAND,
            // YSM packs spell the same slots several ways; without these ctrl.hold/use('main_hand', …)
            // resolved to no slot and always returned 0, which silently disabled authored conditions.
            "main_hand", EquipmentSlot.MAINHAND,
            "off_hand", EquipmentSlot.OFFHAND
    );

    private static final Map<String, HostMolangSink.VarSampler> EXTRA_VARS = new ConcurrentHashMap<>();
    private static final Map<String, HostMolangSink.VarSampler> DYNAMIC_EXTRA_VARS = new ConcurrentHashMap<>();
    private static final Map<String, MolangValue> STATIC_EXTRA_VALUES = new ConcurrentHashMap<>();
    private static final Map<String, HostMolangSink.FunctionHandler> EXTRA_FUNCTIONS = new ConcurrentHashMap<>();
    private static final List<Consumer<HostMolangSink>> PENDING_REGISTRARS = new CopyOnWriteArrayList<>();
    private static volatile boolean extensionsInitialized = false;
    private static final MolangValue VAL_TRUE = MolangValue.bool(true);
    private static final MolangValue VAL_FALSE = MolangValue.bool(false);
    private static final MolangValue VAL_ZERO = MolangValue.number(0.0);
    private static final MolangValue VAL_ONE = MolangValue.number(1.0);
    private static final MolangValue VAL_TWO = MolangValue.number(2.0);
    private static final MolangValue VAL_THREE = MolangValue.number(3.0);
    private static final MolangValue VAL_FOUR = MolangValue.number(4.0);
    private static final MolangValue VAL_EMPTY_TEXT = MolangValue.text("");
    private static final java.util.concurrent.ConcurrentHashMap<String, String> YSM_ALIAS_KEY_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>(128);

    private HostMolangBindings() {
    }

    public static void registerNamespace(String namespace, Consumer<HostMolangSink> registrar) {
        String prefix = namespace.endsWith(".") ? namespace : namespace + ".";
        HostMolangSink sink = namespaceSink(prefix);
        registrar.accept(sink);
    }

    public static void addLazyExtension(Consumer<HostMolangSink> ctrlRegistrar) {
        PENDING_REGISTRARS.add(ctrlRegistrar);
    }

    private static HostMolangSink namespaceSink(String prefix) {
        return new HostMolangSink() {
            @Override
            public void var(String name, VarSampler sampler) {
                String key = prefix + name.toLowerCase(Locale.ROOT);
                EXTRA_VARS.put(key, sampler);
                STATIC_EXTRA_VALUES.remove(key);
                DYNAMIC_EXTRA_VARS.put(key, sampler);
            }

            @Override
            public void function(String name, FunctionHandler handler) {
                EXTRA_FUNCTIONS.put(prefix + name.toLowerCase(Locale.ROOT), handler);
            }
        };
    }

    private static HostMolangSink compatSink(String prefix, boolean modLoaded) {
        if (modLoaded) {
            return namespaceSink(prefix);
        }
        return new HostMolangSink() {
            @Override
            public void var(String name, VarSampler sampler) {
                String key = prefix + name.toLowerCase(Locale.ROOT);
                EXTRA_VARS.put(key, sampler);
                try {
                    MolangValue constant = sampler.sample(null);
                    if (constant != null && constant != MolangValue.missing()) {
                        STATIC_EXTRA_VALUES.put(key, constant);
                        return;
                    }
                } catch (Throwable ignored) {
                }
                DYNAMIC_EXTRA_VARS.put(key, sampler);
            }

            @Override
            public void function(String name, FunctionHandler handler) {
                EXTRA_FUNCTIONS.put(prefix + name.toLowerCase(Locale.ROOT), handler);
            }
        };
    }

    private static void registerConstantVar(String fullKey, MolangValue value) {
        EXTRA_VARS.put(fullKey, event -> value);
        STATIC_EXTRA_VALUES.put(fullKey, value);
    }

    private static void ensureExtensionsInitialized() {
        if (!extensionsInitialized) {
            synchronized (HostMolangBindings.class) {
                if (!extensionsInitialized) {
                    HostMolangSink ctrlSink = namespaceSink("ctrl.");
                    HostMolangSink tlmSink = compatSink("tlm.", TouhouLittleMaidCompat.isLoaded());
                    HostMolangSink ysmSink = compatSink("ysm.", CuriosCompat.isLoaded());

                    registerBuiltinCompatExtensions(ctrlSink, tlmSink, ysmSink);

                    for (Consumer<HostMolangSink> r : PENDING_REGISTRARS) {
                        r.accept(ctrlSink);
                    }
                    extensionsInitialized = true;
                }
            }
        }
    }

    private static void registerBuiltinCompatExtensions(
            HostMolangSink ctrlSink,
            HostMolangSink tlmSink,
            HostMolangSink ysmSink) {
        ctrlSink.var("playing_extra_animation", event -> {
            if (event.getAnimatable() instanceof CustomPlayerEntity cpe) {
                return (cpe.isModelSwitching()
                        && cpe.getAnimationState(UnifiedPlayerActionController.CAP_CONTROLLER_KEY) != HostPlayState.State.IDLE)
                        ? VAL_TRUE : VAL_FALSE;
            }
            return VAL_FALSE;
        });
        registerConstantVar("ctrl.state_continue", MolangValue.number(2.0));
        registerConstantVar("ctrl.state_stop", MolangValue.number(3.0));
        registerConstantVar("ctrl.state_pause", MolangValue.number(4.0));
        registerConstantVar("ctrl.state_bypass", MolangValue.number(5.0));
        registerConstantVar("ctrl.loop", MolangValue.number(10.0));
        registerConstantVar("ctrl.play_once", MolangValue.number(11.0));
        registerConstantVar("ctrl.hold_on_last_frame", MolangValue.number(12.0));

        CarryOnCompat.registerBindings(compatSink("ctrl.", CarryOnCompat.isLoaded()));
        SpmApiRegistry.registerMolangBindings(compatSink("ext.", true));
        TacCompat.registerControllerFunctions(compatSink("ctrl.", TacCompat.isLoaded()));
        SWEMCompat.registerControllerFunctions(compatSink("ctrl.", SWEMCompat.isLoaded()));
        ParcoolCompat.registerBindings(compatSink("ctrl.", ParcoolCompat.isLoaded()));
        SlashBladeCompat.registerControllerFunctions(compatSink("ctrl.", SlashBladeCompat.isLoaded()));
        SBackpackCompat.registerControllerFunctions(compatSink("ctrl.", SBackpackCompat.isLoaded()));
        CreateCompat.registerCreateFunctions(compatSink("ctrl.", CreateCompat.isLoaded()));
        BetterCombatCompat.registerBindings(compatSink("ctrl.", BetterCombatCompat.isLoaded()));
        ImmersiveMelodiesCompat.registerBindings(compatSink("ctrl.", ImmersiveMelodiesCompat.isLoaded()));
        SpellbooksCompat.registerBindings(compatSink("ctrl.", SpellbooksCompat.isLoaded()));

        TouhouLittleMaidClientCompat.registerMaidAnimStates(tlmSink);
        CuriosCompat.registerCuriosItems(ysmSink);
    }

    public static @Nullable MolangValue sampleExtensionVar(String namespacedKey, @Nullable LivingEntity entity) {
        if (namespacedKey == null || namespacedKey.isEmpty() || entity == null) {
            return null;
        }
        ensureExtensionsInitialized();
        HostMolangSink.VarSampler sampler = EXTRA_VARS.get(namespacedKey.toLowerCase(Locale.ROOT));
        if (sampler == null) {
            return null;
        }
        HostActionEvent<HostAnimatable<LivingEntity>> event = new HostActionEvent<>(
                new SampleAnimatable(entity),
                0.0f,
                0.0f,
                entity.tickCount,
                0.0f,
                0.0f,
                false,
                false,
                new HostEntityModelData());
        return sampler.sample(event);
    }

    private static final class SampleAnimatable extends HostAnimatable<LivingEntity> {
        private static final Identifier DEFAULT_TEXTURE = Identifier.withDefaultNamespace("textures/entity/player/wide/steve.png");

        private SampleAnimatable(LivingEntity entity) {
            super(entity);
        }

        @Override
        public Identifier getTextureLocation() {
            return DEFAULT_TEXTURE;
        }

        @Override
        public boolean isModelReady() {
            return false;
        }

        @Override
        public float getHeightScale() {
            return 1.0f;
        }

        @Override
        public float getWidthScale() {
            return 1.0f;
        }

        @Override
        public void registerAnimationControllers() {
        }

        @Override
        public @Nullable HostAnimationAssets.ClipSpec getAnimation(String name) {
            return null;
        }
    }

    private static double finite(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }

    private static MolangValue safeNumber(double value) {
        return MolangValue.number(finite(value));
    }

    public static SceneInputs buildInputs(
            HostActionEvent<?> event,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            boolean effectsAllowed,
            Map<String, CodedControllerCommand> commands) {
        return buildInputs(event, sampledCalls, effectsAllowed, commands, Map.of());
    }

    public static SceneInputs buildInputs(
            HostActionEvent<?> event,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            boolean effectsAllowed,
            Map<String, CodedControllerCommand> commands,
            Map<dev.spm.core.scene.MolangHooks.Phase, List<MolangValue>> hookArguments) {
        return buildInputs(event, sampledCalls, effectsAllowed, commands, hookArguments, null);
    }

    public static SceneInputs buildInputs(
            HostActionEvent<?> event,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            boolean effectsAllowed,
            Map<String, CodedControllerCommand> commands,
            Map<dev.spm.core.scene.MolangHooks.Phase, List<MolangValue>> hookArguments,
            @Nullable FrameCallCache callCache) {
        ensureExtensionsInitialized();
        Entity entity = event.getAnimatable().getEntity();
        LivingEntity living = entity instanceof LivingEntity le ? le : null;
        Player player = entity instanceof Player p ? p : null;
        Minecraft client = Minecraft.getInstance();
        float partial = event.getPartialTick();
        HostEntityFrameState<?> tracker = event.getAnimatable().getPositionTracker();
        HostEntityModelData modelData = event.getModelData();

        Map<String, Double> queries = new java.util.HashMap<>(64);
        Map<String, MolangValue> values = new java.util.HashMap<>(512);

        boolean preview = CameraUtil.isThirdPersonModel(event.getAnimatable());
        Vec3 pos = entity.getPosition(partial);
        float groundSpeed = tracker.getGroundSpeed(entity, event);
        float verticalSpeed = tracker.getVerticalSpeed(entity);
        long dayTime = entity.level().getDefaultClockTime();

        HostEntityFrameState.MolangTickCache tickCache = tracker.molangTickCache;
        BlockPos blockPos = entity.blockPosition();
        int entityTick = entity.tickCount;
        Object entityLevel = entity.level();
        if (tickCache.worldTick != entityTick
                || tickCache.worldLevel != entityLevel
                || tickCache.blockX != blockPos.getX()
                || tickCache.blockY != blockPos.getY()
                || tickCache.blockZ != blockPos.getZ()) {
            tickCache.worldTick = entityTick;
            tickCache.worldLevel = entityLevel;
            tickCache.blockX = blockPos.getX();
            tickCache.blockY = blockPos.getY();
            tickCache.blockZ = blockPos.getZ();
            tickCache.rainingAt = entity.level().isRainingAt(blockPos);
            tickCache.blockLight = entity.level().getBrightness(LightLayer.BLOCK, blockPos);
            tickCache.skyLight = entity.level().getBrightness(LightLayer.SKY, blockPos);
            tickCache.openAir = isOpenAir(entity);
            tickCache.ladderFacing = living != null ? getLadderFacing(living) : 0;
        }
        Object dimKey = entity.level().dimension();
        if (tickCache.cachedDimension != dimKey || tickCache.dimensionNameVal == null) {
            tickCache.cachedDimension = dimKey;
            tickCache.dimensionNameVal = MolangValue.text(entity.level().dimension().identifier().toString());
        }

        queries.put("actor_count", (double) (client.level != null ? client.level.getEntityCount() : 1));
        queries.put("life_time", finite(event.getAnimatable().getSeekTime() / 20.0));
        queries.put("head_x_rotation", finite(modelData.netHeadYaw));
        queries.put("head_y_rotation", finite(modelData.headPitch));
        queries.put("moon_phase", (double) Math.floorMod(dayTime / 24000L, 8L));
        queries.put("time_of_day", finite((((float) (dayTime + 6000L)) / 24000.0f) % 1.0f));
        queries.put("time_stamp", (double) dayTime);
        queries.put("delta_time", finite(tracker.getTimeDeltaSeconds()));
        queries.put("yaw_speed", RenderContext.isOldHud() ? 0.0 : finite(getYawSpeed(entity)));
        queries.put("cardinal_facing_2d", (double) entity.getDirection().get3DDataValue());
        queries.put("distance_from_camera", finite(client.gameRenderer != null
                ? client.gameRenderer.mainCamera().position().distanceTo(entity.position()) : 0.0));
        queries.put("eye_target_x_rotation", RenderContext.isOldHud() ? 0.0 : finite(entity.getViewXRot(partial)));
        queries.put("eye_target_y_rotation", RenderContext.isOldHud() ? 0.0 : finite(entity.getViewYRot(partial)));
        queries.put("ground_speed", finite(groundSpeed));
        queries.put("modified_distance_moved", finite(living != null ? living.moveDist : 0.0f));
        queries.put("vertical_speed", finite(verticalSpeed));
        queries.put("walk_distance", finite(living != null ? living.moveDist : 0.0f));
        queries.put("has_rider", entity.isVehicle() ? 1.0 : 0.0);
        int cameraType = CameraUtil.getCameraType(event.getAnimatable());
        queries.put("is_first_person", cameraType == CameraType.FIRST_PERSON.ordinal() ? 1.0 : 0.0);
        queries.put("is_in_water", entity.isInWater() ? 1.0 : 0.0);
        queries.put("is_in_water_or_rain", (entity.isInWater() || tickCache.rainingAt) ? 1.0 : 0.0);
        queries.put("is_on_fire", entity.isOnFire() ? 1.0 : 0.0);
        queries.put("is_on_ground", entity.onGround() ? 1.0 : 0.0);
        queries.put("is_riding", entity.isPassenger() ? 1.0 : 0.0);
        queries.put("is_sneaking", (entity.onGround() && entity.getPose() == Pose.CROUCHING) ? 1.0 : 0.0);
        queries.put("is_spectator", entity.isSpectator() ? 1.0 : 0.0);
        queries.put("is_sprinting", entity.isSprinting() ? 1.0 : 0.0);
        queries.put("is_swimming", entity.isSwimming() ? 1.0 : 0.0);

        boolean livingSwinging = false;
        float livingSwingTime = 0.0f;
        float livingAttackTime = 0.0f;
        boolean hasHelmet = false;
        boolean hasChest = false;
        boolean hasLegs = false;
        boolean hasBoots = false;
        if (living != null) {
            queries.put("body_x_rotation", RenderContext.isOldHud() ? 0.0 : finite(Mth.lerp(event.getFrameTime(), living.xRotO, living.getXRot())));
            queries.put("body_y_rotation", RenderContext.isOldHud() ? 0.0 : finite(Mth.wrapDegrees(Mth.lerp(partial, living.yBodyRotO, living.yBodyRot))));
            boolean isLocalCap = !(event.getAnimatable() instanceof PlayerCapability cap) || cap.isLocalPlayerModel();
            float health = isLocalCap ? living.getHealth() : ((PlayerCapability) event.getAnimatable()).getPositionTracker().getHealth();
            float maxHealth = isLocalCap ? living.getMaxHealth() : ((PlayerCapability) event.getAnimatable()).getPositionTracker().getMaxHealth();
            queries.put("health", finite(health));
            queries.put("max_health", finite(maxHealth));
            queries.put("hurt_time", (double) living.hurtTime);
            queries.put("is_eating", living.getUseItem().getUseAnimation() == ItemUseAnimation.EAT ? 1.0 : 0.0);
            queries.put("is_playing_dead", living.isDeadOrDying() ? 1.0 : 0.0);
            queries.put("is_sleeping", living.isSleeping() ? 1.0 : 0.0);
            InteractionHand usedHand = InputStateKey.getUsedItemHand(living);
            boolean usingItem = InputStateKey.isUsingItem(living, usedHand);
            double inUseSeconds = finite(InputStateKey.getTicksUsingItem(living) / 20.0);
            ItemStack useItem = living.getUseItem();
            if (useItem.isEmpty() && usingItem) {
                useItem = living.getItemInHand(usedHand);
            }
            double maxUseSeconds = useItem.isEmpty() ? 0.0 : finite(useItem.getUseDuration(living) / 20.0);
            double remainingUseSeconds = living.isUsingItem()
                    ? finite(living.getUseItemRemainingTicks() / 20.0)
                    : (usingItem ? Math.max(0.0, maxUseSeconds - inUseSeconds) : 0.0);
            queries.put("is_using_item", usingItem ? 1.0 : 0.0);
            queries.put("item_in_use_duration", inUseSeconds);
            queries.put("item_max_use_duration", maxUseSeconds);
            queries.put("item_remaining_use_duration", remainingUseSeconds);
            livingSwinging = isSwinging(event, living);
            livingSwingTime = getSwingTime(event, living);
            livingAttackTime = getAttackTime(event, living);
            queries.put("is_swinging", livingSwinging ? 1.0 : 0.0);
            queries.put("swing_time", livingSwinging ? finite(livingSwingTime / 20.0) : 0.0);
            queries.put("attack_time", finite(livingAttackTime));
            hasHelmet = !CosmeticArmorHelper.getArmorItem(living, EquipmentSlot.HEAD).isEmpty();
            hasChest = !CosmeticArmorHelper.getArmorItem(living, EquipmentSlot.CHEST).isEmpty();
            hasLegs = !CosmeticArmorHelper.getArmorItem(living, EquipmentSlot.LEGS).isEmpty();
            hasBoots = !CosmeticArmorHelper.getArmorItem(living, EquipmentSlot.FEET).isEmpty();
            int armorCount = (hasHelmet ? 1 : 0) + (hasChest ? 1 : 0) + (hasLegs ? 1 : 0) + (hasBoots ? 1 : 0);
            queries.put("equipment_count", (double) armorCount);
        }

        if (player != null) {
            boolean isLocalCap = !(event.getAnimatable() instanceof PlayerCapability cap) || cap.isLocalPlayerModel();
            queries.put("player_level", (double) (isLocalCap ? player.experienceLevel : ((PlayerCapability) event.getAnimatable()).getPositionTracker().getExperienceLevel()));
            boolean isFlying = event.getAnimatable() instanceof PlayerCapability cap ? (isLocalCap ? player.getAbilities().flying : cap.getPositionTracker().isFlying()) : player.getAbilities().flying;
            queries.put("is_jumping", (!isFlying && !player.isPassenger() && !player.onGround() && !player.isInWater()) ? 1.0 : 0.0);
            float dx = (float) -Mth.lerp(partial, player.xo, player.getX());
            float dy = (float) -Mth.lerp(partial, player.yo, player.getY());
            float dz = (float) -Mth.lerp(partial, player.zo, player.getZ());
            float bodyYaw = player.yBodyRotO + (player.yBodyRot - player.yBodyRotO);
            float flap = CoreQuerySampling.capeFlap(dx, dy, dz,
                    Mth.sin(bodyYaw * ((float) Math.PI / 180.0f)),
                    -Mth.cos(bodyYaw * ((float) Math.PI / 180.0f)),
                    Mth.sin(player.moveDist * 6.0f),
                    0.0f,
                    player.isCrouching());
            queries.put("cape_flap_amount", finite(flap));
            if (player instanceof net.minecraft.client.player.AbstractClientPlayer clientPlayer) {
                queries.put("has_cape", (!player.isInvisible() && player.isModelPartShown(PlayerModelPart.CAPE) && clientPlayer.getSkin().cape() != null) ? 1.0 : 0.0);
            } else {
                queries.put("has_cape", 0.0);
            }
        }

        // Vector queries
        values.put("query.position", vectorStruct(pos));
        Vec3 resolvedDelta = tracker.getResolvedPositionDelta(entity);
        values.put("query.position_delta", vectorStruct(resolvedDelta));

        // ysm.* bindings
        values.put("ysm.head_yaw", safeNumber(modelData.netHeadYaw));
        values.put("ysm.head_pitch", safeNumber(modelData.headPitch));
        float moveSpeedFactor = living != null ? living.moveDist : 0.0f;
        float lifeSec = event.getAnimatable().getSeekTime() / 20.0f;
        values.put("ysm.tcos0", safeNumber(Math.cos(lifeSec * 103.2 * Math.PI / 180.0) * Math.min(1.0, moveSpeedFactor * 4.0) * 20.0));
        values.put("ysm.swim_amount", MolangValue.number(living != null && living.isSwimming() ? 1.0 : 0.0));
        values.put("ysm.item_use_normalized", MolangValue.number(living != null && living.isUsingItem() ? 1.0 : 0.0));
        values.put("ysm.map_angle", safeNumber(Math.max(0.0, Math.min(1.0, 1.0 - modelData.headPitch / 45.1))));
        values.put("ysm.is_holding_right", MolangValue.number(living != null && !living.getMainHandItem().isEmpty() ? 1.0 : 0.0));
        values.put("ysm.is_holding_left", MolangValue.number(living != null && !living.getOffhandItem().isEmpty() ? 1.0 : 0.0));
        values.put("ysm.target_x_rotation", safeNumber(modelData.headPitch));
        values.put("ysm.target_y_rotation", safeNumber(modelData.netHeadYaw));
        values.put("ysm.sleep_rotation", MolangValue.number(0.0));
        values.put("ysm.modified_move_speed", safeNumber(moveSpeedFactor * 20.0));
        values.put("ysm.weather", MolangValue.number(entity.level().isThundering() ? 2 : entity.level().isRaining() ? 1 : 0));
        values.put("ysm.dimension_name", tickCache.dimensionNameVal);
        values.put("ysm.fps", safeNumber(client.getFps()));
        values.put("ysm.time_delta", safeNumber(tracker.getTimeDeltaSeconds()));
        values.put("ysm.ground_speed2", safeNumber(groundSpeed));
        if (entity == client.player && client.player != null && client.player.input != null) {
            var move = client.player.input.getMoveVector();
            values.put("ysm.input_vertical", safeNumber(move.y));
            values.put("ysm.input_horizontal", safeNumber(move.x));
        } else {
            values.put("ysm.input_vertical", safeNumber(getYawInterpolation(entity, resolvedDelta, event.getFrameTime())));
            values.put("ysm.input_horizontal", safeNumber(getPitchInterpolation(entity, resolvedDelta, event.getFrameTime())));
        }
        values.put("ysm.person_view", MolangValue.number(cameraType));
        values.put("ysm.rendering_in_paperdoll", RenderContext.isGuiPreview() ? VAL_TRUE : VAL_FALSE);
        values.put("ysm.rendering_in_inventory", preview ? VAL_TRUE : VAL_FALSE);
        values.put("ysm.block_light", MolangValue.number(tickCache.blockLight));
        values.put("ysm.sky_light", MolangValue.number(tickCache.skyLight));
        values.put("ysm.is_passenger", entity.isPassenger() ? VAL_TRUE : VAL_FALSE);
        values.put("ysm.is_sleep", entity.getPose() == Pose.SLEEPING ? VAL_TRUE : VAL_FALSE);
        values.put("ysm.is_sneak", (entity.onGround() && entity.getPose() == Pose.CROUCHING) ? VAL_TRUE : VAL_FALSE);
        values.put("ysm.is_open_air", tickCache.openAir ? VAL_TRUE : VAL_FALSE);
        values.put("ysm.eye_in_water", MolangValue.bool(entity.isUnderWater()));
        values.put("ysm.frozen_ticks", MolangValue.number(entity.getTicksFrozen()));
        values.put("ysm.air_supply", MolangValue.number(entity.getAirSupply()));
        values.put("ysm.delta_movement_length", safeNumber(tracker.getDeltaMovementLength(entity)));

        AbstractBoat boat = getBoat(entity);
        values.put("ysm.boat_left_paddle", MolangValue.bool(boat != null && boat.getPaddleState(AbstractBoat.PADDLE_LEFT)));
        values.put("ysm.boat_right_paddle", MolangValue.bool(boat != null && boat.getPaddleState(AbstractBoat.PADDLE_RIGHT)));
        values.put("ysm.boat_left_rowing_time", safeNumber(boat != null ? -boat.getRowingTime(AbstractBoat.PADDLE_LEFT, partial) : 0.0));
        values.put("ysm.boat_right_rowing_time", safeNumber(boat != null ? -boat.getRowingTime(AbstractBoat.PADDLE_RIGHT, partial) : 0.0));
        values.put("ysm.boat_is_chest", MolangValue.bool(boat instanceof AbstractChestBoat));
        boolean raft = boat instanceof Raft || boat instanceof ChestRaft;
        values.put("ysm.boat_is_raft", MolangValue.bool(raft));
        values.put("ysm.boat_body_offset_y", safeNumber(raft ? BOAT_RAFT_BODY_Y_OFFSET : BOAT_DEFAULT_BODY_Y_OFFSET));
        double bodyOffsetZ = (boat instanceof AbstractChestBoat) ? BOAT_CHEST_BODY_Z_OFFSET : 0.0;
        values.put("ysm.boat_body_offset_z", safeNumber(bodyOffsetZ));
        values.put("ysm.boat_paddle_scale", MolangValue.number(1.0));
        values.put("ysm.boat_chest_passenger_offset", safeNumber(-bodyOffsetZ));

        if (living != null) {
            values.put("ysm.has_helmet", hasHelmet ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.has_chest_plate", hasChest ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.has_leggings", hasLegs ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.has_boots", hasBoots ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.has_mainhand", !CosmeticArmorHelper.getArmorItem(living, EquipmentSlot.MAINHAND).isEmpty() ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.has_offhand", !CosmeticArmorHelper.getArmorItem(living, EquipmentSlot.OFFHAND).isEmpty() ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.has_elytra", !CosmeticArmorHelper.getElytraItem(living).isEmpty() ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.is_riptide", living.isAutoSpinAttack() ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.armor_value", safeNumber(living.getArmorValue()));
            values.put("ysm.hurt_time", safeNumber(living.hurtTime));
            float blinkPhase = (event.currentTick + (Math.abs(living.getUUID().getLeastSignificantBits()) % 10)) % 90.0f;
            values.put("ysm.is_close_eyes", (living.isSleeping() || (blinkPhase > 85.0f && blinkPhase < 90.0f)) ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.on_ladder", living.onClimbable() ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.ladder_facing", MolangValue.number(tickCache.ladderFacing));
            values.put("ysm.arrow_count", MolangValue.number(living.getArrowCount()));
            values.put("ysm.stinger_count", MolangValue.number(living.getStingerCount()));
            if (tickCache.entityTypeVal == null) {
                String entityTypeName = getEntityTypeName(living);
                tickCache.entityTypeName = entityTypeName;
                tickCache.entityTypeVal = MolangValue.text(entityTypeName);
                tickCache.isPlayerType = "player".equals(entityTypeName);
                tickCache.isMaidType = "maid".equals(entityTypeName);
            }
            values.put("ysm.entity_type", tickCache.entityTypeVal);
            values.put("ysm.is_player", tickCache.isPlayerType ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.is_maid", tickCache.isMaidType ? VAL_TRUE : VAL_FALSE);

            boolean isRemotePlayer = (event.getAnimatable() instanceof PlayerCapability cap) && !cap.isLocalPlayerModel();
            values.put("ysm.food_level", safeNumber(isRemotePlayer
                    ? ((PlayerCapability) event.getAnimatable()).getPositionTracker().getFoodLevel()
                    : (player != null ? player.getFoodData().getFoodLevel() : 20)));
            values.put("ysm.xxa", safeNumber(isRemotePlayer
                    ? ((PlayerCapability) event.getAnimatable()).getPositionTracker().getStrafeInput() : living.xxa));
            values.put("ysm.yya", safeNumber(isRemotePlayer
                    ? ((PlayerCapability) event.getAnimatable()).getPositionTracker().getVerticalInput() : living.yya));
            values.put("ysm.zza", safeNumber(isRemotePlayer
                    ? ((PlayerCapability) event.getAnimatable()).getPositionTracker().getForwardInput() : living.zza));

            ItemStack mainHand = living.getItemInHand(InteractionHand.MAIN_HAND);
            ItemStack offHand = living.getItemInHand(InteractionHand.OFF_HAND);
            values.put("ysm.mainhand_charged_crossbow", MolangValue.bool(mainHand.is(Items.CROSSBOW) && CrossbowItem.isCharged(mainHand)));
            values.put("ysm.offhand_charged_crossbow", MolangValue.bool(offHand.is(Items.CROSSBOW) && CrossbowItem.isCharged(offHand)));
            WeaponActionState ws = WeaponActionBridge.get(living, partial);
            values.put("ysm.weapon_type", MolangValue.number(switch (ws.kind()) {
                case TRIDENT -> 1; case LANCE -> 2; case MACE -> 3; case SPEAR -> 4; case NONE -> 0;
            }));
            values.put("ysm.weapon_is_trident", MolangValue.bool(ws.kind() == WeaponKind.TRIDENT));
            values.put("ysm.weapon_is_lance", MolangValue.bool(ws.kind() == WeaponKind.LANCE));
            values.put("ysm.weapon_is_spear", MolangValue.bool(ws.kind() == WeaponKind.SPEAR));
            values.put("ysm.weapon_is_mace", MolangValue.bool(ws.kind() == WeaponKind.MACE));
            values.put("ysm.weapon_attacking", MolangValue.bool(ws.trident().attacking() || ws.lance().jabbing() || ws.lance().lunging() || ws.mace().attacking()));
            values.put("ysm.weapon_using", MolangValue.bool(ws.trident().using() || ws.lance().using()));
            values.put("ysm.weapon_riding", MolangValue.bool(ws.lance().riding() || ws.mace().riding()));
            values.put("ysm.weapon_fall_flying", MolangValue.bool(ws.lance().fallFlying() || ws.mace().fallFlying()));
            values.put("ysm.weapon_speed", safeNumber(ws.speed()));
            values.put("ysm.weapon_attack_ticks", safeNumber(Math.max(ws.trident().attackTicks(), Math.max(ws.lance().attackTicks(), ws.mace().attackTicks()))));
            values.put("ysm.weapon_use_ticks", safeNumber(Math.max(ws.trident().useTicks(), ws.lance().useTicks())));
            TridentActionState trident = ws.trident();
            values.put("ysm.trident_holding", MolangValue.bool(trident.holding()));
            values.put("ysm.trident_using", MolangValue.bool(trident.using()));
            values.put("ysm.trident_throwing", MolangValue.bool(trident.throwing()));
            values.put("ysm.trident_riptide", MolangValue.bool(trident.riptide()));
            values.put("ysm.trident_attack", MolangValue.bool(trident.attacking()));
            values.put("ysm.trident_use_ticks", safeNumber(trident.useTicks()));
            values.put("ysm.trident_attack_ticks", safeNumber(trident.attackTicks()));
            LanceActionState lance = ws.lance();
            values.put("ysm.lance_holding", MolangValue.bool(lance.holding()));
            values.put("ysm.lance_using", MolangValue.bool(lance.using()));
            values.put("ysm.lance_charging", MolangValue.bool(lance.charging()));
            values.put("ysm.lance_jabbing", MolangValue.bool(lance.jabbing()));
            values.put("ysm.lance_lunging", MolangValue.bool(lance.lunging()));
            values.put("ysm.lance_riding", MolangValue.bool(lance.riding()));
            values.put("ysm.lance_riding_charge", MolangValue.bool(lance.ridingCharge()));
            values.put("ysm.lance_fall_flying", MolangValue.bool(lance.fallFlying()));
            values.put("ysm.lance_use_ticks", safeNumber(lance.useTicks()));
            values.put("ysm.lance_attack_ticks", safeNumber(lance.attackTicks()));
            values.put("ysm.lance_speed", safeNumber(lance.speed()));
            values.put("ysm.lance_charge_progress", safeNumber(lance.chargeProgress()));
            MaceActionState mace = ws.mace();
            values.put("ysm.mace_holding", MolangValue.bool(mace.holding()));
            values.put("ysm.mace_falling", MolangValue.bool(mace.falling()));
            values.put("ysm.mace_can_smash", MolangValue.bool(mace.canSmash()));
            values.put("ysm.mace_smashing", MolangValue.bool(mace.smashing()));
            values.put("ysm.mace_wind_bursting", MolangValue.bool(mace.windBursting()));
            values.put("ysm.mace_attacking", MolangValue.bool(mace.attacking()));
            values.put("ysm.mace_riding", MolangValue.bool(mace.riding()));
            values.put("ysm.mace_fall_flying", MolangValue.bool(mace.fallFlying()));
            values.put("ysm.mace_fall_distance", safeNumber(mace.fallDistance()));
            values.put("ysm.mace_vertical_speed", safeNumber(mace.verticalSpeed()));
            values.put("ysm.mace_attack_ticks", safeNumber(mace.attackTicks()));
            values.put("ysm.mace_smash_progress", safeNumber(mace.smashProgress()));

            values.put("ysm.is_fishing", (player != null ? player.fishing != null : TouhouLittleMaidCompat.isMaidSitting(living)) ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.swinging", livingSwinging ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.swing_time", safeNumber(livingSwingTime));
            values.put("ysm.swinging_arm", getSwingingHand(event, living) == InteractionHand.MAIN_HAND ? VAL_ZERO : VAL_ONE);
            values.put("ysm.attack_time", safeNumber(livingAttackTime));
            values.put("ysm.elytra_rot_x", safeNumber(Math.toDegrees(living.elytraAnimationState.getRotX(partial))));
            values.put("ysm.elytra_rot_y", safeNumber(Math.toDegrees(living.elytraAnimationState.getRotY(partial))));
            values.put("ysm.elytra_rot_z", safeNumber(Math.toDegrees(living.elytraAnimationState.getRotZ(partial))));
        }

        if (player != null) {
            values.put("ysm.item_is_charged", (player.getOffhandItem().getItem() instanceof CrossbowItem && CrossbowItem.isCharged(player.getOffhandItem())) ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.has_left_shoulder_parrot", player.getShoulderParrotLeft().isPresent() ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.has_right_shoulder_parrot", player.getShoulderParrotRight().isPresent() ? VAL_TRUE : VAL_FALSE);
            values.put("ysm.left_shoulder_parrot_variant", MolangValue.text(parrotVariant(player.getShoulderParrotLeft())));
            values.put("ysm.right_shoulder_parrot_variant", MolangValue.text(parrotVariant(player.getShoulderParrotRight())));
            if (tickCache.attrTick != entityTick) {
                tickCache.attrTick = entityTick;
                tickCache.attackDamage = player.getAttributeValue(Attributes.ATTACK_DAMAGE);
                tickCache.attackSpeed = player.getAttributeValue(Attributes.ATTACK_SPEED);
                tickCache.attackKnockback = player.getAttributeValue(Attributes.ATTACK_KNOCKBACK);
                tickCache.movementSpeed = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
                tickCache.knockbackResistance = player.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE);
                tickCache.luck = player.getAttributeValue(Attributes.LUCK);
                tickCache.blockReach = ForgeAttributes.getValue(player, ForgeAttributes.blockReach(), 4.5D);
                tickCache.entityReach = ForgeAttributes.getValue(player, ForgeAttributes.entityReach(), 3.0D);
                tickCache.swimSpeed = ForgeAttributes.getValue(player, ForgeAttributes.swimSpeed(), 1.0D);
                tickCache.entityGravity = ForgeAttributes.getValue(player, ForgeAttributes.entityGravity(), 0.08D);
                tickCache.stepHeightAddition = ForgeAttributes.getValue(player, ForgeAttributes.stepHeightAddition(), 0.0D);
                tickCache.nametagDistance = ForgeAttributes.getValue(player, ForgeAttributes.nametagDistance(), 64.0D);
            }
            values.put("ysm.attack_damage", safeNumber(tickCache.attackDamage));
            values.put("ysm.attack_speed", safeNumber(tickCache.attackSpeed));
            values.put("ysm.attack_knockback", safeNumber(tickCache.attackKnockback));
            values.put("ysm.movement_speed", safeNumber(tickCache.movementSpeed));
            values.put("ysm.knockback_resistance", safeNumber(tickCache.knockbackResistance));
            values.put("ysm.luck", safeNumber(tickCache.luck));
            values.put("ysm.block_reach", safeNumber(tickCache.blockReach));
            values.put("ysm.entity_reach", safeNumber(tickCache.entityReach));
            values.put("ysm.swim_speed", safeNumber(tickCache.swimSpeed));
            values.put("ysm.entity_gravity", safeNumber(tickCache.entityGravity));
            values.put("ysm.step_height_addition", safeNumber(tickCache.stepHeightAddition));
            values.put("ysm.nametag_distance", safeNumber(tickCache.nametagDistance));
            boolean shieldCooldown = event.getAnimatable() instanceof PlayerCapability cap && cap.getPositionTracker().isShieldBlocking();
            values.put("ysm.in_shield_block_cooldown", shieldCooldown ? VAL_TRUE : VAL_FALSE);
        }

        if (event.getAnimatable() instanceof CustomPlayerEntity customPlayer) {
            String tex = customPlayer.getCurrentTextureName();
            if (tex != null) {
                values.put("ysm.texture_name", MolangValue.text(tex));
            }
            boolean playingExtra = customPlayer.isModelSwitching()
                    && customPlayer.getAnimationState(HostControllerSlot.PLAYER_CAP_CONTROLLER) != HostPlayState.State.IDLE;
            values.put("ctrl.playing_extra_animation", playingExtra ? VAL_TRUE : VAL_FALSE);
        }
        values.put("ysm.first_person_mod_hide", cameraType == CameraType.FIRST_PERSON.ordinal() ? VAL_TRUE : VAL_FALSE);
        if (entity == client.player) {
            if (tickCache.hitTick != entityTick || tickCache.hitTargetIdVal == null) {
                tickCache.hitTick = entityTick;
                String hitId = getHitTargetId(client);
                tickCache.hitTargetIdVal = hitId.isEmpty() ? VAL_EMPTY_TEXT : MolangValue.text(hitId);
            }
            values.put("ysm.hit_target_id", tickCache.hitTargetIdVal);
            values.put("ysm.hit_target_type", VAL_EMPTY_TEXT);
        }
        if (entity instanceof ThrowableItemProjectile tip && tip instanceof ThrowableItemProjectileAccessor accessor) {
            Identifier key = BuiltInRegistries.ITEM.getKey(accessor.invokeGetDefaultItem());
            if (key != null) {
                values.put("ysm.throwable_item", MolangValue.text(key.toString()));
            }
        }
        if (entity instanceof FishingHook hook) {
            Entity hooked = ((FishingHookAccessor) hook).getHookedIn();
            if (hooked != null) {
                Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(hooked.getType());
                if (key != null) {
                    values.put("ysm.hooked_in", MolangValue.text(key.toString()));
                }
            }
            values.put("ysm.is_biting", MolangValue.bool(((FishingHookAccessor) hook).isBiting()));
        }
        if (entity instanceof AbstractArrow arrow && arrow instanceof ProjectileStateAccessor accessor) {
            values.put("ysm.on_ground_time", MolangValue.number(accessor.ysm$getInGroundTime()));
            values.put("ysm.in_ground", MolangValue.bool(accessor.ysm$isInGround()));
            values.put("ysm.is_spectral_arrow", MolangValue.bool(arrow instanceof SpectralArrow));
            values.put("ysm.shoot_item_id", MolangValue.text(accessor.ysm$getOwnerItemId()));
        }

        // ctrl.* state predicates from authoritative ControllerActionResolver.
        // YSM 语义（run = onGround && sprinting，jump = !onGround && !inWater）：
        // 与内置 clip 的步态选择分开解析，避免 RUN_MIN_SPEED / 跳跃 latch 这些宿主收敛补丁
        // 污染作者可见的 ctrl.* 接口。两者共用同一份帧内快照。
        String currentCtrlState = ControllerActionResolver.resolveController(event);
        for (String[] entry : CTRL_STATE_ENTRIES) {
            values.put(entry[1], entry[0].equals(currentCtrlState) ? VAL_TRUE : VAL_FALSE);
        }
        // YSM v2 PlayState constants for player_ctrl_* Molang controller scripts (keep in sync with
        // registerConstantVar above; start at 2 so boolean 0.0/1.0 implicit returns never collide with STOP).
        values.put("ctrl.state_continue", MolangValue.number(2.0));
        values.put("ctrl.state_stop", MolangValue.number(3.0));
        values.put("ctrl.state_pause", MolangValue.number(4.0));
        values.put("ctrl.state_bypass", MolangValue.number(5.0));

        // External compat vars: bulk-copy static constants from unloaded mods, only sample dynamic vars
        if (!STATIC_EXTRA_VALUES.isEmpty()) {
            values.putAll(STATIC_EXTRA_VALUES);
        }
        for (Map.Entry<String, HostMolangSink.VarSampler> entry : DYNAMIC_EXTRA_VARS.entrySet()) {
            try {
                MolangValue v = entry.getValue().sample(event);
                if (v != null && v != MolangValue.missing()) {
                    values.put(entry.getKey(), v);
                }
            } catch (RuntimeException ignored) {
            }
        }

        aliasNamespacedYsmValues(values);

        logCtrlActionDecision(event, living, currentCtrlState, values);

        var syncMode = client.hasSingleplayerServer() ? SceneInputs.SyncMode.LOCAL : SceneInputs.SyncMode.HOST;
        return new SceneInputs(
                queries,
                molangBindings(values, sampledCalls, dynamicHostCalls(event, callCache)),
                effectsAllowed,
                syncMode,
                hookArguments != null ? hookArguments : Map.of(),
                commands);
    }

    /**
     * spm-core 的 {@code MolangBindings} 对 {@code values + calls + dynamicCalls} 的总和有一条硬上限，
     * 越过即在构造时抛 {@code IllegalArgumentException}（26.2 实机表现为 Render Frame 崩在
     * {@code At most 4096 Host bindings}，整张 GUI 卡片面板连同世界一起丢）。
     *
     * <p>{@code values} 一侧由模型与已装兼容模组决定（{@code ysm.*} 会被镜像成
     * {@code query.mod.ysm.*}，条数直接翻倍），Host 无法把它压小；{@code calls} 一侧则随
     * "实参每帧都变" 的 call site 无限增长。这里是最后一道护栏：宁可这一帧少几个预取绑定，
     * 也不让整帧渲染失败。调用方（{@code HostAnimationProcessor.registerKnownCall}）已经在
     * 源头上有了界，这里处理的是两者相加仍越界的边角。</p>
     */
    private static MolangBindings molangBindings(
            Map<String, MolangValue> values,
            Map<MolangBindings.Call, MolangValue> sampledCalls,
            Map<String, MolangBindings.Provider> dynamicCalls) {
        int room = MOLANG_BINDING_BUDGET - values.size() - dynamicCalls.size();
        if (room < 0) {
            room = 0;
        }
        if (sampledCalls.size() <= room) {
            return new MolangBindings(values, sampledCalls, dynamicCalls);
        }
        Map<MolangBindings.Call, MolangValue> trimmed = new java.util.LinkedHashMap<>(Math.max(16, room * 2));
        for (Map.Entry<MolangBindings.Call, MolangValue> entry : sampledCalls.entrySet()) {
            if (trimmed.size() >= room) {
                break;
            }
            trimmed.put(entry.getKey(), entry.getValue());
        }
        if (BINDING_TRIM_REPORTED.compareAndSet(false, true)) {
            YesSteveModel.LOGGER.warn(
                    "[SM-ANIM] host bindings over budget: values={} calls={} dynamic={} -> keptCalls={}",
                    values.size(), sampledCalls.size(), dynamicCalls.size(), trimmed.size());
        }
        return new MolangBindings(values, trimmed, dynamicCalls);
    }

    /** {@code MolangBindings} 的硬上限 4096，留 32 条余量给它自己的内部表。 */
    private static final int MOLANG_BINDING_BUDGET = 4096 - 32;
    private static final java.util.concurrent.atomic.AtomicBoolean BINDING_TRIM_REPORTED =
            new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * One {@code [SM-ACTION]} line per second, under {@code AnimationDebugLog} only.
     *
     * <p>The {@code ctrl.*} facts are the whole contract between the host and an authored controller:
     * a pack's walk state is guarded by {@code ctrl.walk}, and its walk clip's weight by terms such as
     * {@code !ctrl.tac_hold_gun && ctrl.parcool_state == ''}. When a model "does not move while
     * walking", the three causes — the host selected {@code idle}, the state moved but a weight term
     * the host supplies reads false, or the clip itself has no live channels — are indistinguishable
     * from the picture, and this line separates them without a debugger attached.</p>
     */
    private static void logCtrlActionDecision(HostActionEvent<?> event, @Nullable LivingEntity living,
                                              String controllerState, Map<String, MolangValue> values) {
        if (living == null || (living.tickCount % 20) != 0) {
            return;
        }
        if (!com.micaftic.morpher.core.config.ConfigPolicies.diagnostics().animationDebugLog()) {
            return;
        }
        com.micaftic.morpher.YesSteveModel.LOGGER.info(
                "[SM-ACTION] entity={} ctrl={} parcool={} tac_gun={} onGround={} sprint={} "
                        + "groundSpeed={} moving={}",
                living.getId(), controllerState,
                values.getOrDefault("ctrl.parcool_state", MolangValue.missing()),
                values.getOrDefault("ctrl.tac_hold_gun", MolangValue.missing()),
                living.onGround(), living.isSprinting(),
                event.getAnimatable().getPositionTracker().getGroundSpeed(living, event),
                living.walkAnimation.speed(0.0f));
    }

    /**
     * Calls the core may resolve through {@link MolangBindings#dynamicCalls} instead of raising
     * {@code UNKNOWN_FUNCTION} and making the host re-evaluate the whole frame.
     *
     * <p>Only the Bedrock-namespaced physics filters qualify. Their argument list carries
     * {@code ysm.head_yaw}, which changes every frame, and {@link MolangBindings.Call} equality
     * includes the evaluated arguments — so the retry path missed on every single frame (台架实测：
     * 300 帧 → 302 次尝试）。 Provider 返回的值与重试路径完全一致，消失的只是那次白跑的全帧求值。</p>
     *
     * <p>{@code occurrence} 传 {@code -1}：解析只用名字、参数和 controller scope，而动画时间线的
     * occurrence 可能超过 {@code Call} 允许的 4096 上界。</p>
     */
    private static Map<String, MolangBindings.Provider> dynamicHostCalls(
            HostActionEvent<?> event,
            @Nullable FrameCallCache callCache) {
        MolangBindings.Provider host = (name, arguments, occurrence, controllerScope) ->
                resolveCall(event, new MolangBindings.Call(name, arguments, -1L, controllerScope), callCache);
        // ctrl.* are pure functions of (event, arguments): they never read the controller scope. Registering
        // them here also fixes the zero-weight diagnostic, which builds its own context without the core's
        // memberScope(controller name) — resolution used to miss on the key, raise UNKNOWN_FUNCTION, and the
        // whole weight expression collapsed to 0 (a state whose weights are `!a&&!b`, `a`, `b` reported
        // "every blend weight evaluated to 0", which is arithmetically impossible when it renders fine).
        //
        // One loop over DYNAMIC_HOST_CALLS instead of a hand-written Map.ofEntries: the skip list in
        // HostAnimationProcessor.registerKnownCall reads the same constant, so a call can never end up with
        // neither a key-table slot nor a provider (that state costs 8 whole re-evaluations per frame).
        java.util.Map<String, MolangBindings.Provider> providers = new java.util.HashMap<>(32);
        for (String name : DYNAMIC_HOST_CALLS) {
            providers.put(name, host);
        }
        return providers;
    }

    /**
     * Host calls answered by a {@link MolangBindings.Provider} instead of a pre-sampled
     * {@link MolangBindings.Call} key.
     *
     * <p>Why this list exists: {@code Call}'s equality includes the evaluated arguments, the occurrence
     * index <b>and</b> the controller scope. {@code ysm.bone_pivot_abs('<bone>')} is evaluated once per
     * controller slot — Aly-Deepseek has 26 slots — so its key space is bone × slot × occurrence.
     * Measured 2026-12-14: Aly reaches 3000+ keys, the cross-frame table fills up, every retry then
     * misses on a brand-new key, and the frame burns eight whole re-evaluations before the pose is
     * dropped ({@code [SM-PHASE] attempts=8 steps=0}). A provider is keyed by the normalized name
     * only, so it answers no matter how the arguments or the scope move.</p>
     *
     * <p>{@code HostAnimationProcessor.registerKnownCall} refuses to register these names, so they
     * never take a slot in the cross-frame table and can never push
     * {@code values + calls + dynamicCalls} over spm-core's 4096 cap.</p>
     */
    public static final java.util.Set<String> DYNAMIC_HOST_CALLS = java.util.Set.of(
            // Per-bone queries: argument is a bone name, evaluated once per controller slot.
            "ysm.equipped_enchantment_level",
            "ysm.bone_pivot_abs", "ysm.bone_rot", "ysm.bone_pos", "ysm.bone_scale",
            // World/block/biome/equipment/input queries: arguments vary by position, slot or scope, so
            // answering via Provider backed by FrameCallCache avoids multi-attempt frame drops and 4096 bloat.
            "ysm.relative_block_name", "ysm.relative_block_name_any",
            "query.relative_block_has_all_tags", "query.relative_block_has_any_tag",
            "query.biome_has_all_tags", "query.biome_has_any_tag",
            "query.is_item_name_any", "query.equipped_item_all_tags", "query.equipped_item_any_tag",
            "query.max_durability", "query.remaining_durability", "query.rotation_to_camera",
            "query.get_equipped_item_name", "ysm.get_equipped_item_name",
            "ysm.effect_level", "ysm.keyboard", "ysm.mouse", "ysm.mod_version",
            "query.position", "query.position_delta",
            // Physics filters: their argument list carries a per-frame scalar, so the key never repeats.
            "query.mod.ysm.first_order", "query.mod.ysm.second_order",
            // Side-effect calls: the core stamps occurrence (effect queue position) into Call, so the
            // exact key changes with every particle already queued in the same controller scope.
            // The provider returns true without dispatching; dispatch still happens once, only after
            // the frame commits, from EffectCommand. This removes the 8 whole-frame re-evaluations.
            "ysm.play_sound", "ysm.stop_sound", "ysm.stop_all_sounds",
            "ysm.particle", "ysm.abs_particle",
            // Debug / optional-compat calls: never carry frame-scoped state, so answer via Provider
            // instead of burning retries or filling the exact Call table.
            "query.debug_output",
            "ysm.has_any_curios", "query.mod.ysm.has_any_curios",
            // ctrl.*: pure functions of (event, arguments), scope-independent.
            "ctrl.hold", "ctrl.use", "ctrl.swing", "ctrl.armor", "ctrl.ride");

    /** Whether {@code normalizedName} is answered by a provider (see {@link #DYNAMIC_HOST_CALLS}). */
    public static boolean isDynamicHostCall(String normalizedName) {
        return normalizedName != null && DYNAMIC_HOST_CALLS.contains(normalizedName);
    }

    /**
     * Mirrors every {@code ysm.*} host variable under {@code query.mod.ysm.*}.
     *
     * <p>YSM packs reach the same host values through two spellings: the short {@code ysm.head_yaw}
     * and the Bedrock mod-namespace form {@code query.mod.ysm.head_yaw}. Both appear in one pack and
     * even in one clip (莉奈娅's {@code parallel0} writes {@code ysm.head_yaw} for most eye bones and
     * {@code query.mod.ysm.*} for the pupil bones), so an unresolved long form silently pins those
     * bones at zero. Aliasing keeps one source of truth: the {@code ysm.*} entry that
     * {@link #buildInputs} just computed.</p>
     */
    private static void aliasNamespacedYsmValues(Map<String, MolangValue> values) {
        if (values.isEmpty()) {
            return;
        }
        List<Map.Entry<String, MolangValue>> shortForms = null;
        for (Map.Entry<String, MolangValue> entry : values.entrySet()) {
            if (entry.getKey().startsWith(NAMESPACED_YSM_SOURCE_PREFIX)) {
                if (shortForms == null) {
                    shortForms = new java.util.ArrayList<>(96);
                }
                shortForms.add(entry);
            }
        }
        if (shortForms == null) {
            return;
        }
        for (int i = 0, n = shortForms.size(); i < n; i++) {
            Map.Entry<String, MolangValue> entry = shortForms.get(i);
            String key = entry.getKey();
            String alias = YSM_ALIAS_KEY_CACHE.computeIfAbsent(key,
                    k -> NAMESPACED_YSM_ALIAS_PREFIX + k.substring(NAMESPACED_YSM_SOURCE_PREFIX.length()));
            values.putIfAbsent(alias, entry.getValue());
        }
    }

    /** Host values are authored as {@code ysm.<name>}; spm-core resolves them verbatim. */
    private static final String NAMESPACED_YSM_SOURCE_PREFIX = "ysm.";
    /** The Bedrock namespace spelling a pack may also use for the same value. */
    private static final String NAMESPACED_YSM_ALIAS_PREFIX = "query.mod.ysm.";

    /**
     * Per-frame memoizing {@link CoreQueryFunctions.Source} reused across all {@code knownCallRequests}
     * in a single animation frame, eliminating dozens of duplicate equipment/biome/tag scans per frame.
     */
    public static final class FrameCallCache {
        private final @Nullable LivingEntity living;
        private @Nullable CoreQueryFunctions.Source cachedSourceWithTags;
        private @Nullable CoreQueryFunctions.Source cachedSourceNoTags;
        private @Nullable java.util.Set<String> biomeTags;
        private final CoreQueryFunctions.Equipment[] equipmentWithTags = new CoreQueryFunctions.Equipment[CoreQueryFunctions.Slot.values().length];
        private final CoreQueryFunctions.Equipment[] equipmentNoTags = new CoreQueryFunctions.Equipment[CoreQueryFunctions.Slot.values().length];
        private @Nullable java.util.Map<CoreQueryFunctions.BlockPosition, String> blockIds;
        private @Nullable java.util.Map<CoreQueryFunctions.BlockPosition, java.util.Set<String>> blockTags;
        private boolean cameraCached;
        private double cameraPitch;
        private double cameraYaw;
        /**
         * Per-animation {@link PhysicsManager} for the namespace-qualified physics calls
         * ({@code query.mod.ysm.first_order} / {@code query.mod.ysm.second_order}).
         *
         * <p>spm-core implements the <em>short</em> forms ({@code ysm.first_order},
         * {@code ysm.second_order}) itself inside {@code MolangPhysics}, but a pack that writes the
         * Bedrock-namespace form gets a plain "no call" miss instead — 莉奈娅 writes
         * {@code query.mod.ysm.second_order('眼睛yaw', …)} on 20 eye channels, and because an
         * unresolved call aborts the whole frame that model never leaves its bind pose. The host
         * therefore owns the same first/second order filters for the namespaced spelling. The clock
         * is advanced once per frame by {@link HostAnimationProcessor}.</p>
         */
        private @Nullable PhysicsManager physics;

        /**
         * Attaches the per-entity physics domain. Without it the namespaced physics calls degrade to
         * a pass-through of their input (GUI / watch scripts build a cache-less call, see
         * {@link #resolveCall(HostActionEvent, MolangBindings.Call)}).
         */
        public void bindPhysics(@Nullable PhysicsManager manager) {
            this.physics = manager;
        }

        public @Nullable PhysicsManager physics() {
            return this.physics;
        }

        FrameCallCache(@Nullable LivingEntity living) {
            this.living = living;
        }

        private CoreQueryFunctions.Source source(boolean needsItemTags) {
            if (this.living == null) {
                throw new IllegalStateException("No living entity");
            }
            if (!needsItemTags) {
                if (this.cachedSourceNoTags == null) {
                    this.cachedSourceNoTags = createSource(false);
                }
                return this.cachedSourceNoTags;
            }
            if (this.cachedSourceWithTags == null) {
                this.cachedSourceWithTags = createSource(true);
            }
            return this.cachedSourceWithTags;
        }

        private CoreQueryFunctions.Source createSource(boolean needsItemTags) {
            final LivingEntity entity = this.living;
            return new CoreQueryFunctions.Source() {
                @Override
                public java.util.Set<String> biomeTags() {
                    if (FrameCallCache.this.biomeTags == null) {
                        BlockPos bp = entity.blockPosition();
                        if (!entity.level().hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) {
                            FrameCallCache.this.biomeTags = java.util.Set.of();
                        } else {
                            FrameCallCache.this.biomeTags = entity.level().getBiome(bp).tags()
                                    .map(tag -> tag.location().toString())
                                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
                        }
                    }
                    return FrameCallCache.this.biomeTags;
                }

                @Override
                public CoreQueryFunctions.Equipment equipment(CoreQueryFunctions.Slot slot) {
                    int idx = slot.ordinal();
                    CoreQueryFunctions.Equipment[] table = needsItemTags ? equipmentWithTags : equipmentNoTags;
                    CoreQueryFunctions.Equipment cached = table[idx];
                    if (cached != null) {
                        return cached;
                    }
                    if (!needsItemTags && equipmentWithTags[idx] != null) {
                        return equipmentWithTags[idx];
                    }
                    EquipmentSlot target = EquipmentSlot.valueOf(slot.name());
                    ItemStack stack = CosmeticArmorHelper.getArmorItem(entity, target);
                    Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
                    java.util.Set<String> tags = needsItemTags && !stack.isEmpty()
                            ? stack.typeHolder().tags()
                                    .map(tag -> tag.location().toString())
                                    .collect(java.util.stream.Collectors.toUnmodifiableSet())
                            : java.util.Set.of();
                    CoreQueryFunctions.Equipment eq = new CoreQueryFunctions.Equipment(
                            key == null ? "minecraft:air" : key.toString(),
                            stack.isEmpty(),
                            stack.getMaxDamage(),
                            stack.getDamageValue(),
                            tags);
                    table[idx] = eq;
                    return eq;
                }

                @Override
                public java.util.Set<String> blockTags(CoreQueryFunctions.BlockPosition position) {
                    if (blockTags == null) {
                        blockTags = new java.util.HashMap<>(4);
                    }
                    return blockTags.computeIfAbsent(position, p -> {
                        BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
                        if (!entity.level().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                            return java.util.Set.of();
                        }
                        BlockState state = entity.level().getBlockState(pos);
                        return state.typeHolder().tags()
                                .map(tag -> tag.location().toString())
                                .collect(java.util.stream.Collectors.toUnmodifiableSet());
                    });
                }

                @Override
                public String blockId(CoreQueryFunctions.BlockPosition position) {
                    if (blockIds == null) {
                        blockIds = new java.util.HashMap<>(4);
                    }
                    if (blockIds.containsKey(position)) {
                        return blockIds.get(position);
                    }
                    BlockPos pos = new BlockPos(position.x(), position.y(), position.z());
                    String resolved = null;
                    if (entity.level().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                        BlockState state = entity.level().getBlockState(pos);
                        Identifier key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
                        resolved = key == null ? null : key.toString();
                    }
                    blockIds.put(position, resolved);
                    return resolved;
                }

                @Override
                public double entityX() {
                    return finite(entity.getX());
                }

                @Override
                public double entityY() {
                    return finite(entity.getY());
                }

                @Override
                public double entityZ() {
                    return finite(entity.getZ());
                }

                private void ensureCamera() {
                    if (!cameraCached) {
                        cameraCached = true;
                        Minecraft mc = Minecraft.getInstance();
                        if (mc != null && mc.gameRenderer != null) {
                            cameraPitch = finite(mc.gameRenderer.mainCamera().xRot());
                            cameraYaw = finite(mc.gameRenderer.mainCamera().yRot());
                        }
                    }
                }

                @Override
                public double cameraPitch() {
                    ensureCamera();
                    return cameraPitch;
                }

                @Override
                public double cameraYaw() {
                    ensureCamera();
                    return cameraYaw;
                }
            };
        }
    }

    public static FrameCallCache createCallCache(HostActionEvent<?> event) {
        Entity entity = event.getAnimatable().getEntity();
        return new FrameCallCache(entity instanceof LivingEntity le ? le : null);
    }

    public static MolangValue resolveCall(HostActionEvent<?> event, MolangBindings.Call call) {
        return resolveCall(event, call, null);
    }

    public static MolangValue resolveCall(HostActionEvent<?> event, MolangBindings.Call call, @Nullable FrameCallCache cache) {
        String name = call.name();
        List<MolangValue> args = call.arguments();
        Entity entity = event.getAnimatable().getEntity();
        LivingEntity living = entity instanceof LivingEntity le ? le : null;

        HostMolangSink.FunctionHandler ext = EXTRA_FUNCTIONS.get(name);
        if (ext != null) {
            try {
                MolangValue res = ext.invoke(event, args);
                return res == null ? MolangValue.missing() : res;
            } catch (RuntimeException ignored) {
                return MolangValue.missing();
            }
        }

        if (CoreQueryFunctions.supports(name) && living != null) {
            return resolveCoreQuerySafely(living, call, cache);
        }

        return switch (name) {
            case "query.debug_output", "ysm.has_any_curios", "query.mod.ysm.has_any_curios" ->
                    resolveNoOpHostCall(name);
            case "query.position" -> resolveVectorAxisCall(entity.position(), args);
            case "query.position_delta" -> resolveVectorAxisCall(
                    event.getAnimatable().getPositionTracker().getResolvedPositionDelta(entity), args);
            case "ysm.get_equipped_item_name" -> resolveYsmEquippedItemName(living, args);
            case "ysm.play_sound", "ysm.stop_sound", "ysm.stop_all_sounds", "ysm.particle", "ysm.abs_particle" ->
                    MolangValue.bool(true);
            case "ysm.relative_block_name_any" -> resolveRelativeBlockNameAny(entity, args);
            case "ysm.equipped_enchantment_level" -> resolveEquippedEnchantmentLevel(living, args);
            case "ysm.effect_level" -> resolveEffectLevel(event.getAnimatable(), entity, args);
            case "ysm.mod_version" -> resolveModVersion(args);
            case "ysm.keyboard" -> resolveKeyboard(args);
            case "ysm.mouse" -> resolveMouse(args);
            case "ysm.bone_rot" -> resolveBoneVec(event.getAnimatable(), args, BoneChannel.ROT);
            case "ysm.bone_pos" -> resolveBoneVec(event.getAnimatable(), args, BoneChannel.POS);
            case "ysm.bone_scale" -> resolveBoneVec(event.getAnimatable(), args, BoneChannel.SCALE);
            case "ysm.bone_pivot_abs" -> resolveBoneVec(event.getAnimatable(), args, BoneChannel.PIVOT_ABS);
            // Bedrock namespace spelling of the two physics filters. The short forms (`ysm.first_order`
            // / `ysm.second_order`) are implemented by spm-core's own MolangPhysics and never reach
            // this switch; these two only exist so a pack that writes `query.mod.ysm.*` is not a
            // frame-killing "no call" miss. Arguments are (name, input, response) and
            // (name, input, frequency, damping, response) — same order as PhysicsManager.
            case "query.mod.ysm.first_order" -> resolveNamespacedPhysics(call, cache, false);
            case "query.mod.ysm.second_order" -> resolveNamespacedPhysics(call, cache, true);
            case "ysm.get_root_locator_offset" -> MolangValue.number(0.0);
            case "ysm.dump_equipped_item", "ysm.dump_relative_block" -> MolangValue.missing();
            case "ctrl.armor" -> resolveCtrlArmor(living, args);
            case "ctrl.ride" -> resolveCtrlRide(living, args);
            case "ctrl.hold" -> resolveHandRender(event, living, args, HandTestMode.HOLD);
            case "ctrl.swing" -> resolveHandRender(event, living, args, HandTestMode.SWING);
            case "ctrl.use" -> resolveHandRender(event, living, args, HandTestMode.USE);
            default -> MolangValue.missing();
        };
    }

    /**
     * Thread-safe live {@link CoreQueryFunctions.Source} for animation evaluation on {@code YSMThreadPool}.
     * Avoids {@link MinecraftCoreQueryResolver}'s main-thread check that previously caused every
     * {@code CoreQueryFunctions} call to throw and silently return {@code MolangValue.missing()} off-thread.
     */
    private static MolangValue resolveVectorAxisCall(Vec3 vec, List<MolangValue> args) {
        if (vec == null || args == null || args.isEmpty()) {
            return MolangValue.number(0.0);
        }
        int axis = (int) Math.round(args.getFirst().number());
        return switch (axis) {
            case 0 -> safeNumber(vec.x);
            case 1 -> safeNumber(vec.y);
            case 2 -> safeNumber(vec.z);
            default -> MolangValue.number(0.0);
        };
    }

    /**
     * Resolved no-op fallbacks for host calls that must never abort a frame:
     * <ul>
     *   <li>{@code query.debug_output} (also reached via {@code q.debug_output} after spm-core
     *       normalization): diagnostic hook, returns {@code 0.0} instead of {@code missing}.</li>
     *   <li>{@code ysm.has_any_curios} / {@code query.mod.ysm.has_any_curios}: Curios is absent on
     *       this runtime ({@code CuriosCompat.isLoaded()} is {@code false}), so returns {@code 0.0}.
     *       When {@code EXTRA_FUNCTIONS} holds a live handler for {@code ysm.has_any_curios},
     *       {@link #resolveCall} invokes that handler before reaching this fallback.</li>
     * </ul>
     */
    static MolangValue resolveNoOpHostCall(String name) {
        return switch (name) {
            case "query.debug_output", "ysm.has_any_curios", "query.mod.ysm.has_any_curios" ->
                    MolangValue.number(0.0);
            default -> MolangValue.missing();
        };
    }

    // ---------------------------------------------------------------- namespaced YSM physics

    /**
     * Physics identities are strings inside the pack ({@code '眼睛yaw'}, {@code '胸部垂直'}) but
     * {@link PhysicsManager} keys its filters by {@code int}. Interning keeps the mapping stable
     * across frames (a {@code String.hashCode()} would risk two identities sharing one filter) and
     * costs one map lookup per call.
     */
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> PHYSICS_IDENTITIES =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger PHYSICS_IDENTITY_SEQUENCE =
            new java.util.concurrent.atomic.AtomicInteger();
    /** Bound so a pathological pack cannot grow the intern table without limit. */
    private static final int PHYSICS_IDENTITY_LIMIT = 4096;
    /** Call names whose malformed arguments were already reported (one WARN per name + shape). */
    private static final Set<String> REPORTED_PHYSICS_ARGUMENTS = ConcurrentHashMap.newKeySet();

    private static int physicsIdentity(String identity) {
        Integer known = PHYSICS_IDENTITIES.get(identity);
        if (known != null) {
            return known;
        }
        if (PHYSICS_IDENTITIES.size() >= PHYSICS_IDENTITY_LIMIT) {
            return identity.hashCode();
        }
        return PHYSICS_IDENTITIES.computeIfAbsent(identity, ignored -> PHYSICS_IDENTITY_SEQUENCE.incrementAndGet());
    }

    /**
     * {@code query.mod.ysm.first_order(name, input, response)} /
     * {@code query.mod.ysm.second_order(name, input, frequency, damping, response)}.
     *
     * <p>Degrades exactly like every other unimplemented call: a malformed argument list (missing
     * arguments, no leading string identity, non-finite numbers) yields {@link MolangValue#missing()}
     * and a single WARN per call name. With no physics domain attached (cache-less callers such as the
     * GUI/watch script path) the input passes through unchanged, which keeps the animation readable
     * instead of silently pinning the bone at zero.</p>
     */
    static MolangValue resolveNamespacedPhysics(
            MolangBindings.Call call,
            @Nullable FrameCallCache cache,
            boolean secondOrder) {
        String callName = call.name();
        List<MolangValue> args = call.arguments();
        int required = secondOrder ? 5 : 3;
        if (args == null || args.size() < required) {
            warnPhysicsArguments(callName, args == null ? 0 : args.size(), required);
            return MolangValue.missing();
        }
        if (!(args.getFirst() instanceof MolangValue.TextValue identity) || identity.value().isBlank()) {
            warnPhysicsArguments(callName, args.size(), required);
            return MolangValue.missing();
        }
        double input = args.get(1).number();
        if (!Double.isFinite(input)) {
            warnPhysicsArguments(callName, args.size(), required);
            return MolangValue.missing();
        }
        PhysicsManager manager = cache == null ? null : cache.physics;
        if (manager == null) {
            return MolangValue.number(input);
        }
        int id = physicsIdentity(identity.value());
        if (!secondOrder) {
            double response = args.get(2).number();
            if (!Double.isFinite(response)) {
                warnPhysicsArguments(callName, args.size(), required);
                return MolangValue.missing();
            }
            return MolangValue.number(manager.sampleFirst(id, (float) input, (float) response));
        }
        double frequency = args.get(2).number();
        double damping = args.get(3).number();
        double response = args.get(4).number();
        if (!Double.isFinite(frequency) || !Double.isFinite(damping) || !Double.isFinite(response)) {
            warnPhysicsArguments(callName, args.size(), required);
            return MolangValue.missing();
        }
        return MolangValue.number(manager.sampleSecond(
                id, (float) input, (float) frequency, (float) damping, (float) response));
    }

    private static void warnPhysicsArguments(String callName, int actual, int required) {
        String key = callName + '/' + required;
        if (!REPORTED_PHYSICS_ARGUMENTS.add(key)) {
            return;
        }
        YesSteveModel.LOGGER.warn(
                "[SM-ANIM] {} called with {} argument(s) instead of the expected {}"
                        + " (name, input, {}); the value degrades to missing",
                callName, actual, required,
                required == 5 ? "frequency, damping, response" : "response");
    }

    private static MolangValue resolveCoreQuerySafely(LivingEntity living, MolangBindings.Call call, @Nullable FrameCallCache cache) {
        try {
            boolean needsItemTags = "query.equipped_item_all_tags".equals(call.name())
                    || "query.equipped_item_any_tag".equals(call.name());
            FrameCallCache resolvedCache = cache != null && cache.living == living ? cache : new FrameCallCache(living);
            return CoreQueryFunctions.resolve(call.name(), call.arguments(), resolvedCache.source(needsItemTags));
        } catch (RuntimeException ignored) {
            return MolangValue.missing();
        }
    }

    /**
     * Restores legacy {@code ysm.get_equipped_item_name(hand)} semantics (short item path, {@code "empty"} when empty).
     */
    private static MolangValue resolveYsmEquippedItemName(@Nullable LivingEntity living, List<MolangValue> args) {
        if (living == null || args.isEmpty()) {
            return MolangValue.text("empty");
        }
        String hand = textArg(args, 0);
        ItemStack stack = "off_hand".equals(hand) || "offhand".equals(hand)
                ? living.getOffhandItem()
                : living.getMainHandItem();
        if (stack.isEmpty()) {
            return MolangValue.text("empty");
        }
        Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return MolangValue.text(key == null ? "empty" : key.getPath());
    }

    public static void dispatchEffects(
            HostAnimatable<?> animatable,
            HostActionEvent<?> event,
            AudioPlayerManager entityAudio,
            AudioPlayerManager globalAudio,
            ModelScenePose pose,
            List<dev.spm.core.scene.EffectCommand> effects) {
        Entity entity = animatable.getEntity();
        Minecraft mc = Minecraft.getInstance();
        long particleKey = com.micaftic.morpher.client.animation.particle.AnimationParticleQueue.sampleKey(
                event.getTickCount(), event.getFrameTime());
        for (var effect : effects) {
            if (animatable instanceof com.micaftic.morpher.client.entity.PlayerPreviewEntity
                    && ("particle".equals(effect.kind()) || "ysm.particle".equals(effect.resource())
                    || "ysm.abs_particle".equals(effect.resource()))) continue;
            List<MolangValue> args = effect.arguments();
            if ("sound".equals(effect.kind()) && args.isEmpty()) {
                entityAudio.playSound(animatable, 0, effect.resource(), false, null);
                continue;
            }
            if ("particle".equals(effect.kind()) && args.size() <= 1) {
                String rawResource = effect.resource() == null ? "" : effect.resource();
                String locator = "";
                if (args.size() == 1 && args.get(0) instanceof MolangValue.TextValue textLoc) {
                    locator = textLoc.value();
                }
                if (locator.isEmpty()) {
                    Object locatorObj = effect.parameters().get("locator");
                    if (locatorObj != null) {
                        locator = locatorObj.toString();
                    }
                }
                String particleName = rawResource;
                int sep = rawResource.indexOf(HostAnimationAssets.PARTICLE_LOCATOR_SEPARATOR);
                if (sep >= 0) {
                    particleName = rawResource.substring(0, sep);
                    if (locator.isEmpty()) {
                        locator = rawResource.substring(sep + 1);
                    }
                }
                final String resolvedParticle = particleName;
                if (!resolvedParticle.isBlank() && pose != null && !locator.isEmpty() && entity != null) {
                    pose.animationParticles.enqueue(particleKey, locator, offset -> {
                        Vector3d posVec = new Vector3d(offset.x, offset.y, offset.z);
                        mc.execute(() -> {
                            try {
                                ParticleEffectUtil.spawnAnimationParticle(entity, resolvedParticle, posVec, entity.getRandom());
                            } catch (Exception ignored) {
                            }
                        });
                    });
                }
                continue;
            }
            switch (effect.resource()) {
                case "ysm.play_sound" -> {
                    if (args.size() >= 2 && entity != null) {
                        int soundId = idFromArg(args.get(0));
                        String soundName = textArg(args, 1);
                        int flags = args.size() >= 3 ? (int) args.get(2).number() : 0;
                        float volume = args.size() >= 4 ? (float) args.get(3).number() : 1.0f;
                        float pitch = args.size() >= 5 ? (float) args.get(4).number() : 1.0f;
                        if (!soundName.isBlank() && flags >= 0 && flags <= 7) {
                            AudioPlayerManager mgr = (flags & 2) == 2 ? globalAudio : entityAudio;
                            mgr.playSound(animatable, soundId, soundName, (flags & 1) == 1, instance -> {
                                if (instance != null) {
                                    instance.setVolume(Math.clamp(volume, 0.0f, 1.0f));
                                    instance.setPitch(Math.clamp(pitch, 0.0f, 2.0f));
                                    if ((flags & 4) == 4) {
                                        instance.setLooping(true);
                                    }
                                }
                            });
                        }
                    }
                }
                case "ysm.stop_sound" -> {
                    if (!args.isEmpty()) {
                        int soundId = idFromArg(args.get(0));
                        boolean global = args.size() >= 2 && args.get(1).truth();
                        (global ? globalAudio : entityAudio).stopSound(soundId);
                    }
                }
                case "ysm.stop_all_sounds" -> {
                    boolean global = !args.isEmpty() && args.get(0).truth();
                    (global ? globalAudio : entityAudio).stopAll();
                }
                case "ysm.particle", "ysm.abs_particle" -> {
                    if (entity != null && !args.isEmpty()) {
                        boolean abs = "ysm.abs_particle".equals(effect.resource());
                        mc.execute(() -> {
                            try {
                                ParticleEffectUtil.handleParticle(entity, args, abs, entity.getRandom());
                            } catch (Exception ignored) {
                            }
                        });
                    }
                }
                default -> {
                }
            }
        }
    }

    private enum BoneChannel { ROT, POS, SCALE, PIVOT_ABS }
    private enum HandTestMode { HOLD, SWING, USE }

    private static MolangValue resolveBoneVec(HostAnimatable<?> animatable, List<MolangValue> args, BoneChannel channel) {
        if (args.isEmpty()) return MolangValue.missing();
        String name = textArg(args, 0);
        if (name.isEmpty()) return MolangValue.missing();
        ModelScenePose pose = animatable.getCurrentModel();
        ModelBoneView bone = pose == null ? null : pose.getBone(BoneIds.id(name));
        if (bone == null) return MolangValue.missing();
        return switch (channel) {
            // YSM reports degrees with X/Y negated (ModelBuiltins#boneRotation: -toDegrees(rotX),
            // -toDegrees(rotY), +toDegrees(rotZ)). Models feed the result back into their own
            // integrators, so a sign flip is not cosmetic: Trissy's hair feedback loop
            // (hairdelta_input = -4*(ysm.bone_rot('BackHair_M1').x - v.NewHairSimulator_Pa0))
            // turns a wrong sign into positive feedback and diverges to 1e4 within a second.
            case ROT -> MolangValue.struct(Map.of(
                    "x", safeNumber(-Math.toDegrees(bone.getRotationX())),
                    "y", safeNumber(-Math.toDegrees(bone.getRotationY())),
                    "z", safeNumber(Math.toDegrees(bone.getRotationZ()))));
            case POS -> MolangValue.struct(Map.of(
                    "x", safeNumber(bone.getPositionX()),
                    "y", safeNumber(bone.getPositionY()),
                    "z", safeNumber(bone.getPositionZ())));
            case SCALE -> MolangValue.struct(Map.of(
                    "x", safeNumber(bone.getScaleX()),
                    "y", safeNumber(bone.getScaleY()),
                    "z", safeNumber(bone.getScaleZ())));
            case PIVOT_ABS -> MolangValue.struct(Map.of(
                    "x", safeNumber(bone.getAbsPivotX()),
                    "y", safeNumber(bone.getAbsPivotY()),
                    "z", safeNumber(bone.getAbsPivotZ())));
        };
    }

    private static MolangValue resolveRelativeBlockNameAny(Entity entity, List<MolangValue> args) {
        if (args.size() <= 3) return MolangValue.bool(false);
        double dx = args.get(0).number(), dy = args.get(1).number(), dz = args.get(2).number();
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)
                || Math.abs(dx) > 5.0 || Math.abs(dy) > 5.0 || Math.abs(dz) > 5.0) return MolangValue.missing();
        BlockPos pos = new BlockPos((int) Math.round(entity.getX() + dx - 0.5),
                (int) Math.round(entity.getY() + dy - 0.5),
                (int) Math.round(entity.getZ() + dz - 0.5));
        if (!entity.level().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) return MolangValue.bool(false);
        BlockState state = entity.level().getBlockState(pos);
        Identifier key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (key == null) return MolangValue.bool(false);
        for (int i = 3; i < args.size(); i++) {
            Identifier expected = ResourceApi.parseNative(textArg(args, i));
            if (key.equals(expected)) return MolangValue.bool(true);
        }
        return MolangValue.bool(false);
    }

    private static MolangValue resolveEquippedEnchantmentLevel(@Nullable LivingEntity living, List<MolangValue> args) {
        if (living == null || args.size() < 2) return MolangValue.number(0);
        EquipmentSlot slot = SLOT_MAP.get(textArg(args, 0).toLowerCase(Locale.ENGLISH));
        if (slot == null) return MolangValue.number(0);
        ItemStack stack = CosmeticArmorHelper.getArmorItem(living, slot);
        if (stack.isEmpty()) return MolangValue.number(0);
        int level = 0;
        var registry = living.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        ItemEnchantments enchantments = stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        for (int i = 1; i < args.size(); i++) {
            Identifier id = ResourceApi.parseNative(textArg(args, i));
            if (id != null) {
                Enchantment raw = registry.get(id).map(Holder::value).orElse(null);
                if (raw != null) {
                    level += enchantments.getLevel(Holder.direct(raw));
                }
            }
        }
        return MolangValue.number(level);
    }

    private static MolangValue resolveEffectLevel(HostAnimatable<?> animatable, Entity entity, List<MolangValue> args) {
        int effects = 0;
        for (int i = 0; i < args.size(); i++) {
            Identifier effectId = ResourceApi.parseNative(textArg(args, i));
            if (effectId == null) continue;
            MobEffect mobEffect = BuiltInRegistries.MOB_EFFECT.get(effectId).map(Holder::value).orElse(null);
            if (mobEffect == null) continue;
            Holder<MobEffect> holder = BuiltInRegistries.MOB_EFFECT.wrapAsHolder(mobEffect);
            if (animatable instanceof PlayerCapability cap && !cap.isLocalPlayerModel()) {
                effects += cap.getPositionTracker().getEffectAmplifier(holder);
            } else if (entity instanceof LivingEntity living) {
                MobEffectInstance inst = living.getEffect(holder);
                if (inst != null) effects += inst.getAmplifier() + 1;
            } else if (entity instanceof Arrow arrow) {
                for (MobEffectInstance inst : ((ArrowEntityAccessor) (Object) arrow).getEffects()) {
                    if (inst.getEffect().value() == mobEffect) {
                        effects += inst.getAmplifier() + 1;
                        break;
                    }
                }
            }
        }
        return MolangValue.number(effects);
    }

    private static MolangValue resolveModVersion(List<MolangValue> args) {
        String modid = textArg(args, 0);
        if (modid.isEmpty() || !Platform.isModLoaded(modid)) return MolangValue.missing();
        return MolangValue.text(Platform.getMod(modid).getVersion());
    }

    private static MolangValue resolveKeyboard(List<MolangValue> args) {
        if (!InputUtil.isPlayerReady()) return MolangValue.bool(false);
        for (MolangValue arg : args) {
            int code = (int) arg.number();
            if (code >= 32 && code <= 348 && InputStateKey.keyStates[code]) {
                return MolangValue.bool(true);
            }
        }
        return MolangValue.bool(false);
    }

    private static MolangValue resolveMouse(List<MolangValue> args) {
        if (args.isEmpty() || !InputUtil.isPlayerReady()) return MolangValue.bool(false);
        int code = (int) args.get(0).number();
        return MolangValue.bool(code >= 0 && code <= 7 && InputStateKey.mouseStates[code]);
    }

    private static MolangValue resolveCtrlArmor(@Nullable LivingEntity entity, List<MolangValue> args) {
        if (entity == null || args.size() < 2) return MolangValue.number(0);
        EquipmentSlot slot = SLOT_MAP.get(textArg(args, 0).toLowerCase(Locale.ENGLISH));
        if (slot == null || !slot.isArmor()) return MolangValue.number(0);
        String id = textArg(args, 1);
        if (StringUtils.isBlank(id)) return MolangValue.number(0);
        ItemStack item = entity.getItemBySlot(slot);
        if (item.isEmpty() && "empty".equals(id)) return MolangValue.number(1);
        String target = id.substring(1);
        if (id.startsWith("$")) {
            Identifier key = BuiltInRegistries.ITEM.getKey(item.getItem());
            return MolangValue.number(key != null && target.equals(key.toString()) ? 1 : 0);
        }
        if (id.startsWith("#")) {
            Identifier tagId = ResourceApi.parseNative(target);
            return MolangValue.number(tagId != null && item.is(TagKey.create(Registries.ITEM, tagId)) ? 1 : 0);
        }
        return MolangValue.number(0);
    }

    private static MolangValue resolveCtrlRide(@Nullable LivingEntity entity, List<MolangValue> args) {
        if (entity == null || args.size() < 2) return MolangValue.number(0);
        String type = textArg(args, 0);
        String id = textArg(args, 1);
        if (StringUtils.isBlank(id)) return MolangValue.number(0);
        Entity other = "vehicle".equals(type) ? entity.getVehicle() : "passenger".equals(type) ? entity.getFirstPassenger() : null;
        if (other == null || !other.isAlive()) return MolangValue.number(0);
        String target = id.substring(1);
        EntityType<?> entityType = other.getType();
        if (id.startsWith("$")) {
            Identifier expected = ResourceApi.parseNative(target);
            Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(entityType);
            return MolangValue.number(expected != null && expected.equals(key) ? 1 : 0);
        }
        if (id.startsWith("#")) {
            Identifier tagId = ResourceApi.parseNative(target);
            return MolangValue.number(tagId != null && BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(entityType).is(TagKey.create(Registries.ENTITY_TYPE, tagId)) ? 1 : 0);
        }
        return MolangValue.number(0);
    }

    private static MolangValue resolveHandRender(HostActionEvent<?> event, @Nullable LivingEntity entity, List<MolangValue> args, HandTestMode mode) {
        if (entity == null || args.size() < 2) return MolangValue.number(0);
        String slotName = textArg(args, 0).toLowerCase(Locale.ENGLISH);
        EquipmentSlot slot = SLOT_MAP.get(slotName);
        if (slot == null && ("right".equals(slotName) || "left".equals(slotName))) {
            // Anatomical spelling: packs say right/left, the registry slot follows the entity's main arm.
            boolean rightIsMainHand = entity.getMainArm() == HumanoidArm.RIGHT;
            slot = ("right".equals(slotName)) == rightIsMainHand ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND;
        }
        if (slot == null || slot.isArmor()) return MolangValue.number(0);
        String id = textArg(args, 1);
        if (StringUtils.isBlank(id)) return MolangValue.number(0);
        ItemStack item = entity.getItemBySlot(slot);
        InteractionHand hand = slot == EquipmentSlot.OFFHAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        boolean basePass = switch (mode) {
            case HOLD -> true;
            case SWING -> InputStateKey.isSwinging(entity, hand);
            case USE -> InputStateKey.isUsingItem(entity, hand);
        };
        boolean pulsePass = false;
        boolean localSwingTarget = (event.getAnimatable() instanceof PlayerCapability cap && cap.isLocalPlayerModel()) || entity instanceof Player;
        if (localSwingTarget) {
            pulsePass = (mode == HandTestMode.SWING && InputStateKey.isLocalSwinging(hand))
                    || (mode == HandTestMode.USE && InputStateKey.isUsingItem(entity, hand));
        }
        if (!basePass && !pulsePass) return MolangValue.number(0);
        if (item.isEmpty() && "empty".equals(id)) return MolangValue.number(1);
        String sub = id.substring(1);
        if (id.startsWith("$")) {
            Identifier key = BuiltInRegistries.ITEM.getKey(item.getItem());
            return MolangValue.number(key != null && sub.equals(key.toString()) ? 1 : 0);
        }
        if (id.startsWith("#")) {
            Identifier tagId = ResourceApi.parseNative(sub);
            return MolangValue.number(tagId != null && item.is(TagKey.create(Registries.ITEM, tagId)) ? 1 : 0);
        }
        if (id.startsWith(":")) {
            String itemType = InnerClassify.getItemType(item);
            String legacyAlias = InnerClassify.getLegacyAlias(itemType);
            WeaponKind weaponKind = InnerClassify.getWeaponKind(item);
            if (weaponKind != WeaponKind.NONE) {
                boolean match = switch (weaponKind) {
                    case TRIDENT -> "spear".equals(sub) || "trident".equals(sub);
                    case LANCE, SPEAR -> "lance".equals(sub);
                    case MACE -> "mace".equals(sub);
                    case NONE -> false;
                };
                return MolangValue.number(match ? 1 : 0);
            }
            boolean match = (StringUtils.isNotBlank(itemType) && itemType.equals(sub))
                    || (StringUtils.isNotBlank(legacyAlias) && legacyAlias.equals(sub))
                    || item.getUseAnimation().name().toLowerCase(Locale.ENGLISH).equals(sub);
            return MolangValue.number(match ? 1 : 0);
        }
        return MolangValue.number(0);
    }

    private static int idFromArg(MolangValue val) {
        if (val instanceof MolangValue.TextValue text) {
            return BoneIds.id(text.value());
        }
        int num = -(int) val.number();
        return num > 0 ? 0 : num;
    }

    private static String textArg(List<MolangValue> args, int idx) {
        if (idx >= args.size()) return "";
        MolangValue v = args.get(idx);
        return v instanceof MolangValue.TextValue text ? text.value() : "";
    }

    private static MolangValue vectorStruct(Vec3 v) {
        return MolangValue.struct(Map.of(
                "x", safeNumber(v.x),
                "y", safeNumber(v.y),
                "z", safeNumber(v.z)));
    }

    private static float getYawSpeed(Entity entity) {
        Minecraft mc = Minecraft.getInstance();
        if (entity != mc.player) {
            return 20.0f * Mth.wrapDegrees(entity.getYRot() - entity.yRotO);
        }
        return PlayerEntityFrameState.getHeadYawDelta();
    }

    private static boolean isOpenAir(Entity entity) {
        BlockPos pos = entity.blockPosition();
        return entity.level().canSeeSky(pos) && entity.level().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos).getY() <= pos.getY();
    }

    private static int getLadderFacing(LivingEntity entity) {
        Optional<BlockPos> pos = entity.getLastClimbablePos();
        if (pos.isPresent()) {
            Optional<Direction> dir = entity.level().getBlockState(pos.get()).getOptionalValue(HorizontalDirectionalBlock.FACING);
            if (dir.isPresent()) return dir.get().get2DDataValue();
        }
        return 0;
    }

    private static String getEntityTypeName(LivingEntity entity) {
        if (entity instanceof Player) return "player";
        Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        if (key == null) return "";
        if ("touhou_little_maid".equals(key.getNamespace()) && "maid".equals(key.getPath())) return "maid";
        return key.toString();
    }

    private static String parrotVariant(Optional<Parrot.Variant> variant) {
        return variant.map(v -> v.name().toLowerCase(Locale.ENGLISH)).orElse("empty");
    }

    private static AbstractBoat getBoat(Entity entity) {
        if (entity instanceof AbstractBoat b) return b;
        return entity.getVehicle() instanceof AbstractBoat b ? b : null;
    }

    private static String getHitTargetId(Minecraft mc) {
        HitResult hit = mc.hitResult;
        if (hit instanceof BlockHitResult block && block.getType() != HitResult.Type.MISS && mc.level != null) {
            Identifier key = BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(block.getBlockPos()).getBlock());
            return key != null ? key.toString() : "";
        }
        if (hit instanceof EntityHitResult eHit) {
            Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(eHit.getEntity().getType());
            return key != null ? key.toString() : "";
        }
        return "";
    }

    private static boolean isLocalSwingTarget(HostActionEvent<?> event, LivingEntity entity) {
        return (event.getAnimatable() instanceof PlayerCapability cap && cap.isLocalPlayerModel()) || entity instanceof Player;
    }

    private static boolean isSwinging(HostActionEvent<?> event, LivingEntity entity) {
        if (isLocalSwingTarget(event, entity) && InputStateKey.isLocalAnyHandSwinging()) return true;
        return InputStateKey.isAnyHandSwinging(entity);
    }

    private static float getSwingTime(HostActionEvent<?> event, LivingEntity entity) {
        if (isLocalSwingTarget(event, entity) && InputStateKey.getLocalSwingPulseTicks() > 0) {
            return Math.max(1.0f, InputStateKey.getLocalSwingPulseAge() + event.getFrameTime());
        }
        return InputStateKey.getSwingTicks(entity, event.getFrameTime());
    }

    private static InteractionHand getSwingingHand(HostActionEvent<?> event, LivingEntity entity) {
        if (isLocalSwingTarget(event, entity) && InputStateKey.getLocalSwingPulseTicks() > 0) {
            return InputStateKey.getLocalSwingingHand();
        }
        return InputStateKey.getSwingingHand(entity);
    }

    private static float getAttackTime(HostActionEvent<?> event, LivingEntity entity) {
        if (isLocalSwingTarget(event, entity) && InputStateKey.getLocalSwingPulseTicks() > 0
                && InputStateKey.getLocalSwingingHand() == InteractionHand.MAIN_HAND) {
            return Math.min(1.0f, getSwingTime(event, entity) / 6.0f);
        }
        return InputStateKey.getAttackProgress(entity, event.getFrameTime());
    }

    private static double getYawInterpolation(Entity entity, Vec3 delta, float frameTime) {
        double dx = delta.x, dz = delta.z;
        if (Math.sqrt(dx * dx + dz * dz) < 1.0E-4) return 0.0;
        float yaw = Mth.wrapDegrees((float) Math.toDegrees(Mth.atan2(dz, dx)) - (90.0f - Mth.wrapDegrees(-entity.getViewYRot(frameTime))));
        return Mth.cos((float) Math.toRadians(yaw));
    }

    private static double getPitchInterpolation(Entity entity, Vec3 delta, float frameTime) {
        double dx = delta.x, dz = delta.z;
        if (Math.sqrt(dx * dx + dz * dz) < 1.0E-4) return 0.0;
        float yaw = Mth.wrapDegrees((float) Math.toDegrees(Mth.atan2(dz, dx)) - (90.0f - Mth.wrapDegrees(-entity.getViewYRot(frameTime))));
        return Mth.sin((float) Math.toRadians(yaw));
    }
}
