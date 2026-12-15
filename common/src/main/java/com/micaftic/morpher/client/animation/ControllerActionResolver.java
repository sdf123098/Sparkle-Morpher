package com.micaftic.morpher.client.animation;

import com.micaftic.morpher.capability.PlayerCapability;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.core.HostEntityFrameState;
import com.micaftic.morpher.client.entity.PlayerEntityFrameState;
import com.micaftic.morpher.client.entity.IPreviewAnimatable;
import com.micaftic.morpher.core.compat.parcool.ParcoolCompat;
import dev.spm.core.api.action.ActionId;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;

/**
 * 1.2.4（§14.1）：玩家基础动作的唯一权威判定入口。
 *
 * <p>快照采集（{@link #snapshot}）→ 状态映射（{@link #resolveState}）为纯函数，
 * 不产生 gameplay / network / molang 副作用；动画状态机、{@code ctrl.*} Molang
 * 绑定、vanilla fallback 与 compat 扩展都必须经由这里取得同一个
 * {@link PlayerActionState}，不允许各自独立从 entity 重新判定。
 *
 * <p>历史 String 常量与 {@code isState(String, ...)} 保留为兼容层（Molang 绑定、
 * 旧调用点），其值全部派生自 {@link PlayerActionState}，保证单一事实源。
 */
public final class ControllerActionResolver {

    public static final String DEATH = PlayerActionState.DEATH.animationName();
    public static final String RIPTIDE = PlayerActionState.RIPTIDE.animationName();
    public static final String SLEEP = PlayerActionState.SLEEP.animationName();
    public static final String SWIM = PlayerActionState.SWIM.animationName();
    public static final String CLIMB = PlayerActionState.CLIMB.animationName();
    public static final String CLIMBING = PlayerActionState.CLIMBING.animationName();
    public static final String LADDER_UP = PlayerActionState.LADDER_UP.animationName();
    public static final String LADDER_STILLNESS = PlayerActionState.LADDER_STILLNESS.animationName();
    public static final String LADDER_DOWN = PlayerActionState.LADDER_DOWN.animationName();
    public static final String FLY = PlayerActionState.FLY.animationName();
    public static final String ELYTRA_FLY = PlayerActionState.ELYTRA_FLY.animationName();
    public static final String SWIM_STAND = PlayerActionState.SWIM_STAND.animationName();
    public static final String ATTACKED = PlayerActionState.ATTACKED.animationName();
    public static final String JUMP = PlayerActionState.JUMP.animationName();
    public static final String SNEAK = PlayerActionState.SNEAK.animationName();
    public static final String SNEAKING = PlayerActionState.SNEAKING.animationName();
    public static final String RUN = PlayerActionState.RUN.animationName();
    public static final String WALK = PlayerActionState.WALK.animationName();
    public static final String IDLE = PlayerActionState.IDLE.animationName();

    public static final float MIN_MOVEMENT_SPEED = 0.05f;
    private static final float LADDER_STILLNESS_SPEED = 0.01f;

    /**
     * Vertical speed below which an airborne, horizontally moving entity is treated as a real
     * fall rather than a leaked {@code onGround=false} frame.
     *
     * <p>Stepping onto a slab or slope, or a server re-prediction, flips {@code entity.onGround()}
     * to false for a single frame while the player still walks. That used to satisfy the airborne
     * branch below and play the whole {@code jump} clip (0.75 s loop, 15 bones) plus set
     * {@code v.anim_jump}, which then drove authored {@code parallel_5} jump-buffer states — the
     * "walking randomly plays an unrelated animation" report. A genuine take-off climbs; a genuine
     * fall reaches a clearly negative vertical speed. The gap between them keeps walking on WALK.</p>
     */
    private static final float TAKEOFF_VERTICAL_SPEED = 0.15f;
    private static final float FALL_VERTICAL_SPEED = 0.5f;
    /**
     * Below this horizontal speed the <b>SPM built-in</b> run clip reads as running in place; the gait
     * resolver falls back to walk. It must never leak into {@code ctrl.run}: YSM's own
     * {@code AnimationRegister} registers {@code run = player.onGround() && player.isSprinting()} with
     * no speed threshold, and authored models (e.g. Aly-Deepseek's {@code 奔跑} state, whose only two
     * entries are gated on {@code v.roaming.run}) cannot enter their run state at all when the host
     * withholds {@code ctrl.run} while sprinting at ≤ 2.5 m/s (sprint start, wall contact, uphill,
     * water edge, hunger/slow effects). See {@link #resolveControllerState(PlayerActionSnapshot)}.
     */
    private static final float RUN_MIN_SPEED = 2.5f;

    private ControllerActionResolver() {
    }

    /** 带帧内缓存的状态解析（Molang / 渲染路径使用）。 */
    public static String resolve(HostActionEvent<?> event) {
        if (event == null || !(event.getAnimatable().getEntity() instanceof LivingEntity entity)) {
            return PlayerActionState.NONE.animationName();
        }
        HostAnimatable<?> animatable = event.getAnimatable();
        HostEntityFrameState<?> tracker = animatable.getPositionTracker();
        String cachedState = tracker.getCachedControllerState();
        if (cachedState != null) {
            return cachedState;
        }
        String state = (animatable instanceof IPreviewAnimatable || isParcooling(entity))
                ? PlayerActionState.NONE.animationName()
                : resolveState(cachedSnapshot(event)).animationName();
        tracker.setCachedControllerState(state);
        return state;
    }

    /**
     * {@code ctrl.*} 谓词的帧内状态解析 —— <b>YSM 原版语义</b>，与内置 clip 的
     * {@link #resolve(HostActionEvent)} 分开。
     *
     * <p>为什么要分成两条：{@code ctrl.*} 是模型作者读的接口，YSM
     * （{@code AnimationRegister}）给出的定义是
     * {@code run = onGround && isSprinting()}、{@code walk = onGround && limbSwingAmount > MIN_SPEED}、
     * {@code jump = !onGround && !isInWater()}；而 SPM 内置 clip 需要额外的抗抖动收敛
     * （{@code RUN_MIN_SPEED} 防止跑原地、{@code airborneJumpLatch} 防止单帧
     * {@code onGround=false} 抢播跳跃）。把两者绑成同一个状态，收敛补丁就会污染作者可见的语义。</p>
     *
     * <p>两者共用<b>同一份</b>帧内快照（{@link #cachedSnapshot(HostActionEvent)}）：快照采集会推进
     * latch / braking / coast 这些有状态判定，一帧采集两次会让它们失真。</p>
     */
    public static String resolveController(HostActionEvent<?> event) {
        if (event == null || !(event.getAnimatable().getEntity() instanceof LivingEntity entity)) {
            return PlayerActionState.NONE.animationName();
        }
        HostAnimatable<?> animatable = event.getAnimatable();
        if (animatable instanceof IPreviewAnimatable || isParcooling(entity)) {
            return PlayerActionState.NONE.animationName();
        }
        PlayerActionSnapshot snapshot = animatable.getPositionTracker().getCachedActionSnapshot();
        if (snapshot == null) {
            snapshot = cachedSnapshot(event);
        }
        if (snapshot == null) {
            return PlayerActionState.NONE.animationName();
        }
        return resolveControllerState(snapshot).animationName();
    }

    /**
     * 帧内动作快照：同一帧内多处求值只采集一次。
     *
     * <p>返回 {@code null} 表示这条事件不属于 LivingEntity（无法采集）。</p>
     */
    public static @Nullable PlayerActionSnapshot cachedSnapshot(HostActionEvent<?> event) {
        if (event == null) {
            return null;
        }
        HostAnimatable<?> animatable = event.getAnimatable();
        if (animatable == null) {
            return null;
        }
        HostEntityFrameState<?> tracker = animatable.getPositionTracker();
        PlayerActionSnapshot cached = tracker.getCachedActionSnapshot();
        if (cached != null) {
            return cached;
        }
        if (!(animatable.getEntity() instanceof LivingEntity entity)) {
            return null;
        }
        PlayerActionSnapshot snapshot = snapshot(animatable, entity, event);
        tracker.setCachedActionSnapshot(snapshot);
        return snapshot;
    }

    /** String 兼容层：映射为统一的 {@link PlayerActionState} 后再取动画名。 */
    public static String resolve(HostAnimatable<?> animatable, LivingEntity entity, HostActionEvent<?> event) {
        return resolveState(animatable, entity, event).animationName();
    }

    /** 唯一权威判定：直接返回状态枚举。 */
    public static PlayerActionState resolveState(HostAnimatable<?> animatable, LivingEntity entity, HostActionEvent<?> event) {
        if (entity == null || animatable instanceof IPreviewAnimatable || isParcooling(entity)) {
            return PlayerActionState.NONE;
        }
        return resolveState(snapshot(animatable, entity, event));
    }

    /** 采集帧级动作快照（纯读取，无副作用）。 */
    public static PlayerActionSnapshot snapshot(HostAnimatable<?> animatable, LivingEntity entity, HostActionEvent<?> event) {
        HostEntityFrameState<?> tracker = animatable.getPositionTracker();
        float groundSpeed = getGroundSpeed(entity, tracker, event);
        float verticalSpeed = getVerticalSpeed(entity, tracker);
        boolean moving = groundSpeed > MIN_MOVEMENT_SPEED;
        boolean onGround = entity.onGround();
        boolean inWater = entity.isInWater();
        boolean swimmingPose = entity.getPose() == Pose.SWIMMING;
        boolean flying = isFlying(animatable, entity);
        boolean elytraFlying = entity.getPose() == Pose.FALL_FLYING && entity.isFallFlying();
        boolean onClimbable = entity.onClimbable();
        boolean riding = isRidingAliveVehicle(entity);
        boolean groundedOrSuppressed = onGround || inWater || onClimbable || flying || elytraFlying
                || riding || entity.isSwimming() || swimmingPose;
        boolean triggerAirborneJump = !groundedOrSuppressed
                && (verticalSpeed > TAKEOFF_VERTICAL_SPEED
                || verticalSpeed < -FALL_VERTICAL_SPEED
                || !moving);
        boolean airborneJumpLatched = tracker.updateAirborneJumpLatch(groundedOrSuppressed, triggerAirborneJump);
        boolean brakingFromRun = tracker.updateBrakingFromRun(groundSpeed);
        return new PlayerActionSnapshot(
                entity.isDeadOrDying(),
                entity.isAutoSpinAttack(),
                entity.getPose() == Pose.SLEEPING,
                entity.isSwimming(),
                swimmingPose,
                onClimbable,
                flying,
                elytraFlying,
                inWater,
                onGround,
                entity.getPose() == Pose.CROUCHING,
                entity.isSprinting(),
                entity.hurtTime > 0,
                moving,
                verticalSpeed,
                riding,
                airborneJumpLatched,
                groundSpeed,
                brakingFromRun,
                hasMovementInput(animatable, entity),
                tracker.updateRunCoast(entity.isSprinting(), groundSpeed)
        );
    }

    /**
     * 快照 → 状态映射（纯函数；RIDE 最先压制其余状态，与历史"骑乘即无动作"优先级一致）。
     *
     * <p>这条链是 <b>SPM 内置 clip 的步态选择</b>：带 {@code RUN_MIN_SPEED} 降级、跳跃 latch 等
     * 抗抖动收敛。{@code ctrl.*} 的 YSM 语义见 {@link #resolveControllerState(PlayerActionSnapshot)}。</p>
     */
    public static PlayerActionState resolveState(PlayerActionSnapshot state) {
        PlayerActionState priority = resolvePriorityState(state);
        if (priority != null) {
            return priority;
        }
        if (!state.onGround() && !state.inWater()) {
            // Only a take-off (climbing) or a real fall may claim the JUMP state. A single leaked
            // onGround=false frame while walking keeps WALK: returning IDLE here would be worse,
            // because authored idle controllers then re-roll their random pose and lock a 10-16 s
            // idle clip onto a walking player.
            boolean takeOff = state.verticalSpeed() > TAKEOFF_VERTICAL_SPEED;
            boolean falling = state.verticalSpeed() < -FALL_VERTICAL_SPEED;
            if (state.airborneJumpLatched() || takeOff || falling || !state.moving()) {
                return PlayerActionState.JUMP;
            }
            // Leaked airborne frame while moving: keep the ground gait the player is actually in.
            // Falling through to the onGround-gated branches below would return IDLE, which makes
            // authored idle controllers re-roll and lock a long idle clip onto a moving player.
            if (state.crouching()) {
                return PlayerActionState.SNEAK;
            }
            if (isRunning(state)) {
                return PlayerActionState.RUN;
            }
            return PlayerActionState.WALK;
        }
        if (state.onGround() && state.crouching() && state.moving()) {
            return PlayerActionState.SNEAK;
        }
        if (state.onGround() && state.crouching()) {
            return PlayerActionState.SNEAKING;
        }
        if (state.onGround() && state.moving() && isRunning(state)) {
            return PlayerActionState.RUN;
        }
        if (state.onGround() && state.moving()) {
            // Coasting: the movement keys are already released but the entity still slides. Entering
            // WALK here restarts the walk clip (and its arm channel) while the player is stopping,
            // which is what read as the model waving twice when a sprint ended. Keep the run pose
            // until the slide ends, then drop straight to IDLE.
            if (!state.movementInput() && state.coastingFromRun()) {
                return PlayerActionState.RUN;
            }
            return PlayerActionState.WALK;
        }
        return PlayerActionState.IDLE;
    }

    /**
     * 快照 → {@code ctrl.*} 谓词状态，语义按 YSM {@code AnimationRegister} 原版对齐：
     *
     * <pre>
     * run  (LOW)    = onGround &amp;&amp; isSprinting()           // 无速度阈值
     * walk (LOW)    = onGround &amp;&amp; limbSwingAmount &gt; MIN_SPEED
     * jump (NORMAL) = !onGround &amp;&amp; !isInWater()
     * idle (LOWEST) = 其余
     * </pre>
     *
     * <p>YSM 的 ORIGINAL 语义里没有 {@code RUN_MIN_SPEED}，也没有空中 latch：冲刺起步、贴墙、
     * 上坡、水中边缘、被减速时 {@code ctrl.run} 仍然为 true，作者写的
     * {@code 奔跑 ← v.roaming.run==0/1} 这类「全条件状态」才进得去；{@code ctrl.jump} 只要离地且
     * 不在水里就为 true（跳起后穿过最高点时也不会掉回 walk，YSM 自己就是靠这条谓词而不是
     * 垂直速度守门的）。</p>
     *
     * <p>骑乘/死亡/激流/睡眠/游泳/攀爬/鞘翅/飞行/受击/潜行这些高优先状态与内置 clip 链完全共用
     * （{@link #resolvePriorityState(PlayerActionSnapshot)}），两条链只在「跑/走/跳」三档上不同。</p>
     */
    public static PlayerActionState resolveControllerState(PlayerActionSnapshot state) {
        PlayerActionState priority = resolvePriorityState(state);
        if (priority != null) {
            return priority;
        }
        // YSM: jump = !onGround && !isInWater (Priority.NORMAL，先于 run/walk 求值)。
        if (!state.onGround() && !state.inWater()) {
            return PlayerActionState.JUMP;
        }
        if (state.onGround() && state.crouching() && state.moving()) {
            return PlayerActionState.SNEAK;
        }
        if (state.onGround() && state.crouching()) {
            return PlayerActionState.SNEAKING;
        }
        // YSM: run = onGround && isSprinting() —— 不看速度，也不看 moving。
        if (state.onGround() && state.sprinting()) {
            return PlayerActionState.RUN;
        }
        // YSM: walk = onGround && limbSwingAmount > MIN_SPEED。
        if (state.onGround() && state.moving()) {
            return PlayerActionState.WALK;
        }
        // YSM: idle = true (LOWEST)。
        return PlayerActionState.IDLE;
    }

    /**
     * 两条状态链共用的高优先状态（骑乘 &gt; 死亡 &gt; 激流 &gt; 睡眠 &gt; 游泳 &gt; 攀爬 &gt; 鞘翅 &gt;
     * 飞行 &gt; 水中浮空 &gt; 受击）。返回 {@code null} 表示没有命中，交给调用方按各自的步态链继续。
     */
    private static @Nullable PlayerActionState resolvePriorityState(PlayerActionSnapshot state) {
        if (state.riding()) {
            return PlayerActionState.RIDE;
        }
        if (state.deadOrDying()) {
            return PlayerActionState.DEATH;
        }
        if (state.riptide()) {
            return PlayerActionState.RIPTIDE;
        }
        if (state.sleeping()) {
            return PlayerActionState.SLEEP;
        }
        if (state.swimming()) {
            return PlayerActionState.SWIM;
        }
        if (state.swimmingPose() && state.moving()) {
            return PlayerActionState.CLIMB;
        }
        if (state.swimmingPose()) {
            return PlayerActionState.CLIMBING;
        }
        if (state.onClimbable()) {
            if (state.verticalSpeed() > LADDER_STILLNESS_SPEED) {
                return PlayerActionState.LADDER_UP;
            }
            if (state.verticalSpeed() < -LADDER_STILLNESS_SPEED) {
                return PlayerActionState.LADDER_DOWN;
            }
            return PlayerActionState.LADDER_STILLNESS;
        }
        if (state.elytraFlying()) {
            return PlayerActionState.ELYTRA_FLY;
        }
        if (state.flying()) {
            return PlayerActionState.FLY;
        }
        if (state.inWater() && !state.onGround()) {
            return PlayerActionState.SWIM_STAND;
        }
        if (state.attacked()) {
            return PlayerActionState.ATTACKED;
        }
        return null;
    }

    /**
     * Sprint flag plus a sanity check on the actual speed: releasing sprint keeps the flag for a
     * moment while the player is already down to walking pace, and playing the run clip at 0.8 b/s
     * reads as running in place (and makes RUN/WALK flicker at the tail of every stop).
     * A snapshot without speed information (hand-built in tests, or a tracker that has not sampled
     * yet) is trusted as-is.
     *
     * <p><b>只服务 SPM 内置 clip 的 run/walk 选择</b>（{@link #resolveState(PlayerActionSnapshot)}）。
     * 模型作者读的 {@code ctrl.run} 走 {@link #resolveControllerState(PlayerActionSnapshot)}，
     * 不看这个速度门槛 —— 否则冲刺起步/贴墙/上坡时作者写的「奔跑」状态进不去。</p>
     */
    private static boolean isRunning(PlayerActionSnapshot state) {
        return state.sprinting() && (state.groundSpeed() <= 0.0f || state.groundSpeed() > RUN_MIN_SPEED);
    }

    public static boolean isState(String expectedState, HostAnimatable<?> animatable, LivingEntity entity, HostActionEvent<?> event) {
        return expectedState.equals(resolve(animatable, entity, event));
    }

    public static boolean isState(String expectedState, HostActionEvent<?> event) {
        return expectedState.equals(resolve(event));
    }

    public static float getGroundSpeed(LivingEntity entity, HostEntityFrameState<?> tracker, HostActionEvent<?> event) {
        return tracker.getGroundSpeed(entity, event);
    }

    public static float getVerticalSpeed(LivingEntity entity, HostEntityFrameState<?> tracker) {
        return tracker.getVerticalSpeed(entity);
    }

    private static boolean hasMovementInput(HostAnimatable<?> animatable, LivingEntity entity) {
        HostEntityFrameState<?> tracker = animatable == null ? null : animatable.getPositionTracker();
        if (tracker instanceof PlayerEntityFrameState playerTracker) {
            return playerTracker.hasMovementInput();
        }
        return entity instanceof net.minecraft.world.entity.player.Player;
    }

    public static boolean isFlying(HostAnimatable<?> animatable, LivingEntity entity) {
        if (entity.getPose() == Pose.FALL_FLYING && entity.isFallFlying()) {
            return false;
        }
        if (animatable instanceof PlayerCapability cap && !cap.isLocalPlayerModel()) {
            return cap.getPositionTracker().isFlying();
        }
        if (entity instanceof Player player) {
            return player.getAbilities().flying;
        }
        return false;
    }

    private static boolean isParcooling(LivingEntity entity) {
        return entity instanceof Player player && ParcoolCompat.isPlayerParcooling(player);
    }

    private static boolean isRidingAliveVehicle(LivingEntity entity) {
        Entity vehicle = entity.getVehicle();
        return vehicle != null && vehicle.isAlive();
    }

    /** 2.4.0 动作引擎出口：将权威状态映射为 {@code spm-core} 1.3.8 语义 {@link ActionId}。 */
    public static @Nullable ActionId toActionId(@Nullable PlayerActionState state) {
        return state == null ? null : state.toActionId();
    }

    /** 2.4.0 动作引擎出口：纯快照直接推导语义 {@link ActionId}。 */
    public static @Nullable ActionId resolveActionId(PlayerActionSnapshot state) {
        return toActionId(resolveState(state));
    }

    /** 2.4.0 动作引擎出口：从实体与事件直接推导语义 {@link ActionId}。 */
    public static @Nullable ActionId resolveActionId(HostAnimatable<?> animatable, LivingEntity entity, HostActionEvent<?> event) {
        return toActionId(resolveState(animatable, entity, event));
    }
}
