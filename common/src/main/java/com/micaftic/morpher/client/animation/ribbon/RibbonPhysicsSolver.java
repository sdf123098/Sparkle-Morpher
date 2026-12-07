package com.micaftic.morpher.client.animation.ribbon;

import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 丝带 / 发丝弹簧求解器：<b>按作者参数重建的等价实现，不是 YSM 原生 C++ 的字节级复刻</b>。
 *
 * <p>YSM 的丝带物理在闭源原生侧，拿不到源码。能拿到的只有作者导出的包本身：他把整条物理写在
 * clip 的 timeline 里（莉奈娅 {@code ribbonphy_new_name} 一条时间线 4650 条语句、776 KB），
 * 宿主既没有能力也没有必要跑那段 Molang（它写 {@code v.*} 结构体字段、调用包里自定义的
 * {@code fn.*}，{@code AnimationProgramAnalyzer} 的 fail-closed 静态分析按设计拒收）。所以这里把
 * <b>作者写的参数</b>读出来，用宿主侧固定步长的弹簧模型复现同一类形变：</p>
 *
 * <h2>模型</h2>
 * <p>每节骨骼是一个带阻尼的角弹簧（俯仰 X / 横滚 Z 各一个自由度），激励来自实体在模型局部坐标系里的
 * 加速度与偏航角速度；上一节的偏角按耦合系数传给下一节，形成鞭梢效应：</p>
 * <pre>
 * θ̈ = ω²·(A·d − θ) − 2ζω·θ̇          ω = 2πf
 * d  = clamp(signal / REFERENCE_ACCEL, −1, 1) + 0.45·θ_parent / A
 * </pre>
 * <p>半隐式欧拉，固定 {@code dt = 1/60}，配合 {@code ysm.first_order(…, response)} 反推出的频率
 * （{@code f = 1/(2π·response)}，语义与宿主 {@code FirstOrder} 的指数平滑一致）。</p>
 *
 * <h2>稳定性</h2>
 * <ul>
 *   <li>固定步长 1/60，不随渲染帧率变化；</li>
 *   <li>角速度上限 {@link #MAX_RATE_DEGREES_PER_SECOND}、偏角上限 = 该节参考幅度 × 1.5；</li>
 *   <li>任何一步出现 NaN/Inf 立即把该节归零（{@link #sanitize()}），不让污染扩散；</li>
 *   <li>静止输入下所有量收敛到 0（绑定姿态），不抖动、不漂移。</li>
 * </ul>
 *
 * <p>纯数学、无 MC 依赖、每实例一份状态（每实体一个求解器）。</p>
 */
final class RibbonPhysicsSolver {

    /** 固定步长（秒）。 */
    static final float STEP_SECONDS = 1.0f / 60.0f;
    /** 单节角速度上限（度/秒）。 */
    static final float MAX_RATE_DEGREES_PER_SECOND = 1200.0f;
    /** 参考加速度（方块/秒²）：达到它时驱动量饱和到 ±1。 */
    static final float REFERENCE_ACCEL = 8.0f;
    /** 模型刚装配 / 重载后的静置步数：与作者 {@code ribbonphy_<clip>_init<3} 的收敛窗口同量级。 */
    static final int SETTLE_STEPS = 3;
    /** 父节偏角耦合到子节的比例（鞭梢）。 */
    static final float PARENT_COUPLING = 0.45f;

    /**
     * 一帧的激励，全部取「模型局部坐标系」下的量。
     *
     * @param forward 前后向加速度（方块/秒²），正 = 向模型面向方向
     * @param up      竖直加速度（方块/秒²），正 = 向上
     * @param right   左右向加速度（方块/秒²），正 = 向模型右手边
     * @param yawRate 偏航角速度（度/秒）
     */
    record Motion(float forward, float up, float right, float yawRate) {
        static final Motion REST = new Motion(0.0f, 0.0f, 0.0f, 0.0f);

        boolean isFinite() {
            return Float.isFinite(this.forward) && Float.isFinite(this.up)
                    && Float.isFinite(this.right) && Float.isFinite(this.yawRate);
        }
    }

    private final RibbonPhysicsSpec spec;

    private final float[] springAngle;
    private final float[] springRate;

    private final float[][] chainAngleX;
    private final float[][] chainAngleZ;
    private final float[][] chainRateX;
    private final float[][] chainRateZ;

    private final Map<String, Integer> slotByName;
    private final float[] values;
    private final RibbonExpression.Lookup lookup = this::value;

    /**
     * 作者脚本停手后「重新 settle」用的保持计数：让位 → 接回时把该通道的状态清零，
     * 并把输出的 0 再保持 {@link #SETTLE_STEPS} 步，避免接回瞬间从摆动姿态跳到零。
     */
    private final int[] springHold;
    private final int[][] chainHold;
    /** 骨骼名 → {链索引, 节索引}：接回时按骨骼定位要清零的那一节。 */
    private final Map<String, int[]> chainSlotByBone;
    /** 弹簧变量名 → 弹簧索引。 */
    private final Map<String, Integer> springSlotByName;

    private int steps;

    RibbonPhysicsSolver(RibbonPhysicsSpec spec) {
        this.spec = spec;
        int springs = spec.springs().size();
        this.springAngle = new float[springs];
        this.springRate = new float[springs];
        this.springHold = new int[springs];
        this.springSlotByName = new LinkedHashMap<>(Math.max(4, springs * 2));
        for (int i = 0; i < springs; i++) {
            this.springSlotByName.put(spec.springs().get(i).variable(), i);
        }
        int chains = spec.chainCount();
        this.chainAngleX = new float[chains][];
        this.chainAngleZ = new float[chains][];
        this.chainRateX = new float[chains][];
        this.chainRateZ = new float[chains][];
        this.chainHold = new int[chains][];
        this.chainSlotByBone = new LinkedHashMap<>(Math.max(4, spec.chainBoneCount() * 2));
        for (int i = 0; i < chains; i++) {
            int nodes = spec.chains().get(i).size();
            this.chainAngleX[i] = new float[nodes];
            this.chainAngleZ[i] = new float[nodes];
            this.chainRateX[i] = new float[nodes];
            this.chainRateZ[i] = new float[nodes];
            this.chainHold[i] = new int[nodes];
            for (int node = 0; node < nodes; node++) {
                this.chainSlotByBone.putIfAbsent(
                        spec.chains().get(i).nodes().get(node).bone(), new int[]{i, node});
            }
        }
        this.slotByName = new LinkedHashMap<>();
        int index = 0;
        for (String variable : spec.variables()) {
            this.slotByName.put(variable, index++);
        }
        this.values = new float[this.slotByName.size()];
    }

    RibbonPhysicsSpec spec() {
        return this.spec;
    }

    RibbonExpression.Lookup lookup() {
        return this.lookup;
    }

    int steps() {
        return this.steps;
    }

    /** 模型切换 / 重载 / 传送 / 实体消失：状态清零，下一次输出就是绑定姿态。 */
    void reset() {
        java.util.Arrays.fill(this.springAngle, 0.0f);
        java.util.Arrays.fill(this.springRate, 0.0f);
        java.util.Arrays.fill(this.springHold, 0);
        for (int i = 0; i < this.chainAngleX.length; i++) {
            java.util.Arrays.fill(this.chainAngleX[i], 0.0f);
            java.util.Arrays.fill(this.chainAngleZ[i], 0.0f);
            java.util.Arrays.fill(this.chainRateX[i], 0.0f);
            java.util.Arrays.fill(this.chainRateZ[i], 0.0f);
            java.util.Arrays.fill(this.chainHold[i], 0);
        }
        java.util.Arrays.fill(this.values, 0.0f);
        this.steps = 0;
    }

    /**
     * 作者脚本停手、宿主要接回某条通道时的「重新 settle」。
     *
     * <p>把该骨骼所在的链节与它引用的弹簧族状态清零（角、角速度一起清，避免带着作者的
     * 摆动速度冲出去），然后再保持输出 0 {@link #SETTLE_STEPS} 步。于是接回的那几帧
     * 增量是 0（不会从作者的摆动态瞬间跳到宿主的近似态），之后按弹簧自己的加速度平滑收敛。</p>
     *
     * @param bone      要接回的骨骼（不在任何链上时忽略）
     * @param variables 该通道公式依赖的变量（只对弹簧族生效）
     */
    void resettle(@Nullable String bone, @Nullable String[] variables) {
        if (!this.spec.enabled()) {
            return;
        }
        if (bone != null) {
            int[] slot = this.chainSlotByBone.get(bone);
            if (slot != null) {
                int chain = slot[0];
                int node = slot[1];
                this.chainAngleX[chain][node] = 0.0f;
                this.chainAngleZ[chain][node] = 0.0f;
                this.chainRateX[chain][node] = 0.0f;
                this.chainRateZ[chain][node] = 0.0f;
                this.chainHold[chain][node] = SETTLE_STEPS;
            }
        }
        if (variables != null) {
            for (String variable : variables) {
                Integer slot = this.springSlotByName.get(variable);
                if (slot == null) {
                    continue;
                }
                this.springAngle[slot] = 0.0f;
                this.springRate[slot] = 0.0f;
                this.springHold[slot] = SETTLE_STEPS;
            }
        }
    }

    /** 推进一步（固定 1/60）；{@code motion} 里的非有限值按静止处理，不传播 NaN。 */
    void step(@Nullable Motion motion) {
        if (!this.spec.enabled()) {
            return;
        }
        Motion input = motion == null || !motion.isFinite() ? Motion.REST : motion;
        float dt = STEP_SECONDS;
        this.steps++;

        stepSprings(input, dt);
        stepChains(input, dt);
        sanitize();
        publish();
        releaseHolds();
    }

    /** 保持计数每步递减：{@code resettle} 之后的前 {@link #SETTLE_STEPS} 步输出仍然是 0。 */
    private void releaseHolds() {
        for (int i = 0; i < this.springHold.length; i++) {
            if (this.springHold[i] > 0) {
                this.springHold[i]--;
            }
        }
        for (int chain = 0; chain < this.chainHold.length; chain++) {
            for (int node = 0; node < this.chainHold[chain].length; node++) {
                if (this.chainHold[chain][node] > 0) {
                    this.chainHold[chain][node]--;
                }
            }
        }
    }

    private void stepSprings(Motion motion, float dt) {
        for (int i = 0; i < this.springAngle.length; i++) {
            RibbonPhysicsSpec.SpringDef spring = this.spec.springs().get(i);
            double omega = 2.0 * Math.PI * spring.frequency();
            float signal = switch (spring.axis()) {
                case 0 -> -(motion.forward() * 0.7f + motion.up() * 0.5f);
                case 2 -> motion.right() + motion.yawRate() * 0.02f;
                default -> motion.right();
            };
            float drive = clamp(signal / REFERENCE_ACCEL, -1.0f, 1.0f);
            float rest = spring.rest();
            float target = rest * drive;
            float accel = (float) (omega * omega * (target - this.springAngle[i])
                    - 2.0 * spring.damping() * omega * this.springRate[i]);
            this.springRate[i] += accel * dt;
            this.springRate[i] = clamp(this.springRate[i], -MAX_RATE_DEGREES_PER_SECOND,
                    MAX_RATE_DEGREES_PER_SECOND);
            this.springAngle[i] += this.springRate[i] * dt;
            this.springAngle[i] = clamp(this.springAngle[i], -rest * 1.5f, rest * 1.5f);
        }
    }

    private void stepChains(Motion motion, float dt) {
        float signalX = -(motion.forward() * 0.7f + motion.up() * 0.5f);
        float signalZ = motion.right() + motion.yawRate() * 0.02f;
        for (int chainIndex = 0; chainIndex < this.chainAngleX.length; chainIndex++) {
            RibbonPhysicsSpec.Chain chain = this.spec.chains().get(chainIndex);
            float parentX = 0.0f;
            float parentZ = 0.0f;
            for (int nodeIndex = 0; nodeIndex < chain.size(); nodeIndex++) {
                RibbonPhysicsSpec.ChainNode node = chain.nodes().get(nodeIndex);
                double omega = 2.0 * Math.PI * node.frequency();
                float stiffness = 1.0f / (1.0f + 0.6f * nodeIndex);
                float driveX = clamp(signalX / REFERENCE_ACCEL, -1.0f, 1.0f) * stiffness
                        + PARENT_COUPLING * parentX / node.amplitude();
                float driveZ = clamp(signalZ / REFERENCE_ACCEL, -1.0f, 1.0f) * stiffness
                        + PARENT_COUPLING * parentZ / node.amplitude();
                float targetX = node.amplitude() * driveX;
                float targetZ = node.amplitude() * driveZ;
                float accelX = (float) (omega * omega * (targetX - this.chainAngleX[chainIndex][nodeIndex])
                        - 2.0 * node.damping() * omega * this.chainRateX[chainIndex][nodeIndex]);
                float accelZ = (float) (omega * omega * (targetZ - this.chainAngleZ[chainIndex][nodeIndex])
                        - 2.0 * node.damping() * omega * this.chainRateZ[chainIndex][nodeIndex]);
                this.chainRateX[chainIndex][nodeIndex] = clamp(
                        this.chainRateX[chainIndex][nodeIndex] + accelX * dt,
                        -MAX_RATE_DEGREES_PER_SECOND, MAX_RATE_DEGREES_PER_SECOND);
                this.chainRateZ[chainIndex][nodeIndex] = clamp(
                        this.chainRateZ[chainIndex][nodeIndex] + accelZ * dt,
                        -MAX_RATE_DEGREES_PER_SECOND, MAX_RATE_DEGREES_PER_SECOND);
                float limit = node.amplitude() * 1.5f;
                this.chainAngleX[chainIndex][nodeIndex] = clamp(
                        this.chainAngleX[chainIndex][nodeIndex] + this.chainRateX[chainIndex][nodeIndex] * dt,
                        -limit, limit);
                this.chainAngleZ[chainIndex][nodeIndex] = clamp(
                        this.chainAngleZ[chainIndex][nodeIndex] + this.chainRateZ[chainIndex][nodeIndex] * dt,
                        -limit, limit);
                parentX = this.chainAngleX[chainIndex][nodeIndex];
                parentZ = this.chainAngleZ[chainIndex][nodeIndex];
            }
        }
    }

    /** NaN/Inf 隔离：某节炸了就只清那一节。 */
    private void sanitize() {
        for (int i = 0; i < this.springAngle.length; i++) {
            if (!Float.isFinite(this.springAngle[i]) || !Float.isFinite(this.springRate[i])) {
                this.springAngle[i] = 0.0f;
                this.springRate[i] = 0.0f;
            }
        }
        for (int chain = 0; chain < this.chainAngleX.length; chain++) {
            for (int node = 0; node < this.chainAngleX[chain].length; node++) {
                if (!Float.isFinite(this.chainAngleX[chain][node])
                        || !Float.isFinite(this.chainRateX[chain][node])) {
                    this.chainAngleX[chain][node] = 0.0f;
                    this.chainRateX[chain][node] = 0.0f;
                }
                if (!Float.isFinite(this.chainAngleZ[chain][node])
                        || !Float.isFinite(this.chainRateZ[chain][node])) {
                    this.chainAngleZ[chain][node] = 0.0f;
                    this.chainRateZ[chain][node] = 0.0f;
                }
            }
        }
    }

    /** 把角度写进通道公式能读到的变量槽；装配后的前几步仍然输出 0（对应作者的 {@code init<3}）。 */
    private void publish() {
        boolean settled = this.steps > SETTLE_STEPS;
        for (int i = 0; i < this.spec.springs().size(); i++) {
            put(this.spec.springs().get(i).variable(),
                    settled && this.springHold[i] == 0 ? this.springAngle[i] : 0.0f);
        }
        for (int chainIndex = 0; chainIndex < this.chainAngleX.length; chainIndex++) {
            RibbonPhysicsSpec.Chain chain = this.spec.chains().get(chainIndex);
            for (int nodeIndex = 0; nodeIndex < chain.size(); nodeIndex++) {
                RibbonPhysicsSpec.ChainNode node = chain.nodes().get(nodeIndex);
                boolean live = settled && this.chainHold[chainIndex][nodeIndex] == 0;
                put(node.outputBase() + ".x", live ? this.chainAngleX[chainIndex][nodeIndex] : 0.0f);
                put(node.outputBase() + ".y", 0.0f);
                put(node.outputBase() + ".z", live ? this.chainAngleZ[chainIndex][nodeIndex] : 0.0f);
            }
        }
    }

    private void put(String variable, float value) {
        Integer slot = this.slotByName.get(variable);
        if (slot != null) {
            this.values[slot] = value;
        }
    }

    /** 变量取值（未登记的变量恒 0）。 */
    float value(String variable) {
        if (variable == null) {
            return 0.0f;
        }
        Integer slot = this.slotByName.get(variable);
        return slot == null ? 0.0f : this.values[slot];
    }

    /** 调试/测试用：当前一步的完整变量表快照。 */
    Map<String, Float> snapshot() {
        Map<String, Float> copy = new LinkedHashMap<>(this.slotByName.size() * 2);
        this.slotByName.forEach((name, slot) -> copy.put(name, this.values[slot]));
        return copy;
    }

    /**
     * 链末端相对根部的位移（像素）——正运动学累加各节静止段向量，按累计俯仰/横滚角旋转。
     * 用于自测「给一个横向加速度后链末端相对根部有位移且有限、有界」。
     *
     * @return {@code {x, y, z}}；链索引越界返回全 0
     */
    float[] tipOffset(int chainIndex) {
        if (chainIndex < 0 || chainIndex >= this.chainAngleX.length) {
            return new float[]{0.0f, 0.0f, 0.0f};
        }
        RibbonPhysicsSpec.Chain chain = this.spec.chains().get(chainIndex);
        float x = 0.0f;
        float y = 0.0f;
        float z = 0.0f;
        float pitch = 0.0f;
        float roll = 0.0f;
        for (int nodeIndex = 0; nodeIndex < chain.size(); nodeIndex++) {
            RibbonPhysicsSpec.ChainNode node = chain.nodes().get(nodeIndex);
            pitch += this.chainAngleX[chainIndex][nodeIndex];
            roll += this.chainAngleZ[chainIndex][nodeIndex];
            float pitchRadians = (float) Math.toRadians(pitch);
            float rollRadians = (float) Math.toRadians(roll);
            float length = node.length();
            // 静止方向：作者的 v_d_l（像素）。只剩 Y/Z 分量对俯仰/横滚有意义，按同样方式旋转。
            float localY = -length;
            float localZ = 0.0f;
            float rotatedY = localY * (float) Math.cos(pitchRadians) - localZ * (float) Math.sin(pitchRadians);
            float rotatedZ = localY * (float) Math.sin(pitchRadians) + localZ * (float) Math.cos(pitchRadians);
            x += -rotatedY * (float) Math.sin(rollRadians);
            y += rotatedY * (float) Math.cos(rollRadians);
            z += rotatedZ;
        }
        return new float[]{x, y, z};
    }

    /** 某条链某节当前偏角（度），调试用。 */
    float nodeAngleX(int chainIndex, int nodeIndex) {
        return this.chainAngleX[chainIndex][nodeIndex];
    }

    /** 某条链某节的横滚偏角（度），调试用。 */
    float nodeAngleZ(int chainIndex, int nodeIndex) {
        return this.chainAngleZ[chainIndex][nodeIndex];
    }

    static float clamp(float value, float min, float max) {
        return value < min ? min : (value > max ? max : value);
    }
}
