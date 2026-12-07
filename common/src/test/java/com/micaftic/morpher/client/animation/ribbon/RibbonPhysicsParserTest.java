package com.micaftic.morpher.client.animation.ribbon;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 参数解析自测：真实包里出现的变量名与语句形状 → {@link RibbonPhysicsSpec} 结构。
 *
 * <p>夹具见 {@link RibbonFixtures}，逐字裁剪自莉奈娅包 {@code main.animation.json}：</p>
 * <pre>
 * "LeftMahua":   ["-v.ribbonphy_LeftMahua_rot.x", "-v.ribbonphy_LeftMahua_rot.y", "v.ribbonphy_LeftMahua_rot.z"]
 * "BagA":        ["-(v.L1_P0+v.L2_P0)*0.5", "v.L3_P0/6", "v.L3_P0/6"]
 * "LeftBraids2": ["-v.LH1_P1", 0.0, "-v.LL1_p1"]
 * timeline:      v.ribbonphy_v_d_l.{x,y,z} → v.ribbonphy_&lt;B&gt;_rot = fn.QuaternionToOl(…)
 *                v.ribbonphy_all_positions_t_&lt;B&gt;.x = … * &lt;段长&gt; / v.ribbonphy_pLen
 *                ysm.first_order('ribbonphy_&lt;B&gt;_rot_x', …, 0.1)
 *                v.L1_F=2.5; v.L1_C=0.5; v.L1_R=90;
 * "molang3":     rotation = "V.ribbonphy_is_riding=0;"   ← 语句，必须拒收
 * </pre>
 */
class RibbonPhysicsParserTest {

    @Test
    void readsRealChannelFormulasAndRejectsAssignmentStatements() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        assertTrue(spec.enabled());
        assertEquals(4, spec.channelCount(), "LeftMahua / LeftMahua2 / BagA / LeftBraids2");
        assertNotNull(spec.channel("LeftMahua"));
        assertNotNull(spec.channel("BagA"));
        assertNull(spec.channel("molang2"), "`V.ribbonphy_is_riding=1;` 是 scale 上的语句，不是通道值");
        assertNull(spec.channel("molang3"), "写成 rotation 的赋值语句同样要拒收");

        RibbonPhysicsSpec.Channel bag = spec.channel("BagA");
        RibbonExpression.Lookup zero = name -> 0.0f;
        assertEquals(0.0, bag.x().evaluate(zero), 1e-9);

        RibbonExpression.Lookup signals = name -> switch (name) {
            case "l1_p0" -> 4.0f;
            case "l2_p0" -> 2.0f;
            case "l3_p0" -> 12.0f;
            default -> 0.0f;
        };
        assertEquals(-(4.0 + 2.0) * 0.5, bag.x().evaluate(signals), 1e-4);
        assertEquals(12.0 / 6.0, bag.y().evaluate(signals), 1e-4);

        RibbonPhysicsSpec.Channel braids = spec.channel("LeftBraids2");
        RibbonExpression.Lookup springs = name -> switch (name) {
            case "lh1_p1" -> 8.0f;
            case "ll1_p1" -> 5.0f;
            default -> 0.0f;
        };
        assertEquals(-8.0, braids.x().evaluate(springs), 1e-4);
        assertEquals(-5.0, braids.z().evaluate(springs), 1e-4);
        assertEquals(0.0, braids.y().evaluate(springs), 1e-9);
    }

    @Test
    void mapsScalarSpringsWithAxisInferenceAndAuthorTable() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        var byName = spec.springByName();
        assertEquals(5, spec.springCount(), "l1_p0 / l2_p0 / l3_p0 / lh1_p1 / ll1_p1 这五个被通道引用");

        RibbonPhysicsSpec.SpringDef l1 = byName.get("l1_p0");
        assertNotNull(l1);
        assertEquals(0, l1.axis(), "L1_P0 只出现在 rotation.x → 俯仰");
        assertEquals(2.5f, l1.frequency(), 1e-4, "作者表 v.L1_F");
        assertEquals(0.5f, l1.damping(), 1e-4, "作者表 v.L1_C");
        assertEquals(90.0f, l1.rest(), 1e-4, "作者表 v.L1_R");

        RibbonPhysicsSpec.SpringDef l3 = byName.get("l3_p0");
        assertNotNull(l3);
        assertEquals(2, l3.axis(), "L3_P0 主要出现在 rotation.z → 横滚");

        RibbonPhysicsSpec.SpringDef lh = byName.get("lh1_p1");
        assertNotNull(lh);
        assertEquals(0, lh.axis());
        assertEquals(RibbonPhysicsSpec.DEFAULT_FREQUENCY, lh.frequency(), 1e-4, "LH 族不在 L 表里，退化为默认");

        RibbonPhysicsSpec.SpringDef ll = byName.get("ll1_p1");
        assertNotNull(ll);
        assertEquals(2, ll.axis());
    }

    @Test
    void buildsParentToChildChainWithAuthorRestVectorAndLength() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        assertEquals(1, spec.chainCount());
        RibbonPhysicsSpec.Chain chain = spec.chains().get(0);
        assertEquals(2, chain.size());
        assertEquals(List.of("LeftMahua", "LeftMahua2"),
                chain.nodes().stream().map(RibbonPhysicsSpec.ChainNode::bone).toList());

        RibbonPhysicsSpec.ChainNode root = chain.nodes().get(0);
        assertEquals("ribbonphy_leftmahua_rot", root.outputBase(),
                "输出变量名要跟通道公式里读的名字一致（归一化后小写）");
        assertEquals(-0.01551f, root.restX(), 1e-5);
        assertEquals(-4.68424f, root.restY(), 1e-5);
        assertEquals(0.71528f, root.restZ(), 1e-5);
        assertEquals(4.68424f, root.length(), 1e-4, "段长来自 target 位置式里的乘数");
        assertEquals(1.0 / (2 * Math.PI * 0.1), root.frequency(), 1e-3,
                "频率由 ysm.first_order 的 response 反推");

        RibbonPhysicsSpec.ChainNode tip = chain.nodes().get(1);
        assertEquals(0.2f, (float) (1.0 / (2 * Math.PI * tip.frequency())), 2e-3);
    }

    @Test
    void everyReferencedPhysicalVariableGetsASlot() {
        RibbonPhysicsSpec spec = RibbonFixtures.linneaLikeSpec();
        List<String> variables = spec.variables();
        assertTrue(variables.contains("l1_p0"));
        assertTrue(variables.contains("l3_p0"));
        assertTrue(variables.contains("lh1_p1"));
        assertTrue(variables.contains("ll1_p1"));
        assertTrue(variables.contains("ribbonphy_leftmahua_rot.x"));
        assertTrue(variables.contains("ribbonphy_leftmahua2_rot.z"));
        assertEquals(variables.stream().sorted().toList(), variables, "排序保证快照可复现");
    }

    @Test
    void packageWithoutPhysicsChannelsYieldsDisabledSpec() {
        RibbonPhysicsSpec spec = RibbonFixtures.plainSpec();
        assertFalse(spec.enabled());
        assertEquals(0, spec.channelCount());
        assertEquals(0, spec.chainCount());
        assertEquals(0, spec.springCount());
        assertEquals(List.of(), spec.variables());
    }

    @Test
    void unsupportedFormulaIsRejectedInsteadOfGuessed() {
        RawYsmModel.RawAnimationFile file = new RawYsmModel.RawAnimationFile();
        RawYsmModel.RawAnimation clip = RibbonFixtures.clip("weird", file);
        // 函数调用（math.max）不在支持子集里：宿主不猜，直接拒收这条通道。
        RibbonFixtures.rotation(clip, "Tail2", "math.max(v.L1_P0, 3)", "0", "0");
        RibbonPhysicsSpec spec = RibbonPhysicsParser.parse("weird", file.animations.values(),
                RibbonFixtures.skeleton());
        assertFalse(spec.enabled());
        assertNull(spec.channel("Tail2"));
    }

    @Test
    void chainFallsBackToBindPoseGeometryWithoutTimelineConstants() {
        RawYsmModel.RawAnimationFile file = new RawYsmModel.RawAnimationFile();
        RawYsmModel.RawAnimation clip = RibbonFixtures.clip("bare", file);
        RibbonFixtures.rotation(clip, "LeftMahua",
                "-v.ribbonphy_LeftMahua_rot.x", "0", "v.ribbonphy_LeftMahua_rot.z");
        RibbonFixtures.rotation(clip, "LeftMahua2",
                "-v.ribbonphy_LeftMahua2_rot.x", "0", "v.ribbonphy_LeftMahua2_rot.z");
        RibbonPhysicsSpec spec = RibbonPhysicsParser.parse("bare", file.animations.values(),
                RibbonFixtures.skeleton());
        assertEquals(1, spec.chainCount());
        RibbonPhysicsSpec.ChainNode root = spec.chains().get(0).nodes().get(0);
        // 没有作者常量时用绑定姿态的骨间距离（Root pivot y=20 → LeftMahua pivot y=16）当段长/静止向量。
        assertEquals(4.0f, root.length(), 1e-3);
        assertEquals(-4.0f, root.restY(), 1e-3);
        assertTrue(root.frequency() > 0.1f);
    }
}
