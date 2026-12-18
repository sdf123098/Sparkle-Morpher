package com.micaftic.morpher.client.animation.ribbon;

import dev.spm.core.scene.MolangValue;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「作者自己在算、宿主让位」的<b>每通道状态机</b>。
 *
 * <h2>为什么需要它</h2>
 * <p>莉奈娅这类包把<b>整条丝带物理写在 timeline 的 Molang 里</b>：
 * {@code v.ribbonphy_LeftMahua_rot = fn.QuaternionToOl(...)} 之后由骨骼通道公式
 * {@code "-v.ribbonphy_LeftMahua_rot.x"} 读出去。宿主内的 {@link RibbonPhysicsRuntime} 是
 * 按作者参数重建的<b>近似</b>求解器；一旦作者的 timeline 真的跑起来，两边就会同时写同一批骨骼，
 * 角度叠加、互相打架。</p>
 *
 * <p>判据只有一条：<b>这条通道依赖的作者输出变量，内核变量表里是否还在动</b>。
 * 宿主求解器只写自己的变量表，从不写内核变量表，所以内核表里的
 * {@code ribbonphy_<bone>_rot.x} / {@code l1_p0} 等只可能来自作者脚本（timeline / 控制器）。</p>
 *
 * <h2>阈值与理由</h2>
 * <ul>
 *   <li>{@link #ACTIVE_STEPS} = 3 个 60 Hz 求解步（50 ms）：判据是「作者输出变量 |值| &gt;
 *       {@link #EPSILON}」连续 3 步。单帧非零可能是脚本刚起手或一次孤立写；作者真实的弹簧输出是
 *       <b>连续</b>非零的，连续 3 步就能区分。取 3 而不是 1，代价只有 50 ms（肉眼不可察），
 *       换来不会因为一次孤立写就把控制权交出去。</li>
 *   <li>{@link #IDLE_STEPS} = 30 个求解步（500 ms）：阻尼弹簧每个振荡周期都会过零 1–2 帧，
 *       门限太短会在摆动的零点处来回抢控制权；30 步（≈1 个 2 Hz 周期）能整段跨过零点。
 *       反过来，作者脚本真的停手（时间线结束 / 换了没有物理的 clip）时半秒内由宿主接回，
 *       低于「头发僵住」的可感阈值。</li>
 *   <li>接回要求「恒零」而不是「不再变化」：作者把一个<b>非零常量</b>留在变量表里（脚本停在
 *       某个姿态），说明作者仍在管这条通道，宿主再叠一层增量就是叠加错误。只有回零才是
 *       「作者不管了」的可靠信号。</li>
 *   <li>因此不用「相对上一帧变化」当活跃信号：弹簧衰减到零那一帧也是「变化」，会被误当作者
 *       还在算，反而让 {#ACTIVE_STEPS} 抗孤立写的意义失效（一次孤立写 + 两帧衰减就凑够 3 步）。
 *       绝对值判据既覆盖「非零」，也天然覆盖「持续变化」，且不会把过零当成活跃。</li>
 *   <li>计数单位是 <b>60 Hz 求解步</b>而不是渲染帧：高刷屏 240 fps 下「3 帧」只有 12 ms，
 *       会让阈值随帧率漂移。{@link RibbonPhysicsRuntime} 只在真的推进了求解步的那次 update
 *       里调用 {@link #observe}，所以这里的步数就是固定的 1/60 秒。</li>
 * </ul>
 *
 * <h2>开销</h2>
 * <p>每个通道每步只做「作者输出变量个数」（1–3）次 {@code HashMap.get} + 比较，
 * 不分配、不遍历 timeline、不查字符串表以外的任何结构。200 通道 600 变量量级每步
 * ~20 µs（见 {@code RibbonPhysicsAuthorDriveTest} 的计时断言）。</p>
 *
 * <p>纯状态机、无 MC 依赖、每实体一份（经 {@link RibbonPhysicsRuntime} 持有）。</p>
 */
final class RibbonAuthorDrive {

    /**
     * 连续多少个 60 Hz 求解步看到作者输出「非零 / 变化」，判定作者脚本在跑。
     * 3 步 = 50 ms：滤掉孤立写，又快到看不出接管过程。
     */
    static final int ACTIVE_STEPS = 3;
    /**
     * 连续多少个求解步作者输出恒零，判定作者脚本停手、宿主接回。
     * 30 步 = 500 ms：跨过阻尼弹簧的过零点，又不至于让停在原地的丝带看起来僵住。
     */
    static final int IDLE_STEPS = 30;
    /** 「非零 / 变化」门限（度）：作者静止时写的是精确 0，1e-6 足够滤掉浮点噪声。 */
    static final double EPSILON = 1.0e-6;

    /** 状态切换回调：每通道每次切换<b>恰好一次</b>；测试注入 recorder 断言，不解析日志文本。 */
    interface Listener {
        void channelDriveChanged(int channel, String bone, boolean authoredByModel);
    }

    private final String[] bones;
    private final String[][] variables;
    private final int[] activeStreak;
    private final int[] idleStreak;
    private final boolean[] authored;
    private int authoredCount;
    private @Nullable Listener listener;

    RibbonAuthorDrive(RibbonPhysicsSpec spec) {
        List<RibbonPhysicsSpec.Channel> channels = spec.channels();
        int count = channels.size();
        this.bones = new String[count];
        this.variables = new String[count][];
        this.activeStreak = new int[count];
        this.idleStreak = new int[count];
        this.authored = new boolean[count];
        Set<String> outputs = solverOutputsOf(spec);
        for (int i = 0; i < count; i++) {
            this.bones[i] = channels.get(i).bone();
            this.variables[i] = drivenVariablesOf(channels.get(i), outputs);
        }
    }

    /** 求解器会写出的全部变量（链节点的 {@code <base>.x/.y/.z} + 弹簧族）——装配期算一次。 */
    private static Set<String> solverOutputsOf(RibbonPhysicsSpec spec) {
        Set<String> outputs = new LinkedHashSet<>();
        for (RibbonPhysicsSpec.SpringDef spring : spec.springs()) {
            outputs.add(spring.variable());
        }
        for (RibbonPhysicsSpec.Chain chain : spec.chains()) {
            for (RibbonPhysicsSpec.ChainNode node : chain.nodes()) {
                outputs.add(node.outputBase() + ".x");
                outputs.add(node.outputBase() + ".y");
                outputs.add(node.outputBase() + ".z");
            }
        }
        return outputs;
    }

    /**
     * 该通道依赖的<b>作者输出变量</b>：通道公式里引用、且属于求解器输出族的那些名字。
     *
     * <p>这样自动排除作者写死的静态参数（{@code v.ribbonphy_pLen} /
     * {@code v.L1_F} 这类只在装配期读一次的常量）——把它们当活跃信号会永远误判。</p>
     */
    private static String[] drivenVariablesOf(RibbonPhysicsSpec.Channel channel, Set<String> outputs) {
        Set<String> driven = new LinkedHashSet<>();
        for (RibbonExpression expression : new RibbonExpression[]{channel.x(), channel.y(), channel.z()}) {
            if (expression == null) {
                continue;
            }
            for (String variable : expression.variables()) {
                if (outputs.contains(variable)) {
                    driven.add(variable);
                }
            }
        }
        return driven.toArray(new String[0]);
    }

    void listener(@Nullable Listener listener) {
        this.listener = listener;
    }

    int channelCount() {
        return this.bones.length;
    }

    String bone(int channel) {
        return this.bones[channel];
    }

    /** 该通道依赖的作者输出变量（诊断 / 让位后重新 settle 用）。 */
    String[] variablesOf(int channel) {
        return this.variables[channel];
    }

    /** {@code true} = 该通道由作者脚本驱动，宿主不得再写这根骨骼。 */
    boolean authoredByModel(int channel) {
        return this.authored[channel];
    }

    /** 已经让位给作者脚本的通道数（诊断用）。 */
    int authoredCount() {
        return this.authoredCount;
    }

    /** {@code true} 当本模型全部物理通道目前都由作者脚本接管，宿主求解器无需再步进。 */
    boolean allChannelsAuthored() {
        return this.bones.length > 0 && this.authoredCount >= this.bones.length;
    }

    /**
     * 推进一步判定（只在真的推进了 1/60 秒求解步时调用，见 {@link RibbonPhysicsRuntime#update}）。
     *
     * @param authoredVariables 内核当前的变量表（{@code CodedAnimationCollection#typedVariables()}，
     *                          只读、不拷贝）；{@code null} 表示拿不到表，按「作者没在算」处理
     */
    void observe(@Nullable Map<String, MolangValue> authoredVariables) {
        int count = this.bones.length;
        for (int channel = 0; channel < count; channel++) {
            String[] names = this.variables[channel];
            if (names.length == 0) {
                // 通道公式只引用常量 / 静态参数：作者无从「驱动」它，宿主永远是自己算。
                continue;
            }
            boolean active = readActive(authoredVariables, names);
            if (active) {
                this.idleStreak[channel] = 0;
                if (!this.authored[channel] && ++this.activeStreak[channel] >= ACTIVE_STEPS) {
                    transition(channel, true);
                }
            } else {
                this.activeStreak[channel] = 0;
                if (this.authored[channel] && ++this.idleStreak[channel] >= IDLE_STEPS) {
                    transition(channel, false);
                }
            }
        }
    }

    /** 读该通道的全部作者输出变量：任一「非零」即视为作者在算这根骨骼。 */
    private boolean readActive(@Nullable Map<String, MolangValue> authoredVariables, String[] names) {
        for (String name : names) {
            MolangValue value = authoredVariables == null ? null : authoredVariables.get(name);
            if (value == null) {
                continue;
            }
            double number = value.number();
            if (Double.isFinite(number) && Math.abs(number) > EPSILON) {
                return true;
            }
        }
        return false;
    }

    private void transition(int channel, boolean authoredByModel) {
        this.authored[channel] = authoredByModel;
        this.authoredCount += authoredByModel ? 1 : -1;
        this.idleStreak[channel] = 0;
        this.activeStreak[channel] = 0;
        Listener sink = this.listener;
        if (sink != null) {
            sink.channelDriveChanged(channel, this.bones[channel], authoredByModel);
        }
    }

    /** 诊断：每个通道当前状态的一行摘要（{@code bone=authored|host}）。 */
    String summary() {
        StringBuilder text = new StringBuilder(this.bones.length * 12);
        for (int channel = 0; channel < this.bones.length; channel++) {
            if (channel > 0) {
                text.append(' ');
            }
            text.append(this.bones[channel]).append(this.authored[channel] ? "=authored" : "=host");
        }
        return text.toString();
    }
}
