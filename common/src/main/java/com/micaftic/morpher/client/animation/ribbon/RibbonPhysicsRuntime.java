package com.micaftic.morpher.client.animation.ribbon;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.render.ModelBoneView;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.Skeleton;
import dev.spm.core.scene.MolangValue;
import dev.spm.core.scene.PoseAnimationLibrary;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 每实体一份的「YSM 原生丝带 / 发丝物理」宿主接管层。
 *
 * <p>接在 {@code HostAnimationProcessor.tickAnimation} 每帧末尾：{@link ModelScenePose#writeBonePose}
 * 已经把内核姿态写进骨骼表、Kipfel / 控制器 procedural 覆盖都跑完之后，本类把作者写了物理公式的
 * 那批骨骼再叠一层角位移。它<b>只加不减</b>：读当前旋转、加上求解器给出的增量写回，所以</p>
 *
 * <ul>
 *   <li>静止时增量收敛到 0 → 骨骼就是绑定/动画姿态，不抖动、不漂移；</li>
 *   <li>包里本来把这条通道算成 0（timeline 不被执行）时，叠加就是「从静止开始动」；</li>
 *   <li>别的 clip 在这根骨骼上有正常关键帧时，那份动画不会被抹掉。</li>
 * </ul>
 *
 * <h2>状态生命周期</h2>
 * <ul>
 *   <li><b>模型切换 / 重载</b>：{@code HostAnimationProcessor.initModel} 重新调 {@link #install}，
 *       spec 与求解器状态一起换新；</li>
 *   <li><b>传送</b>（一跳超过 8 格）、<b>换维度</b>、<b>实体消失</b>：{@link #reset()}；</li>
 *   <li>状态全部是实例字段，没有静态可变状态 —— 多实体并发各算各的。</li>
 * </ul>
 *
 * <h2>开销</h2>
 * <p>模型没有物理通道时 {@link #install} 直接返回 {@code null}，调用点一次判空即结束（不分配、不遍历）。
 * 有通道时按固定 1/60 步长累计推进，单模型 200 链 × 16 节的量级见 {@code RibbonPhysicsSolver} 的
 * 常数表与自测；开启 {@code -Dsparkle_morpher.physicsTrace=true} 时每 60 步打一行
 * {@code [SM-PHYSICS] ribbon chains=N bones=M costMs=X}。</p>
 *
 * <h2>作者脚本接管（按通道让位）</h2>
 * <p>作者可能把<b>整条求解器</b>写在 timeline 的 Molang 里（莉奈娅：
 * {@code v.ribbonphy_X_rot = …} 之后由骨骼通道公式读出去）。宿主这套近似求解器一旦和作者
 * 同时写同一批骨骼，角度就会叠加。所以每推进一个 60 Hz 求解步，{@link RibbonAuthorDrive}
 * 会读一次内核变量表（{@link #update} 的第三个参数，只读不拷贝）：某条通道依赖的作者输出
 * 连续 {@link RibbonAuthorDrive#ACTIVE_STEPS} 步非零 → 该通道交给作者，宿主<b>不再写</b>
 * 这根骨骼；作者值连续 {@link RibbonAuthorDrive#IDLE_STEPS} 步回零 → 宿主接回，
 * 并先 {@link RibbonPhysicsSolver#resettle} 从静止重新收敛（不突变）。</p>
 *
 * <p>作者脚本完全不存在的包（绝大多数）走的是同一条路径，只是判定永远是「作者没在算」，
 * 行为与没有本功能时逐位相同。</p>
 */
public final class RibbonPhysicsRuntime {

    /** 与 {@code KipfelRuntime} / {@code AnimationProgramRuntime} 共用的诊断开关。 */
    private static final boolean TRACE = Boolean.getBoolean("sparkle_morpher.physicsTrace");
    private static final int LOG_EVERY_STEPS = 60;
    /** 单渲染帧最多补几步；掉帧/暂停后不追时间，避免螺旋追赶。 */
    private static final int MAX_STEPS_PER_FRAME = 4;
    private static final double TELEPORT_DISTANCE_SQUARED = 64.0;
    /** 单骨骼单帧最大角位移（度）：再大也肉眼不可信，直接钳。 */
    private static final double MAX_CHANNEL_DEGREES = 60.0;
    /** 加速度输入上限（方块/秒²）：把撞墙/爆炸那种尖峰压住。 */
    private static final float MAX_INPUT_ACCEL = 40.0f;

    private final HostAnimatable<?> owner;
    private final RibbonPhysicsSpec spec;
    private final RibbonPhysicsSolver solver;
    /** 每条通道「作者在算还是宿主在算」的状态机（含让位/接回阈值与日志去重）。 */
    private final RibbonAuthorDrive authorDrive;

    private @Nullable ModelScenePose boundPose;
    private ModelBoneView[] boundBones;
    private RibbonPhysicsSpec.Channel[] boundChannels;

    private @Nullable Object world;
    private double lastTime;
    private double pendingSeconds;
    private double lastX;
    private double lastY;
    private double lastZ;
    private boolean started;

    private int lastMotionTick = Integer.MIN_VALUE;
    private float lastVelocityX;
    private float lastVelocityY;
    private float lastVelocityZ;
    private boolean hasVelocity;
    private float accelX;
    private float accelY;
    private float accelZ;
    private float yawRate;

    private long logWindowSteps;
    private long logWindowNanos;

    private RibbonPhysicsRuntime(HostAnimatable<?> owner, RibbonPhysicsSpec spec) {
        this.owner = owner;
        this.spec = spec;
        this.solver = new RibbonPhysicsSolver(spec);
        this.boundBones = new ModelBoneView[0];
        this.boundChannels = spec.channels().toArray(new RibbonPhysicsSpec.Channel[0]);
        this.authorDrive = new RibbonAuthorDrive(spec);
        this.authorDrive.listener(this::onChannelDriveChanged);
    }

    /**
     * 装配期入口：从该模型已编译的片段里读出物理参数并建求解器。
     *
     * @return {@code null} 表示这个模型没有物理通道，调用点应当完全不参与每帧开销
     */
    public static @Nullable RibbonPhysicsRuntime install(
            @Nullable HostAnimatable<?> owner,
            @Nullable PoseAnimationLibrary library,
            @Nullable Skeleton skeleton, @Nullable RibbonPhysicsRuntime previous) {
        if (owner == null || library == null) {
            return null;
        }
        String identity = identityOf(owner);
        RibbonPhysicsSpec spec = cachedSpec(owner, library, skeleton, identity);
        var runtime = bind(owner, spec, previous);
        if (runtime == null || runtime == previous) return runtime;
        YesSteveModel.LOGGER.info(
                "[SM-PHYSICS] YSM-native ribbon channels are now solved by the host spring solver "
                        + "(model={} owner={} solver={} channels={} chains={} chainBones={} springs={} maxChain={}): "
                        + "these bones no longer stay at bind pose",
                identity, System.identityHashCode(owner), System.identityHashCode(runtime.solver),
                spec.channelCount(), spec.chainCount(), spec.chainBoneCount(),
                spec.springCount(), spec.maxChainLength());
        runtime.traceBinding("install");
        return runtime;
    }

    static @Nullable RibbonPhysicsRuntime bind(HostAnimatable<?> owner, RibbonPhysicsSpec spec,
                                              @Nullable RibbonPhysicsRuntime previous) {
        if (owner instanceof com.micaftic.morpher.client.entity.IPreviewAnimatable || !spec.enabled()) {
            return null;
        }
        // A reassembled pack may have a new library but the exact same cached spec.
        if (previous != null && previous.owner == owner && previous.spec == spec) {
            return previous.rebindPose();
        }
        return new RibbonPhysicsRuntime(owner, spec);
    }

    /** Rebind only for the same owner and library or identical cached physics spec. */
    public synchronized RibbonPhysicsRuntime rebindPose() {
        this.boundPose = null;
        java.util.Arrays.fill(this.boundBones, null);
        traceBinding("reuse");
        return this;
    }

    private void traceBinding(String action) {
        if (TRACE) {
            YesSteveModel.LOGGER.info("[SM-PHYSICS] action={} model={} owner={} solver={}",
                    action, identityOf(this.owner), System.identityHashCode(this.owner),
                    System.identityHashCode(this.solver));
        }
    }

    /**
     * Parsed channel spec per animation library.
     *
     * <p>The parse walks every clip of the library, so it is a property of the <em>model</em>: two
     * entities wearing the same pack produced byte-identical specs, yet every bind re-ran the whole
     * walk on the render thread (field log 2026-12-08: 25 of 305 frozen-frame dumps had
     * {@code RibbonPhysicsParser.collectChannels} innermost). Cached by library identity with the
     * skeleton size folded in, because a library is built for exactly one skeleton.</p>
     */
    private static RibbonPhysicsSpec cachedSpec(HostAnimatable<?> owner, PoseAnimationLibrary library,
            @Nullable Skeleton skeleton, String identity) {
        int boneCount = skeleton == null ? -1 : skeleton.boneCount();
        // Key by pack content, not by the library object: servers that re-send model state (and the lazy
        // CPU cache evicting a pack) hand us a brand-new assembly + library for a pack already parsed.
        Integer hashId = contentKey(owner);
        Object key = hashId != null ? hashId : library;
        synchronized (SPEC_CACHE) {
            CachedSpec cached = SPEC_CACHE.get(key);
            if (cached != null && cached.boneCount() == boneCount) {
                return cached.spec();
            }
        }
        List<RawYsmModel.RawAnimation> clips = new ArrayList<>();
        for (String name : library.names()) {
            ClipSpec clip = owner.getAnimation(name);
            if (clip != null && clip.raw() != null) {
                clips.add(clip.raw());
            }
        }
        RibbonPhysicsSpec spec = RibbonPhysicsParser.parse(identity, clips, skeleton);
        synchronized (SPEC_CACHE) {
            SPEC_CACHE.put(key, new CachedSpec(boneCount, spec));
        }
        return spec;
    }

    /** Pack content hash when the owner can name its assembly, else {@code null} (falls back to identity). */
    private static @Nullable Integer contentKey(HostAnimatable<?> owner) {
        if (owner instanceof com.micaftic.morpher.client.entity.SpmEntity<?> entity) {
            var assembly = entity.getModelAssembly();
            var data = assembly == null ? null : assembly.getModelData();
            int hashId = data == null ? 0 : data.getHashId();
            if (hashId != 0) {
                return hashId;
            }
        }
        return null;
    }

    private record CachedSpec(int boneCount, RibbonPhysicsSpec spec) { }

    private static final java.util.Map<Object, CachedSpec> SPEC_CACHE =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<Object, CachedSpec> eldest) {
                    return size() > 128;
                }
            });


    private static String identityOf(HostAnimatable<?> owner) {
        if (owner instanceof com.micaftic.morpher.client.entity.SpmEntity<?> identified) {
            String id = identified.getModelId();
            if (id != null && !id.isBlank()) {
                return id;
            }
        }
        return "unknown";
    }

    /** 被接管的骨骼通道数（诊断用）。 */
    public int channelCount() {
        return this.spec.channelCount();
    }    /** 丝带链数（诊断用）。 */
    public int chainCount() {
        return this.spec.chainCount();
    }

    /** 丝带链骨骼总数（诊断用）。 */
    public int chainBoneCount() {
        return this.spec.chainBoneCount();
    }

    /** 标量弹簧族数量（诊断用）。 */
    public int springCount() {
        return this.spec.springCount();
    }

    /** 每帧调用：推进固定步长并把增量叠到骨骼上（没有作者变量表的旧调用点）。 */
    public synchronized void update(@Nullable HostActionEvent<?> event, @Nullable ModelScenePose pose) {
        update(event, pose, null);
    }

    /**
     * 每帧调用：推进固定步长，按通道判定「作者是否在算」，再决定写不写骨骼。
     *
     * @param authoredVariables 内核当前变量表（{@code CodedAnimationCollection#typedVariables()}），
     *                          只读、不拷贝；{@code null} 表示拿不到表，全部通道按宿主自己算
     */
    public synchronized void update(
            @Nullable HostActionEvent<?> event,
            @Nullable ModelScenePose pose,
            @Nullable Map<String, MolangValue> authoredVariables) {
        if (pose == null || event == null) {
            return;
        }
        Entity entity = this.owner.entity;
        if (entity == null) {
            return;
        }
        if (entity.isRemoved()) {
            this.solver.reset();
            this.started = false;
            return;
        }
        Object currentWorld = entity.level();
        double px = entity.getX();
        double py = entity.getY();
        double pz = entity.getZ();
        if (this.world != null) {
            double moved = square(px - this.lastX) + square(py - this.lastY) + square(pz - this.lastZ);
            if (this.world != currentWorld || moved > TELEPORT_DISTANCE_SQUARED) {
                reset();
            }
        }
        this.world = currentWorld;
        this.lastX = px;
        this.lastY = py;
        this.lastZ = pz;

        double now = ((double) event.getTickCount() + event.getPartialTick()) / 20.0;
        if (!this.started) {
            this.started = true;
            this.lastTime = now;
        }
        double delta = now - this.lastTime;
        this.lastTime = now;
        if (delta < 0.0 || delta > 1.0) {
            // seek / 暂停恢复 / 时间倒退：不要用大帧补算，直接回到绑定姿态重新收敛。
            this.solver.reset();
            this.pendingSeconds = 0.0;
            delta = 0.0;
        }
        this.pendingSeconds = Math.min(this.pendingSeconds + delta, RibbonPhysicsSolver.STEP_SECONDS * MAX_STEPS_PER_FRAME);

        int steps = 0;
        if (this.authorDrive.allChannelsAuthored()) {
            // Every channel is currently authored by the model's own timeline: advance the fixed 60 Hz
            // cadence for ownership observation without integrating the redundant host spring chains.
            while (this.pendingSeconds >= RibbonPhysicsSolver.STEP_SECONDS && steps < MAX_STEPS_PER_FRAME) {
                this.pendingSeconds -= RibbonPhysicsSolver.STEP_SECONDS;
                steps++;
            }
            if (steps > 0) {
                this.authorDrive.observe(authoredVariables);
            }
            if (this.authorDrive.allChannelsAuthored()) {
                return;
            }
            steps = 0;
        }

        if (this.lastMotionTick == entity.tickCount && this.pendingSeconds < RibbonPhysicsSolver.STEP_SECONDS) {
            applyToPose(pose);
            return;
        }
        RibbonPhysicsSolver.Motion motion = sampleMotion(entity);

        long start = TRACE ? System.nanoTime() : 0L;
        while (this.pendingSeconds >= RibbonPhysicsSolver.STEP_SECONDS && steps < MAX_STEPS_PER_FRAME) {
            this.solver.step(motion);
            this.pendingSeconds -= RibbonPhysicsSolver.STEP_SECONDS;
            steps++;
        }
        if (steps > 0) {
            // 只在真的推进了 60 Hz 求解步时判定作者状态：高刷帧不会把「3 帧」压成 12 ms。
            // 读取的是内核已有的变量表（一次 Map.get / 变量），不重扫 timeline、不分配。
            this.authorDrive.observe(authoredVariables);
        }
        applyToPose(pose);
        if (TRACE) {
            this.logWindowSteps += Math.max(1, steps);
            this.logWindowNanos += System.nanoTime() - start;
            if (this.logWindowSteps >= LOG_EVERY_STEPS) {
                double costMs = this.logWindowNanos / 1.0e6 / this.logWindowSteps;
                int authored = this.authorDrive.authoredCount();
                YesSteveModel.LOGGER.info("[SM-PHYSICS] ribbon chains={} bones={} costMs={} authored={}{}",
                        this.spec.chainCount(), this.spec.chainBoneCount(),
                        String.format(java.util.Locale.ROOT, "%.3f", costMs),
                        authored,
                        authored > 0 ? " channels[" + this.authorDrive.summary() + "]" : "");
                this.logWindowSteps = 0L;
                this.logWindowNanos = 0L;
            }
        }
    }

    /** 状态清零（模型重载、传送、换维度、实体消失）。 */
    public synchronized void reset() {
        this.solver.reset();
        this.pendingSeconds = 0.0;
        this.started = false;
        this.hasVelocity = false;
        this.lastMotionTick = Integer.MIN_VALUE;
        this.accelX = 0.0f;
        this.accelY = 0.0f;
        this.accelZ = 0.0f;
        this.yawRate = 0.0f;
    }

    /**
     * 探针 / 诊断用：不需要渲染侧（{@code Skeleton} 传 {@code null}，链退化为单节），
     * 直接对原始 clip 文本解析一次并返回摘要，便于与 {@code tools/pack_audit.py} 对账。
     */
    public static String probeSummary(@Nullable String identity,
                                      @Nullable java.util.Collection<RawYsmModel.RawAnimation> clips) {
        RibbonPhysicsSpec spec = RibbonPhysicsParser.parse(identity, clips, null);
        return "enabled=" + spec.enabled()
                + " channels=" + spec.channelCount()
                + " springs=" + spec.springCount()
                + " chainsWithoutSkeleton=" + spec.chainCount()
                + " variables=" + spec.variables().size()
                + " samples=" + spec.variables().stream().limit(4).toList();
    }

    /** 探针用：解析出的骨骼通道名（诊断口径对账）。 */
    public static List<String> probeChannelBones(
            @Nullable java.util.Collection<RawYsmModel.RawAnimation> clips) {
        RibbonPhysicsSpec spec = RibbonPhysicsParser.parse("probe", clips, null);
        List<String> bones = new ArrayList<>(spec.channelCount());
        for (RibbonPhysicsSpec.Channel channel : spec.channels()) {
            bones.add(channel.bone());
        }
        return bones;
    }

    // ── 激励 ────────────────────────────────────────────────────────────

    /**
     * 把实体运动换成模型局部坐标下的加速度。
     *
     * <p>速度取「本 tick 位移 × 20」（方块/秒），加速度取相邻 tick 的差 × 20（方块/秒²）。
     * 加速度只在 tick 边界更新——同一 tick 内补的多帧拿同一份激励，避免把「速度为常量」误算成
     * 零加速度而丢掉驱动。</p>
     */
    private RibbonPhysicsSolver.Motion sampleMotion(Entity entity) {
        float vx = (float) ((entity.getX() - entity.xo) * 20.0);
        float vy = (float) ((entity.getY() - entity.yo) * 20.0);
        float vz = (float) ((entity.getZ() - entity.zo) * 20.0);
        int tick = entity.tickCount;
        if (tick != this.lastMotionTick) {
            if (this.hasVelocity) {
                this.accelX = (vx - this.lastVelocityX) * 20.0f;
                this.accelY = (vy - this.lastVelocityY) * 20.0f;
                this.accelZ = (vz - this.lastVelocityZ) * 20.0f;
            }
            this.lastVelocityX = vx;
            this.lastVelocityY = vy;
            this.lastVelocityZ = vz;
            this.lastMotionTick = tick;
            this.hasVelocity = true;
            this.yawRate = (float) (Mth.wrapDegrees(entity.getYRot() - entity.yRotO) * 20.0);
        }
        float yaw = (float) Math.toRadians(entity.getYRot());
        float sin = (float) Math.sin(yaw);
        float cos = (float) Math.cos(yaw);
        // Minecraft 朝向约定：forward = (-sin, 0, cos)，right = (cos, 0, sin)。
        float forward = -sin * this.accelX + cos * this.accelZ;
        float right = cos * this.accelX + sin * this.accelZ;
        return new RibbonPhysicsSolver.Motion(
                RibbonPhysicsSolver.clamp(forward, -MAX_INPUT_ACCEL, MAX_INPUT_ACCEL),
                RibbonPhysicsSolver.clamp(this.accelY, -MAX_INPUT_ACCEL, MAX_INPUT_ACCEL),
                RibbonPhysicsSolver.clamp(right, -MAX_INPUT_ACCEL, MAX_INPUT_ACCEL),
                Math.clamp(this.yawRate, -1200.0f, 1200.0f));
    }

    // ── 写姿态 ──────────────────────────────────────────────────────────

    /** 已让位给作者脚本的通道数（诊断用）。 */
    public int authoredChannelCount() {
        return this.authorDrive.authoredCount();
    }

    /**
     * 通道控制权切换。每个通道每次切换<b>恰好一条</b>日志：接回需要连续 30 个求解步回零，
     * 所以同一条通道最快 0.5 秒才可能再切换一次，不会刷屏。
     *
     * <p>让位时不改求解器状态（不写骨骼，状态留着也无害）；接回时先
     * {@link RibbonPhysicsSolver#resettle} 清零该通道的链节/弹簧并保持几步输出 0，
     * 避免从作者的摆动态瞬间跳到宿主的近似态。</p>
     */
    private void onChannelDriveChanged(int channel, String bone, boolean authoredByModel) {
        if (authoredByModel) {
            YesSteveModel.LOGGER.debug("[SM-PHYSICS] ribbon channel '{}' now driven by the model's own "
                    + "timeline (host solver standing down)", bone);
            return;
        }
        this.solver.resettle(bone, this.authorDrive.variablesOf(channel));
        YesSteveModel.LOGGER.debug("[SM-PHYSICS] ribbon channel '{}' authored values went idle; "
                + "host solver resumed", bone);
    }

    private void applyToPose(ModelScenePose pose) {
        if (this.boundPose != pose) {
            bindPose(pose);
        }
        RibbonExpression.Lookup lookup = this.solver.lookup();
        for (int i = 0; i < this.boundChannels.length; i++) {
            if (this.authorDrive.authoredByModel(i)) {
                // 作者脚本自己在算这条通道：内核已经把这批角度写进骨骼，宿主再加一层增量就是叠加。
                continue;
            }
            ModelBoneView bone = this.boundBones[i];
            if (bone == null) {
                continue;
            }
            RibbonPhysicsSpec.Channel channel = this.boundChannels[i];
            double dx = channel.x().evaluate(lookup);
            double dy = channel.y().evaluate(lookup);
            double dz = channel.z().evaluate(lookup);
            if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
                continue;
            }
            // 作者单位（度）→ 宿主存储（弧度），符号与 YsmGeometryParsing 一致：(-x, -y, +z)。
            float rx = (float) -Math.toRadians(clampDegrees(dx));
            float ry = (float) -Math.toRadians(clampDegrees(dy));
            float rz = (float) Math.toRadians(clampDegrees(dz));
            bone.setRotation(bone.getRotationX() + rx, bone.getRotationY() + ry, bone.getRotationZ() + rz);
        }
    }

    private void bindPose(ModelScenePose pose) {
        this.boundPose = pose;
        ModelBoneView[] bones = new ModelBoneView[this.boundChannels.length];
        for (int i = 0; i < this.boundChannels.length; i++) {
            bones[i] = pose.getBone(this.boundChannels[i].bone());
        }
        this.boundBones = bones;
    }

    private static double clampDegrees(double degrees) {
        return degrees < -MAX_CHANNEL_DEGREES ? -MAX_CHANNEL_DEGREES
                : (degrees > MAX_CHANNEL_DEGREES ? MAX_CHANNEL_DEGREES : degrees);
    }

    private static double square(double value) {
        return value * value;
    }
}
