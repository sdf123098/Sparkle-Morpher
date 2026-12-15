package com.micaftic.morpher.client.core;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pins the literal-argument harvest that feeds {@code ModelScenePose.markTrackedLocators}. */
class TrackedLocatorBonesTest {

    private static Set<String> scan(String source) {
        Set<String> out = new LinkedHashSet<>();
        TrackedLocatorBones.scanText(source, out);
        return out;
    }

    @Test
    void collectsSingleAndDoubleQuotedBoneNames() {
        assertEquals(Set.of("Root_nobike2"),
                scan("(ysm.bone_pivot_abs('Root_nobike2').z*math.sin(q.body_y_rotation) + 1)"));
        assertEquals(Set.of("6axis"), scan("ysm.bone_pivot_abs( \"6axis\" ).x"));
        assertEquals(Set.of("a", "b"),
                scan("v.x=ysm.bone_pivot_abs('a').x;v.y=ysm.bone_pivot_abs('b').y;"));
        // Whitespace between the name and the parenthesis is authored by hand in some packs.
        assertEquals(Set.of("head"), scan("ysm.bone_pivot_abs   ('head').y"));
    }

    @Test
    void ignoresComputedArgumentsAndLookalikeFunctions() {
        assertTrue(scan("ysm.bone_pivot_abs(v.bone_name).x").isEmpty(),
                "a computed argument cannot be resolved statically");
        assertTrue(scan("ysm.bone_pivot_abs(bone('a')).x").isEmpty());
        assertTrue(scan("my.ysm.bone_pivot_abs('a')").isEmpty(),
                "a longer qualified name is a different function");
        assertTrue(scan("ysm.bone_rot('a')").isEmpty());
        assertTrue(scan("v.swing_sword=1;").isEmpty());
    }

    @Test
    void harvestsBoneNamesFromAuthoredKeyframes() {
        RawYsmModel.RawAnimation animation = new RawYsmModel.RawAnimation();
        animation.name = "follow_animation";
        animation.length = 1.0f;
        RawYsmModel.RawBoneAnimation boneAnimation = new RawYsmModel.RawBoneAnimation();
        boneAnimation.boneName = "Root_nobike2_follow_molang";
        RawYsmModel.RawKeyframe keyframe = new RawYsmModel.RawKeyframe();
        keyframe.timestamp = 0.0f;
        keyframe.postData = new Object[]{
                "(ysm.bone_pivot_abs('Root_nobike2').z*math.sin(q.body_y_rotation))",
                1.0f,
                "(ysm.bone_pivot_abs('6axis').x)"};
        boneAnimation.scale = new ArrayList<>(List.of(keyframe));
        animation.boneAnimations = new ArrayList<>(List.of(boneAnimation));

        HostAnimationAssets.ClipSpec clip = new HostAnimationAssets.ClipSpec(
                "follow_animation", animation, List.of(), "main.animation.json", true, false);

        assertEquals(Set.of("Root_nobike2", "6axis"),
                TrackedLocatorBones.collect(List.of(clip), List.of()));
    }
}
