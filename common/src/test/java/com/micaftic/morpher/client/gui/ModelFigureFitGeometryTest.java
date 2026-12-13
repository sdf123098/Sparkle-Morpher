package com.micaftic.morpher.client.gui;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.BuiltModel.BakedBone;
import com.micaftic.morpher.client.render.BuiltModel.BakedCube;
import com.micaftic.morpher.client.render.BuiltModel.BakedQuad;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How {@link ModelFigureFit} turns baked bind-pose geometry into the card's framing extent.
 *
 * <p>A raw AABB is unusable on real YSM packs: the built-in {@code default} model's 4868 cubes span
 * {@code y[-1.26, 5.89]} blocks because of {@code ysmGlow_arrow*} / {@code hexadecagon*} sword-trail
 * bones parented under the hands. These fixtures pin the three filters that recover the body.
 */
class ModelFigureFitGeometryTest {

    /** A cube's six quads reduced to the two corners the measurement needs. */
    private static BakedBone bone(String name, float[][] cubes) {
        BakedBone bone = new BakedBone();
        bone.name = name;
        for (float[] cube : cubes) {
            BakedCube baked = new BakedCube();
            baked.quads.add(quad(cube[0], cube[1], cube[2], cube[3], cube[4], cube[5]));
            bone.cubes.add(baked);
        }
        return bone;
    }

    private static BakedQuad quad(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        BakedQuad quad = new BakedQuad();
        float[][] corners = {
                {minX, minY, minZ}, {maxX, minY, minZ}, {maxX, maxY, maxZ}, {minX, maxY, maxZ}};
        for (int i = 0; i < 4; i++) {
            quad.setVertex(i, corners[i][0], corners[i][1], corners[i][2], 0.0f, 0.0f);
        }
        return quad;
    }

    /** The body of a 1.8-block Steve: feet at 0, head top at 1.8, half a block wide. */
    private static BakedBone steveBody() {
        return bone("Body", new float[][]{{-0.5f, 0.0f, -0.25f, 0.5f, 1.8f, 0.25f}});
    }

    @Test
    void aPlainBodyIsMeasuredAsItsExtent() {
        ModelFigureFit.Bounds bounds = ModelFigureFit.measureBones(List.of(steveBody()));
        assertTrue(bounds.usable());
        assertEquals(-0.5f, bounds.minX(), 1e-4f);
        assertEquals(0.5f, bounds.maxX(), 1e-4f);
        assertEquals(0.0f, bounds.minY(), 1e-4f);
        assertEquals(1.8f, bounds.maxY(), 1e-4f);
    }

    @Test
    void glowAndTrailBonesDoNotInflateTheFigure() {
        // Reproduces the built-in default model: a 5.8-block glow arrow at the hand, plus a
        // hexadecagon trail cube, must not be mistaken for the character's height.
        List<BakedBone> bones = new ArrayList<>();
        bones.add(steveBody());
        bones.add(bone("ysmGlow_arrow11", new float[][]{{1.6f, 3.0f, -0.5f, 2.7f, 5.8f, 0.5f}}));
        bones.add(bone("hexadecagon28", new float[][]{{1.9f, 4.5f, -0.2f, 3.5f, 4.9f, 0.2f}}));
        ModelFigureFit.Bounds bounds = ModelFigureFit.measureBones(bones);
        assertEquals(1.8f, bounds.maxY(), 1e-4f, "the head top, not the sword trail");
        assertEquals(0.5f, bounds.maxX(), 1e-4f, "the body, not the trail's x");
    }

    @Test
    void partsBelowTheFeetPlaneAreClampedAway() {
        // The default model carries vb3 at -1.26 blocks (a sheathed blade under the ground line).
        List<BakedBone> bones = new ArrayList<>();
        bones.add(steveBody());
        bones.add(bone("vb3", new float[][]{{-0.3f, -1.26f, -0.7f, 0.2f, -1.0f, -0.6f}}));
        ModelFigureFit.Bounds bounds = ModelFigureFit.measureBones(bones);
        assertEquals(0.0f, bounds.minY(), 1e-4f, "the card floor is the feet plane");
        assertEquals(1.8f, bounds.height(), 1e-4f);
    }

    @Test
    void hairAboveTheHeadIsPartOfTheHeight() {
        // This is exactly the piece the old fixed ratio clipped: 2.62 blocks instead of 1.8.
        List<BakedBone> bones = new ArrayList<>();
        bones.add(steveBody());
        bones.add(bone("Jiao", new float[][]{{-0.4f, 1.8f, -0.3f, 0.4f, 2.62f, 0.3f}}));
        assertEquals(2.62f, ModelFigureFit.measureBones(bones).maxY(), 1e-4f);
    }

    @Test
    void emptyOrAbsurdGeometryFallsBackInsteadOfBreakingTheCard() {
        assertFalse(ModelFigureFit.measureBones(List.of()).usable());
        assertFalse(ModelFigureFit.measureBones(List.of(bone("ysmGlow_arrow", new float[][]{{0, 0, 0, 0.1f, 5f, 0.1f}})))
                .usable(), "a model made only of effect bones is not measurable");
        // A 40-block-tall 'model' means the units are not blocks: refuse it rather than shrink to a stamp.
        assertFalse(ModelFigureFit.measureBones(List.of(bone("Body", new float[][]{{0, 0, 0, 1f, 40f, 1f}})))
                .usable());
        // Everything authored below the origin (upside-down shell) is not measurable either.
        assertFalse(ModelFigureFit.measureBones(List.of(bone("Body", new float[][]{{0, -2f, 0, 1f, -1f, 1f}})))
                .usable());
    }
}
