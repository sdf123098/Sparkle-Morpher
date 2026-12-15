package com.micaftic.morpher.client.animation.ribbon;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * 一个模型里「作者写了物理、但宿主必须自己算」的通道集合。
 *
 * <p><b>这是按作者参数重建的等价实现所需的输入，不是 YSM 原生 C++ 的字节级复刻。</b>
 * YSM 的丝带/发丝物理在闭源原生侧，这里能依据的只有作者导出的包本身：骨骼通道公式、
 * 时间线里的参数常量、以及骨骼层级。因此本类保存三样东西，求解器（{@link RibbonPhysicsSolver}）
 * 只按它们积分：</p>
 *
 * <ol>
 *   <li>{@link Channel}：某根骨骼的 x/y/z 通道公式。公式里出现的物理变量由求解器每步回填，
 *       于是「作者写的换算系数」原样生效（{@code -(v.L1_P0+v.L2_P0)*0.5}、{@code v.L3_P0/6} …）。</li>
 *   <li>{@link ChainNode} + {@link Chain}：丝带链（父→子）。节点携带作者写死在时间线里的
 *       <b>静止段向量</b>与<b>段长</b>（{@code v.ribbonphy_v_d_l = (-0.0155, -4.684, 0.715)}、
 *       {@code … + v_d.x * 6.5868158108 / v.ribbonphy_pLen}）以及
 *       {@code ysm.first_order('ribbonphy_<bone>_rot_x', …, 0.1)} 的<b>响应时间</b>。</li>
 *   <li>{@link SpringDef}：标量弹簧族（{@code v.L<n>_P0} / {@code v.LH<n>_P1} / {@code v.LL<n>_p1}）。
 *       参数取作者自己的表 {@code v.L<n>_F/C/R}（自然频率 Hz / 阻尼比 / 参考幅度·度）；
 *       表里没有的族退化为本类常量，见 {@link #DEFAULT_FREQUENCY}。</li>
 * </ol>
 *
 * <p>实例不可变；每实体一份求解器状态，spec 本身按模型在 {@code initModel} 期构建一次并可安全共享。</p>
 */
final class RibbonPhysicsSpec {

    /** 作者表里缺席时的弹簧参数（Hz）。取莉奈娅 {@code v.L*_F} 的中位数 2.0。 */
    static final float DEFAULT_FREQUENCY = 2.0f;
    /** 作者表里缺席时的阻尼比。取莉奈娅 {@code v.L*_C} 的中位数 0.5。 */
    static final float DEFAULT_DAMPING = 0.5f;
    /** 作者表里缺席时的参考幅度（度）。取莉奈娅 {@code v.L*_R} 的中位数 20。 */
    static final float DEFAULT_REST_DEGREES = 20.0f;

    /** 一条骨骼通道：{@code bone} 的 rotation 由三个公式决定（度为单位的物理输出）。 */
    record Channel(String bone, RibbonExpression x, RibbonExpression y, RibbonExpression z) {
    }

    /**
     * 丝带链上的一节。
     *
     * @param bone      骨骼名
     * @param outputBase 作者写进通道的变量前缀，例如 {@code ribbonphy_LeftMahua_rot}；
     *                   求解器把角度写进 {@code <outputBase>.x/.y/.z}，通道公式再自己读出去
     * @param restX      静止段向量（作者写在 {@code v.ribbonphy_v_d_l} 里的常量，像素）
     * @param restZ      静止段向量 z 分量
     * @param length     段长（像素）= 作者在 target 位置式里乘的比例系数
     * @param frequency  自然频率（Hz），由 {@code ysm.first_order(…, response)} 反推
     * @param damping    阻尼比
     * @param amplitude  该节允许的最大偏角（度）
     */
    record ChainNode(String bone, String outputBase, float restX, float restY, float restZ,
                     float length, float frequency, float damping, float amplitude) {
    }

    /** 一条父→子的丝带链；{@code nodes.get(0)} 是根部（挂在头/背上的那一节）。 */
    record Chain(List<ChainNode> nodes) {
        int size() {
            return this.nodes.size();
        }
    }

    /**
     * 标量弹簧族。
     *
     * @param variable   归一化后的变量名，例如 {@code l1_p0} / {@code lh1_p1}
     * @param axis       推断出的驱动轴：0 = 俯仰（前后/上下加速度），1 = 偏航，2 = 横滚（左右加速度）
     * @param frequency  自然频率（Hz）
     * @param damping    阻尼比
     * @param rest       参考幅度（度）
     */
    record SpringDef(String variable, int axis, float frequency, float damping, float rest) {
    }

    private final String identity;
    private final List<Channel> channels;
    private final List<Chain> chains;
    private final List<SpringDef> springs;
    private final List<String> variables;
    private final int chainBoneCount;
    private final int maxChainLength;

    RibbonPhysicsSpec(String identity,
                      List<Channel> channels,
                      List<Chain> chains,
                      List<SpringDef> springs,
                      List<String> variables) {
        this.identity = identity;
        this.channels = List.copyOf(channels);
        this.chains = List.copyOf(chains);
        this.springs = List.copyOf(springs);
        this.variables = List.copyOf(variables);
        int bones = 0;
        int longest = 0;
        for (Chain chain : this.chains) {
            bones += chain.size();
            longest = Math.max(longest, chain.size());
        }
        this.chainBoneCount = bones;
        this.maxChainLength = longest;
    }

    static RibbonPhysicsSpec empty(String identity) {
        return new RibbonPhysicsSpec(identity, List.of(), List.of(), List.of(), List.of());
    }

    String identity() {
        return this.identity;
    }

    List<Channel> channels() {
        return this.channels;
    }

    List<Chain> chains() {
        return this.chains;
    }

    List<SpringDef> springs() {
        return this.springs;
    }

    /** 公式里引用到的全部物理变量（归一化名字），求解器据此回填取值表。 */
    List<String> variables() {
        return this.variables;
    }

    int channelCount() {
        return this.channels.size();
    }

    int chainCount() {
        return this.chains.size();
    }

    int chainBoneCount() {
        return this.chainBoneCount;
    }

    int springCount() {
        return this.springs.size();
    }

    int maxChainLength() {
        return this.maxChainLength;
    }

    /** 没有任何物理通道时求解器一次也不跑（不分配、不遍历）。 */
    boolean enabled() {
        return !this.channels.isEmpty();
    }

    @Nullable
    Channel channel(String bone) {
        if (bone == null) {
            return null;
        }
        for (Channel channel : this.channels) {
            if (channel.bone().equals(bone)) {
                return channel;
            }
        }
        return null;
    }

    /** 便于日志/测试：变量 → 弹簧定义。 */
    Map<String, SpringDef> springByName() {
        java.util.Map<String, SpringDef> map = new java.util.LinkedHashMap<>();
        for (SpringDef spring : this.springs) {
            map.put(spring.variable(), spring);
        }
        return map;
    }
}
