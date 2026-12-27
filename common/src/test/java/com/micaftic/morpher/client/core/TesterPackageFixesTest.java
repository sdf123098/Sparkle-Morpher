package com.micaftic.morpher.client.core;

import com.micaftic.morpher.util.MathClamp;
import com.micaftic.morpher.client.animation.predicate.ProjectileAnimationPredicate;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.resource.bundle.GeometryBaker;
import com.micaftic.morpher.resource.models.GeometryDescription;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression contracts for the 2026-12-24 tester package root-cause fixes (#1/#7, #2, #3, #4, #6, #8).
 */
class TesterPackageFixesTest {

    private static Path resolveRepoFile(String relativePath) {
        for (String prefix : new String[]{"", "../"}) {
            Path candidate = Path.of(prefix + relativePath);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        throw new AssertionError("Missing repo file: " + relativePath);
    }

    @Test
    void closedNegativeSizeCubeEnablesCullingWhileFlatNegativePlaneStaysDoubleSided() {
        RawYsmModel.RawGeometry geo = new RawYsmModel.RawGeometry();
        RawYsmModel.RawBone bone = new RawYsmModel.RawBone();
        bone.name = "ysmGlowhaloC";

        // 1) Closed 3D negative-size cube (6 non-zero-thickness faces, inverted winding): cullable=true
        RawYsmModel.RawCube closedShell = new RawYsmModel.RawCube();
        float[][][] boxes = {
                {{0, 0, 0}, {0, 1, 0}, {1, 1, 0}, {1, 0, 0}}, // -Z (inverted vs [0,0,-1])
                {{0, 0, 1}, {1, 0, 1}, {1, 1, 1}, {0, 1, 1}}, // +Z
                {{0, 0, 0}, {0, 0, 1}, {0, 1, 1}, {0, 1, 0}}, // -X
                {{1, 0, 0}, {1, 1, 0}, {1, 1, 1}, {1, 0, 1}}, // +X
                {{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}}, // -Y
                {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}}  // +Y
        };
        float[][] normals = {
                {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}
        };
        for (int i = 0; i < 6; i++) {
            RawYsmModel.RawFace f = new RawYsmModel.RawFace();
            f.normal = normals[i];
            f.positions = boxes[i];
            closedShell.faces.add(f);
        }

        // 2) Single flat negative-size eye plane: must remain cullable=false
        RawYsmModel.RawCube flatEye = new RawYsmModel.RawCube();
        RawYsmModel.RawFace eyeFace = new RawYsmModel.RawFace();
        eyeFace.normal = new float[]{0, 0, 1};
        eyeFace.positions = new float[][]{{0, 0, 0}, {0, 1, 0}, {1, 1, 0}, {1, 0, 0}};
        flatEye.faces.add(eyeFace);

        bone.cubes.add(closedShell);
        bone.cubes.add(flatEye);
        geo.bones.add(bone);

        GeometryDescription desc = new GeometryDescription("geometry.trissy_test", 64, 64, 1, 1, new double[]{0, 0, 0});
        BuiltModel baked = GeometryBaker.buildMesh(geo, desc, 1, null, false);
        assertEquals(2, baked.bakedBones.get(0).cubes.size());
        assertTrue(baked.bakedBones.get(0).cubes.get(0).cullable,
                "closed 3D negative-size shell must keep backface culling enabled");
        assertFalse(baked.bakedBones.get(0).cubes.get(1).cullable,
                "flat negative-size eye plane must stay double-sided");
    }

    @Test
    void projectileAirborneStateMatchesDeclaredEnvironmentStates() throws Exception {
        assertTrue(List.of(ProjectileAnimationPredicate.ENVIRONMENT_STATES).contains("fly"));
        String source = Files.readString(resolveRepoFile(
                "common/src/main/java/com/micaftic/morpher/client/animation/predicate/ProjectileAnimationPredicate.java"),
                StandardCharsets.UTF_8);
        assertTrue(source.contains("return IAnimationPredicate.predicate(event, \"fly\");"));
        assertFalse(source.contains("return IAnimationPredicate.predicate(event, \"air\");"));

        String renderer = Files.readString(resolveRepoFile(
                "common/src/main/java/com/micaftic/morpher/client/renderer/AbstractProjectileRenderer.java"),
                StandardCharsets.UTF_8);
        assertFalse(renderer.contains("xRot += 90.0f;"),
                "YSM/Blockbench trident models already align tip along +X and must not add vanilla Java TridentModel +90 pitch");
    }

    @Test
    void ctrlStateConstantsDoNotCollideWithImplicitBooleanOne() throws Exception {
        String bindings = Files.readString(resolveRepoFile(
                "common/src/main/java/com/micaftic/morpher/client/core/HostMolangBindings.java"),
                StandardCharsets.UTF_8);
        assertTrue(bindings.contains("registerConstantVar(\"ctrl.state_continue\", MolangValue.number(2.0));"));
        assertTrue(bindings.contains("registerConstantVar(\"ctrl.state_stop\", MolangValue.number(3.0));"));
        assertTrue(bindings.contains("registerConstantVar(\"ctrl.state_pause\", MolangValue.number(4.0));"));
        assertTrue(bindings.contains("registerConstantVar(\"ctrl.state_bypass\", MolangValue.number(5.0));"));
        assertFalse(bindings.contains("values.put(\"ctrl.state_stop\", VAL_ONE);"));

        String processor = Files.readString(resolveRepoFile(
                "common/src/main/java/com/micaftic/morpher/client/core/HostAnimationProcessor.java"),
                StandardCharsets.UTF_8);
        assertTrue(processor.contains("if (code == 3) {"));
        assertTrue(processor.contains("if (code == 4) {"));
        assertTrue(processor.contains("if (code == 5 && isAuxiliaryScriptSlot(slot.getName())) {"));
        assertTrue(processor.contains("return new ControllerScriptOutcome(null, code == 2 || code == 4 || code == 5);"));
        assertFalse(processor.contains("if (code == 1) {"));
    }

    @Test
    void snapshotSamplerWritesGroundSpeed2AndClampedNegatedHeadYaw() throws Exception {
        String sampler = Files.readString(resolveRepoFile(
                "common/src/main/java/com/micaftic/morpher/client/core/MinecraftHostSnapshotSampler.java"),
                StandardCharsets.UTF_8);
        assertTrue(sampler.contains("values.put(\"ysm.ground_speed2\", MolangValue.number(groundSpeed));"));
        assertTrue(sampler.contains("values.put(\"ysm.head_yaw\", MolangValue.number(-MathClamp.clamp(Mth.wrapDegrees(entity.getYHeadRot() - entity.yBodyRot), -85.0f, 85.0f)));"));
        assertTrue(sampler.contains("var head = new CoreHeadSnapshot(netHeadYaw, headPitch);"));
        assertTrue(sampler.contains("query.put(\"eye_target_x_rotation\", oldHud ? 0.0 : (double) entity.getViewXRot(partial));"));
        assertTrue(sampler.contains("query.put(\"body_y_rotation\", oldHud ? 0.0 : CoreQuerySampling.bodyYaw(entity.yBodyRotO, entity.yBodyRot, partial));"));

        String bindings = Files.readString(resolveRepoFile(
                "common/src/main/java/com/micaftic/morpher/client/core/HostMolangBindings.java"),
                StandardCharsets.UTF_8);
        assertTrue(bindings.contains("queries.put(\"yaw_speed\", RenderContext.isOldHud() ? 0.0 : (double) getYawSpeed(entity));"));
        assertTrue(bindings.contains("values.put(\"ysm.input_vertical\", MolangValue.number(client.player.input.forwardImpulse));"));
    }

    @Test
    void processorPermanentlyDiscardsDroppedCatchUpOffsetAndCapsLongStalls() throws Exception {
        String processor = Files.readString(resolveRepoFile(
                "common/src/main/java/com/micaftic/morpher/client/core/HostAnimationProcessor.java"),
                StandardCharsets.UTF_8);
        assertTrue(processor.contains("private long droppedClockOffsetNanos;"));
        assertTrue(processor.contains("this.droppedClockOffsetNanos += totalDropped;"));
        assertTrue(processor.contains("this.previewClock.commitExecuted(requestedTargetNanos, executedNanos);"));
        assertTrue(processor.contains("nowNanos - this.mirrorClockLastNanos > 1_000_000_000L"));
    }

    @Test
    void bowAndCrossbowStayIsolatedFromGenericLoopingUseFallback() throws Exception {
        String pred = Files.readString(resolveRepoFile(
                "common/src/main/java/com/micaftic/morpher/client/animation/predicate/InteractionHandAnimationPredicate.java"),
                StandardCharsets.UTF_8);
        assertTrue(pred.contains("if (isRangedChargeUse(itemStack) && isGenericUseFallback(animation)) {"));
        assertTrue(pred.contains("UseAnim.BOW"));
        assertTrue(pred.contains("UseAnim.CROSSBOW"));
    }
}
