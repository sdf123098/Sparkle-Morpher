package com.micaftic.morpher.client.render;

import com.micaftic.morpher.core.gpu.SpmCoreBoneMatrixWriter;
import com.micaftic.morpher.resource.models.GeometryDescription;
import dev.spm.core.api.BonePose;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code ysm.bone_pivot_abs('<bone>')} is only fed for bones carrying the locator flag. These tests pin
 * the one-shot marking that makes authored follow logic see a real absolute pivot instead of zero.
 */
class ModelScenePoseTrackedLocatorTest {

    private static ModelBone bone(String name, float px, float py, float pz) {
        return new ModelBone(name, false, false, false, px, py, pz, 0.0f, 0.0f, 0.0f);
    }

    private static BuiltModel.BakedBone baked(String name, int parentIdx, float px, float py, float pz) {
        BuiltModel.BakedBone bone = new BuiltModel.BakedBone();
        bone.name = name;
        bone.parentIdx = parentIdx;
        bone.pivotX = px;
        bone.pivotY = py;
        bone.pivotZ = pz;
        return bone;
    }

    private static BuiltModel model() {
        ModelBone[] bones = {
                bone("Root_nobike2", 0.0f, 16.0f, 0.0f),
                bone("6axis", 4.0f, 8.0f, 0.0f)
        };
        BuiltModel model = new BuiltModel(
                bones,
                new String[37][0],
                new boolean[3],
                new GeometryDescription("geometry.locator", 64, 64, 1, 1, new double[]{0, 0, 0}),
                new boolean[1]);
        model.bakedBones = List.of(
                baked("Root_nobike2", -1, 0.0f, 16.0f, 0.0f),
                baked("6axis", 0, 4.0f, 8.0f, 0.0f));
        model.bakedBoneOrder = new int[]{0, 1};
        return model;
    }

    @Test
    void cardMaskHidesPropSubtreesWithoutChangingWorldPoseOrBackground() {
        var model = model();
        model.bakedBones.get(0).name = "background";
        model.bakedBones.get(1).name = "SE";
        var bind = BonePose.identity(2);
        var scene = new ModelScenePose(model);
        scene.writeBonePose(bind);
        scene.hideCardProps();
        assertEquals(0f, scene.getMatrixData()[9]);
        assertEquals(1f, scene.getMatrixData()[21]);
        assertEquals(1f, scene.getMatrixData()[22]);
        scene.writeBonePose(bind);
        assertEquals(0f, scene.getMatrixData()[21]);
        assertEquals(0f, scene.getMatrixData()[22]);
    }

    @Test
    void transparentParentHidesOnlyItsOwnCubesAndCanReappear() {
        ModelScenePose scene = new ModelScenePose(model());
        BonePose bind = BonePose.identity(2);
        scene.writeBonePose(new BonePose(bind.rotations(), bind.translations(), bind.scales(),
                bind.ownHidden(), bind.childrenHidden(), bind.glow(), new int[]{0x00FFFFFF, 0x80FFFFFF}));
        assertEquals(1f, scene.getMatrixData()[9]);
        assertEquals(0f, scene.getMatrixData()[10]);
        assertEquals(0f, scene.getMatrixData()[21]);
        scene.writeBonePose(bind);
        assertEquals(0f, scene.getMatrixData()[9]);
    }

    @Test
    void markedBonesProduceAbsPivotWhileUnmarkedOnesStayZero() {
        BuiltModel model = model();
        ModelScenePose pose = new ModelScenePose(model);
        pose.markTrackedLocators(Set.of("Root_nobike2", "NotABone"));

        assertEquals(1, pose.trackedLocatorCount(), "only bones present in this skeleton are registered");
        assertEquals(1.0f, pose.getMatrixData()[11], 0.0f, "locator flag for Root_nobike2");
        assertEquals(0.0f, pose.getMatrixData()[12 + 11], 0.0f, "6axis was not requested");

        // The renderer hands ModelScenePose its own matrixData as boneParams, so the locator flag rides
        // along with the pose and the writer can fill absPivotData for exactly the marked bones.
        float[] params = pose.getMatrixData();
        float[] absPivot = pose.getAbsPivotData();
        assertNotNull(SpmCoreBoneMatrixWriter.evaluateForCpuRender(model, params, absPivot));
        assertNotEquals(0.0f, absPivot[1], "Root_nobike2 absolute pivot must be written");
        assertEquals(0.0f, absPivot[4], 0.0f, "unmarked 6axis keeps its untouched slot");
    }

    @Test
    void locatorMarksSurviveThePerFramePoseWriteAndABindReset() {
        BuiltModel model = model();
        ModelScenePose pose = new ModelScenePose(model);
        pose.markTrackedLocators(Set.of("Root_nobike2"));

        BonePose frame = new BonePose(
                new float[]{0f, 0f, 0f, 0f, 0f, 0f},
                new float[]{0f, 0f, 0f, 0f, 0f, 0f},
                new float[]{1f, 1f, 1f, 1f, 1f, 1f},
                new boolean[]{false, false},
                new boolean[]{false, false},
                new int[]{255, 255});
        pose.writeBonePose(frame);
        assertEquals(1.0f, pose.getMatrixData()[11], 0.0f, "writeBonePose must not clear the locator flag");

        pose.writeBonePose(null);
        assertEquals(1.0f, pose.getMatrixData()[11], 0.0f, "a bind reset must re-apply the registered mark");
    }

    @Test
    void borrowedVectorsMatchPoseWriteAndDoNotAliasTheScene() {
        var scene = new ModelScenePose(model());
        var target = BonePose.identity(2);
        var positions = target.translations();
        positions[0] = 0.5f;
        scene.writePoseVectors(target, target.rotations(), positions, target.scales());
        positions[0] = 0f;
        assertEquals(-8f, scene.getMatrixData()[3], 0f);
        scene.writeBonePose(target);
        assertEquals(0f, scene.getMatrixData()[3], 0f);
    }

    @Test
    void markingAnAbsentBoneNameIsIgnored() {
        ModelScenePose pose = new ModelScenePose(model());
        pose.markTrackedLocators(List.of("", "   ", "missing"));
        assertEquals(0, pose.trackedLocatorCount());
        assertNotNull(pose.getBone("Root_nobike2"));
        assertNull(pose.getBone("missing"));
    }
}
