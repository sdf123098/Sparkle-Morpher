package com.micaftic.morpher.client.core;

import com.micaftic.morpher.client.entity.PlayerEntityFrameState;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public class HostEntityFrameState<T extends Entity> {

    public static final float EPSILON = 1.0E-4f;

    public T entity;
    private int currentTick;
    private Vec3 lastPosition;
    private String cachedControllerState;
    public float currentTime;
    public float timeDelta;
    private Vec3 positionDelta = Vec3.ZERO;
    private final IntOpenHashSet animatedEntities = new IntOpenHashSet();
    public final MolangTickCache molangTickCache = new MolangTickCache();

    public static final class MolangTickCache {
        public int worldTick = Integer.MIN_VALUE;
        public Object worldLevel;
        public int blockX = Integer.MIN_VALUE;
        public int blockY = Integer.MIN_VALUE;
        public int blockZ = Integer.MIN_VALUE;
        public boolean rainingAt;
        public int blockLight;
        public int skyLight;
        public boolean openAir;
        public int ladderFacing;
        public Object cachedDimension;
        public dev.spm.core.scene.MolangValue dimensionNameVal;
        public String entityTypeName;
        public dev.spm.core.scene.MolangValue entityTypeVal;
        public boolean isPlayerType;
        public boolean isMaidType;
        public int attrTick = Integer.MIN_VALUE;
        public double attackDamage;
        public double attackSpeed;
        public double attackKnockback;
        public double movementSpeed;
        public double knockbackResistance;
        public double luck;
        public double blockReach;
        public double entityReach;
        public double swimSpeed;
        public double entityGravity;
        public double stepHeightAddition;
        public double nametagDistance;
        public int hitTick = Integer.MIN_VALUE;
        public dev.spm.core.scene.MolangValue hitTargetIdVal;

        public void reset() {
            this.worldTick = Integer.MIN_VALUE;
            this.worldLevel = null;
            this.blockX = Integer.MIN_VALUE;
            this.blockY = Integer.MIN_VALUE;
            this.blockZ = Integer.MIN_VALUE;
            this.cachedDimension = null;
            this.dimensionNameVal = null;
            this.entityTypeName = null;
            this.entityTypeVal = null;
            this.attrTick = Integer.MIN_VALUE;
            this.hitTick = Integer.MIN_VALUE;
            this.hitTargetIdVal = null;
        }
    }

    public HostEntityFrameState(T entity) {
        this.entity = entity;
    }

    public void reset() {
        this.animatedEntities.clear();
        this.molangTickCache.reset();
        this.currentTick = 0;
        this.lastPosition = null;
        this.positionDelta = Vec3.ZERO;
        this.cachedControllerState = null;
        this.currentTime = 0.0f;
        this.timeDelta = 0.0f;
    }

    public final void updateState(int tickCount, float seekTime, float frameTime) {
        if (this.currentTick < tickCount) {
            onTickUpdate(tickCount, this.currentTick);
            this.currentTick = tickCount;
        }
        if (this.currentTime < seekTime) {
            onTimeUpdate(seekTime, this.currentTime, frameTime);
            this.currentTime = seekTime;
        }
    }

    public void setEntity(T entity) {
        this.entity = entity;
    }

    public void onTimeUpdate(float newTime, float oldTime, float frameTime) {
        this.timeDelta = newTime - oldTime;
        updatePosition(frameTime);
        this.cachedControllerState = null;
    }

    public void onTickUpdate(int newTick, int oldTick) {
        this.animatedEntities.clear();
    }

    private void updatePosition(float partialTick) {
        Vec3 vec3 = new Vec3(
                Mth.lerp(partialTick, this.entity.xo, this.entity.getX()),
                Mth.lerp(partialTick, this.entity.yo, this.entity.getY()),
                Mth.lerp(partialTick, this.entity.zo, this.entity.getZ()));
        if (this.lastPosition != null) {
            this.positionDelta = vec3.subtract(this.lastPosition);
        }
        this.lastPosition = vec3;
    }

    public boolean markProcessed(int marker) {
        return this.animatedEntities.add(marker);
    }

    public boolean isProcessed(int marker) {
        return this.animatedEntities.contains(marker);
    }

    public Vec3 getPositionDelta() {
        return this.positionDelta;
    }

    public float getTimeDelta() {
        return this.timeDelta;
    }

    @Nullable
    public String getCachedControllerState() {
        return this.cachedControllerState;
    }

    public void setCachedControllerState(@Nullable String state) {
        this.cachedControllerState = state;
    }

    public float getNormalizedTimeDelta() {
        return Float.isFinite(this.timeDelta) && this.timeDelta > EPSILON ? this.timeDelta : 0.0f;
    }

    public float getTimeDeltaSeconds() {
        return getNormalizedTimeDelta() / 20.0f;
    }

    private static final float WALK_DROP_GUARD_SPEED = 0.05f;

    public Vec3 getResolvedPositionDelta(Entity entity) {
        Vec3 trackerDelta = sanitize(this.positionDelta);
        Vec3 tickDelta = sanitize(new Vec3(entity.getX() - entity.xo, entity.getY() - entity.yo, entity.getZ() - entity.zo));
        Vec3 velocity = sanitize(entity.getDeltaMovement());
        return resolvePositionDelta(trackerDelta, tickDelta, velocity, getNormalizedTimeDelta(), shouldSuppressSyntheticWalk());
    }

    static Vec3 resolvePositionDelta(
            Vec3 trackerDelta,
            Vec3 tickDelta,
            Vec3 velocity,
            float normalizedTimeDelta,
            boolean suppressSyntheticWalk) {
        if (!suppressSyntheticWalk) {
            double trackerHorizSq = trackerDelta.x * trackerDelta.x + trackerDelta.z * trackerDelta.z;
            double tickHorizSq = tickDelta.x * tickDelta.x + tickDelta.z * tickDelta.z;
            if (tickHorizSq > 1.0E-4d) {
                double dot = trackerDelta.x * tickDelta.x + trackerDelta.z * tickDelta.z;
                if (trackerHorizSq < 1.0E-6d || dot < 0.0d) {
                    return tickDelta;
                }
            }
        }
        if (hasMovement(trackerDelta)) {
            return trackerDelta;
        }
        if (suppressSyntheticWalk) {
            return Vec3.ZERO;
        }
        if (hasMovement(tickDelta)) {
            return tickDelta;
        }
        if (hasMovement(velocity)) {
            return velocity.scale(normalizedTimeDelta > EPSILON ? normalizedTimeDelta : 1.0f);
        }
        return Vec3.ZERO;
    }

    public float getGroundSpeed(Entity entity, @Nullable HostActionEvent<?> event) {
        Vec3 trackerDelta = sanitize(this.positionDelta);
        float trackerSpeed = getHorizontalSpeedFromDelta(trackerDelta);
        if (Float.isFinite(trackerSpeed) && trackerSpeed > WALK_DROP_GUARD_SPEED) {
            return trackerSpeed;
        }
        boolean suppressSyntheticWalk = shouldSuppressSyntheticWalk();
        if (suppressSyntheticWalk) {
            return isUsable(trackerSpeed) ? trackerSpeed : 0.0f;
        }
        Vec3 tickDelta = sanitize(new Vec3(entity.getX() - entity.xo, entity.getY() - entity.yo, entity.getZ() - entity.zo));
        float tickSpeed = 20.0f * horizontalLength(tickDelta);
        Vec3 deltaMovement = sanitize(entity.getDeltaMovement());
        float velocitySpeed = 20.0f * horizontalLength(deltaMovement);
        float limbSwingAmount = event != null ? Math.abs(event.getLimbSwingAmount()) : 0.0f;
        float walkSpeed = 0.0f;
        if (entity instanceof LivingEntity livingEntity) {
            float partialTick = event != null ? event.getPartialTick() : 1.0f;
            walkSpeed = Math.abs(livingEntity.walkAnimation.speed(partialTick));
        }
        boolean hasMovementInput = this instanceof PlayerEntityFrameState playerState
                && playerState.isLocalPlayer()
                && playerState.hasMovementInput();
        return resolveGroundSpeed(trackerSpeed, tickSpeed, velocitySpeed, limbSwingAmount, walkSpeed, false, hasMovementInput);
    }

    static float resolveGroundSpeed(
            float trackerSpeed,
            float tickSpeed,
            float velocitySpeed,
            float limbSwingAmount,
            float walkAnimSpeed,
            boolean suppressSyntheticWalk) {
        return resolveGroundSpeed(trackerSpeed, tickSpeed, velocitySpeed, limbSwingAmount, walkAnimSpeed, suppressSyntheticWalk, false);
    }

    static float resolveGroundSpeed(
            float trackerSpeed,
            float tickSpeed,
            float velocitySpeed,
            float limbSwingAmount,
            float walkAnimSpeed,
            boolean suppressSyntheticWalk,
            boolean hasMovementInput) {
        if (Float.isFinite(trackerSpeed) && trackerSpeed > WALK_DROP_GUARD_SPEED) {
            return trackerSpeed;
        }
        if (suppressSyntheticWalk) {
            return isUsable(trackerSpeed) ? trackerSpeed : 0.0f;
        }
        // Guard against 1-frame tick-boundary / lerp micro-deltas (0.0001 < trackerSpeed <= 0.05)
        // prematurely dropping ctrl.walk -> ctrl.idle mid-stride while physically moving.
        if (Float.isFinite(tickSpeed) && tickSpeed > WALK_DROP_GUARD_SPEED) {
            return Math.max(Float.isFinite(trackerSpeed) ? trackerSpeed : 0.0f, tickSpeed);
        }
        if (Float.isFinite(velocitySpeed) && velocitySpeed > WALK_DROP_GUARD_SPEED) {
            return Math.max(Float.isFinite(trackerSpeed) ? trackerSpeed : 0.0f, velocitySpeed);
        }
        if (hasMovementInput) {
            float animFallback = isUsable(limbSwingAmount) ? limbSwingAmount
                    : (isUsable(walkAnimSpeed) ? walkAnimSpeed : 0.0f);
            if (animFallback > WALK_DROP_GUARD_SPEED) {
                return animFallback;
            }
        }
        if (isUsable(trackerSpeed)) {
            return trackerSpeed;
        }
        // When physical movement (tracker/tick/velocity) has all dropped to <= WALK_DROP_GUARD_SPEED
        // and the player is not holding movement keys, do not let Minecraft's slowly-decaying
        // walkAnimation/limbSwingAmount bounce ctrl.idle back to ctrl.walk on zero-delta frames.
        if (isUsable(velocitySpeed)) {
            return velocitySpeed;
        }
        if (Float.isFinite(tickSpeed) && tickSpeed > 0.0f) {
            return tickSpeed;
        }
        float animFallback = isUsable(limbSwingAmount) ? limbSwingAmount
                : (isUsable(walkAnimSpeed) ? walkAnimSpeed : 0.0f);
        return Math.min(animFallback, WALK_DROP_GUARD_SPEED);
    }

    public float getPhysicalGroundSpeed(Entity entity) {
        Vec3 trackerDelta = sanitize(this.positionDelta);
        float trackerSpeed = getHorizontalSpeedFromDelta(trackerDelta);
        if (isUsable(trackerSpeed)) {
            return trackerSpeed;
        }
        if (shouldSuppressSyntheticWalk()) {
            return 0.0f;
        }
        Vec3 deltaMovement = sanitize(entity.getDeltaMovement());
        float velocitySpeed = 20.0f * horizontalLength(deltaMovement);
        if (isUsable(velocitySpeed)) {
            return velocitySpeed;
        }
        Vec3 tickDelta = sanitize(new Vec3(entity.getX() - entity.xo, 0.0d, entity.getZ() - entity.zo));
        float tickSpeed = 20.0f * horizontalLength(tickDelta);
        return Float.isFinite(tickSpeed) && tickSpeed > 0.0f ? tickSpeed : 0.0f;
    }

    public float getVerticalSpeed(Entity entity) {
        Vec3 trackerDelta = sanitize(this.positionDelta);
        Vec3 deltaMovement = sanitize(entity.getDeltaMovement());
        double tickDy = entity.getY() - entity.yo;
        return resolveVerticalSpeed(trackerDelta.y, getNormalizedTimeDelta(), deltaMovement.y, tickDy,
                entity.onGround(), entity.fallDistance);
    }

    static float resolveVerticalSpeed(
            double trackerDy,
            float dt,
            double velocityY,
            double tickDy,
            boolean onGround,
            double fallDistance) {
        if (dt > EPSILON && Math.abs(trackerDy) > EPSILON) {
            float trackerSpeed = (20.0f * (float) trackerDy) / dt;
            if (Float.isFinite(trackerSpeed)) {
                return trackerSpeed;
            }
        }
        if (velocityY > 0.1d) {
            float velocitySpeed = 20.0f * (float) velocityY;
            if (Float.isFinite(velocitySpeed)) {
                return velocitySpeed;
            }
        }
        // Only trust negative gravity velocity when the entity has actually displaced downward
        // or accumulated real fall distance; a single leaked onGround=false frame on flat terrain
        // carries deltaMovement.y ~= -0.155 with y == yo, which must not fabricate a -3.1 b/s fall.
        if (velocityY < -0.1d && (tickDy < -EPSILON || (!onGround && fallDistance > 0.25d))) {
            float velocitySpeed = 20.0f * (float) velocityY;
            if (Float.isFinite(velocitySpeed)) {
                return velocitySpeed;
            }
        }
        float tickSpeed = 20.0f * (float) tickDy;
        return Float.isFinite(tickSpeed) ? tickSpeed : 0.0f;
    }

    public float getDeltaMovementLength(Entity entity) {
        if (shouldSuppressSyntheticWalk()) {
            Vec3 trackerDelta = sanitize(this.positionDelta);
            return hasMovement(trackerDelta) ? (float) trackerDelta.length() : 0.0f;
        }
        Vec3 deltaMovement = sanitize(entity.getDeltaMovement());
        if (hasMovement(deltaMovement)) {
            return (float) deltaMovement.length();
        }
        return (float) getResolvedPositionDelta(entity).length();
    }

    private float getHorizontalSpeedFromDelta(Vec3 delta) {
        float dt = getNormalizedTimeDelta();
        if (dt <= EPSILON) {
            return 0.0f;
        }
        return (20.0f * horizontalLength(delta)) / dt;
    }

    private static float horizontalLength(Vec3 vec3) {
        return Mth.sqrt((float) ((vec3.x * vec3.x) + (vec3.z * vec3.z)));
    }

    private static boolean hasMovement(Vec3 vec3) {
        return vec3.lengthSqr() > EPSILON * EPSILON;
    }

    private static boolean isUsable(float value) {
        return Float.isFinite(value) && value > EPSILON;
    }

    private boolean shouldSuppressSyntheticWalk() {
        return this instanceof PlayerEntityFrameState playerState && !playerState.isLocalPlayer();
    }

    private static Vec3 sanitize(Vec3 vec3) {
        return Double.isFinite(vec3.x) && Double.isFinite(vec3.y) && Double.isFinite(vec3.z) ? vec3 : Vec3.ZERO;
    }
}
