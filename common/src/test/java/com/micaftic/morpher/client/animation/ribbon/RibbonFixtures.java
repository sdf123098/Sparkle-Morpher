package com.micaftic.morpher.client.animation.ribbon;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import dev.spm.core.api.Skeleton;

import java.util.List;

/**
 * 自测夹具：逐字裁剪自莉奈娅包（{@code main.animation.json}）里真实出现的通道公式与时间线参数，
 * 让「解析 → 求解」两个测试共用同一份作者数据。
 */
final class RibbonFixtures {

    private RibbonFixtures() {
    }

    static RawYsmModel.RawAnimation clip(String name, RawYsmModel.RawAnimationFile file) {
        RawYsmModel.RawAnimation clip = new RawYsmModel.RawAnimation();
        clip.name = name;
        clip.length = 0.01f;
        clip.loopMode = 1;
        file.animations.put(name, clip);
        return clip;
    }

    static void rotation(RawYsmModel.RawAnimation clip, String bone, Object x, Object y, Object z) {
        RawYsmModel.RawBoneAnimation animation = new RawYsmModel.RawBoneAnimation();
        animation.boneName = bone;
        RawYsmModel.RawKeyframe frame = new RawYsmModel.RawKeyframe();
        frame.timestamp = 0.0f;
        frame.postData = new Object[]{x, y, z};
        animation.rotation.add(frame);
        clip.boneAnimations.add(animation);
    }

    static void scaleChannel(RawYsmModel.RawAnimation clip, String bone, String statement) {
        RawYsmModel.RawBoneAnimation animation = new RawYsmModel.RawBoneAnimation();
        animation.boneName = bone;
        RawYsmModel.RawKeyframe frame = new RawYsmModel.RawKeyframe();
        frame.timestamp = 0.0f;
        frame.postData = new Object[]{statement, statement, statement};
        animation.scale.add(frame);
        clip.boneAnimations.add(animation);
    }

    static void timeline(RawYsmModel.RawAnimation clip, String... statements) {
        RawYsmModel.RawTimelineEvent event = new RawYsmModel.RawTimelineEvent();
        event.timestamp = 0.0f;
        event.events.addAll(List.of(statements));
        clip.timelineEvents.add(event);
    }

    /** Root → LeftMahua → LeftMahua2。 */
    static Skeleton skeleton() {
        return new Skeleton(
                List.of("Root", "LeftMahua", "LeftMahua2"),
                new int[]{-1, 0, 1},
                new float[]{0, 0, 0, 0, 20, 0, 0, 16, 0});
    }

    static RawYsmModel.RawAnimationFile linneaLikeFile() {
        RawYsmModel.RawAnimationFile file = new RawYsmModel.RawAnimationFile();
        file.animType = 1;

        RawYsmModel.RawAnimation physics = clip("ribbonphy_new_name", file);
        rotation(physics, "LeftMahua",
                "-v.ribbonphy_LeftMahua_rot.x", "-v.ribbonphy_LeftMahua_rot.y", "v.ribbonphy_LeftMahua_rot.z");
        rotation(physics, "LeftMahua2",
                "-v.ribbonphy_LeftMahua2_rot.x", "-v.ribbonphy_LeftMahua2_rot.y", "v.ribbonphy_LeftMahua2_rot.z");

        RawYsmModel.RawAnimation parallel = clip("pre_parallel2", file);
        rotation(parallel, "BagA", "-(v.L1_P0+v.L2_P0)*0.5", "v.L3_P0/6", "v.L3_P0/6");
        rotation(parallel, "LeftBraids2", "-v.LH1_P1", 0.0, "-v.LL1_p1");

        RawYsmModel.RawAnimation ride = clip("ride", file);
        scaleChannel(ride, "molang2", "V.ribbonphy_is_riding=1;");
        rotation(ride, "molang3", "V.ribbonphy_is_riding=0;", "0", "0");

        timeline(physics,
                "v.ribbonphy_v_d_l.x = -0.0155100000",
                "v.ribbonphy_v_d_l.y = -4.6842400000",
                "v.ribbonphy_v_d_l.z = 0.7152800000",
                "v.ribbonphy_vtvq = fn.vectorTovectorQuaternion(v.ribbonphy_v_d_l,v.ribbonphy_v_d)",
                "(v.ribbonphy_LeftMahua_rot = fn.QuaternionToOl(v.ribbonphy_vtvq))",
                "(v.ribbonphy_v_d.x = ysm.first_order('ribbonphy_LeftMahua_rot_x',v.ribbonphy_LeftMahua_v_d_a_x,0.1))",
                "(v.ribbonphy_all_positions_t_LeftMahua.x = v.ribbonphy_all_positions_LeftMahua.x "
                        + "+ v.ribbonphy_v_d.x * 4.6842400000 / v.ribbonphy_pLen)",
                "v.ribbonphy_v_d_l.x = 0.5767400000",
                "v.ribbonphy_v_d_l.y = -2.4385100000",
                "v.ribbonphy_v_d_l.z = 1.0109600000",
                "(v.ribbonphy_LeftMahua2_rot = fn.QuaternionToOl(v.ribbonphy_vtvq))",
                "(v.ribbonphy_v_d.x = ysm.first_order('ribbonphy_LeftMahua2_rot_x',"
                        + "v.ribbonphy_LeftMahua2_v_d_a_x,0.2))",
                "(v.ribbonphy_all_positions_t_LeftMahua2.x = v.ribbonphy_all_positions_LeftMahua2.x "
                        + "+ v.ribbonphy_v_d.x * 2.4385100000 / v.ribbonphy_pLen)");

        timeline(clip("parallel1", file),
                "v.L1_F=2.5;", "v.L1_C=0.5;", "v.L1_R=90;",
                "v.L3_F=4;", "v.L3_C=0.4;", "v.L3_R=6;");
        return file;
    }

    static RibbonPhysicsSpec linneaLikeSpec() {
        RawYsmModel.RawAnimationFile file = linneaLikeFile();
        return RibbonPhysicsParser.parse("莉奈娅", file.animations.values(), skeleton());
    }

    /** 只有普通关键帧、没有任何物理引用的包。 */
    static RibbonPhysicsSpec plainSpec() {
        RawYsmModel.RawAnimationFile file = new RawYsmModel.RawAnimationFile();
        RawYsmModel.RawAnimation walk = clip("walk", file);
        rotation(walk, "LeftArm", "-30", "0", "0");
        rotation(walk, "Head", 0.0, 5.0, 0.0);
        return RibbonPhysicsParser.parse("plain", file.animations.values(), skeleton());
    }
}
