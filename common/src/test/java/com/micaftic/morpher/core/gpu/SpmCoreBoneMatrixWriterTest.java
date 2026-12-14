package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.client.render.ModelBone;
import com.micaftic.morpher.resource.models.GeometryDescription;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies SpmCoreBoneMatrixWriter matches expected hierarchical bone transforms, visibility, glow, and locators. */
final class SpmCoreBoneMatrixWriterTest {

    private static BuiltModel.BakedBone bone(String name, int parentIdx, float px, float py, float pz, boolean glow) {
        BuiltModel.BakedBone bone = new BuiltModel.BakedBone();
        bone.name = name;
        bone.parentIdx = parentIdx;
        bone.pivotX = px;
        bone.pivotY = py;
        bone.pivotZ = pz;
        bone.glow = glow;
        return bone;
    }

    private static BuiltModel twoBoneModel(boolean glowChild) {
        BuiltModel.BakedBone root = bone("root", -1, 0.0f, 16.0f, 0.0f, false);
        BuiltModel.BakedBone child = bone("child", 0, 4.0f, 8.0f, 0.0f, glowChild);
        BuiltModel.BakedBone hidden = bone("hidden_child", 0, 0.0f, 0.0f, 0.0f, false);
        BuiltModel model = new BuiltModel(
                new ModelBone[0],
                new String[37][0],
                new boolean[3],
                new GeometryDescription("geometry.test", 64, 64, 1, 1, new double[]{0, 0, 0}),
                new boolean[1]
        );
        model.bakedBones = List.of(root, child, hidden);
        model.bakedBoneOrder = new int[]{0, 1, 2};
        return model;
    }

    @Test
    void writes144ByteGpuRecordsAndLocatorStatesFromSpmCore() {
        BuiltModel model = twoBoneModel(true);
        float[] params = new float[3 * 12];
        // root: default scale 1, translate Y=+8 units (+0.5 blocks), rotateZ = PI/2
        params[2] = (float) (Math.PI / 2.0);
        params[4] = 8.0f;
        params[6] = 1.0f;
        params[7] = 1.0f;
        params[8] = 1.0f;
        params[11] = 1.0f; // locator flag for root

        // child: scale 1, glow=true, locator=true
        params[12 + 6] = 1.0f;
        params[12 + 7] = 1.0f;
        params[12 + 8] = 1.0f;
        params[12 + 11] = 1.0f;

        // hidden_child: ownHidden=1 (index 9)
        params[24 + 6] = 1.0f;
        params[24 + 7] = 1.0f;
        params[24 + 8] = 1.0f;
        params[24 + 9] = 1.0f;
        params[24 + 11] = 1.0f;

        float[] stateBuffer = new float[3 * 4];
        ByteBuffer outFloat = ByteBuffer.allocateDirect(3 * 144).order(ByteOrder.LITTLE_ENDIAN);
        Matrix4f rootPose = new Matrix4f().translate(1.0f, 2.0f, 3.0f);
        Matrix3f rootNormal = new Matrix3f().identity();

        assertTrue(SpmCoreBoneMatrixWriter.writeEvaluated(model, rootPose, rootNormal, params, stateBuffer, 0x00F0, outFloat, true));
        assertEquals(3 * 144, outFloat.remaining());

        // Reference math for root + child local matrices
        Matrix4f expectedRoot = new Matrix4f()
                .translate(0.0f, (16.0f + 8.0f) * 0.0625f, 0.0f)
                .rotateZ((float) (Math.PI / 2.0))
                .translate(0.0f, -1.0f, 0.0f);
        Matrix4f expectedChild = new Matrix4f(expectedRoot)
                .translate(4.0f * 0.0625f, 8.0f * 0.0625f, 0.0f)
                .translate(-4.0f / 16.0f, -8.0f / 16.0f, 0.0f);
        Matrix4f expectedGlobalRoot = new Matrix4f(rootPose).mul(expectedRoot);
        Matrix4f expectedGlobalChild = new Matrix4f(rootPose).mul(expectedChild);

        float[] readRoot = new float[16];
        for (int i = 0; i < 16; i++) {
            readRoot[i] = outFloat.getFloat(i * 4);
        }
        float[] expRootArr = new float[16];
        expectedGlobalRoot.get(expRootArr);
        for (int i = 0; i < 16; i++) {
            assertEquals(expRootArr[i], readRoot[i], 1e-4f, "root matrix element " + i);
        }
        // root tail (float): non-glow -> meta.z = 0.0, meta.w = 0.0
        assertEquals((float) 0x00F0, outFloat.getFloat(128), 1e-4f);
        assertEquals(0.0f, outFloat.getFloat(132), 1e-4f);
        assertEquals(0.0f, outFloat.getFloat(136), 1e-4f);
        assertEquals(0.0f, outFloat.getFloat(140), 1e-4f);

        // child matrix & glow light + hidden=0 + emissive(meta.z)=1.0 + glow flag(meta.w)=1.0
        float[] readChild = new float[16];
        for (int i = 0; i < 16; i++) {
            readChild[i] = outFloat.getFloat(144 + i * 4);
        }
        float[] expChildArr = new float[16];
        expectedGlobalChild.get(expChildArr);
        for (int i = 0; i < 16; i++) {
            assertEquals(expChildArr[i], readChild[i], 1e-4f, "child matrix element " + i);
        }
        assertEquals((float) SpmCoreBoneMatrixWriter.FULL_BRIGHT_LIGHT, outFloat.getFloat(144 + 128), 1e-4f);
        assertEquals(0.0f, outFloat.getFloat(144 + 132), 1e-4f);
        assertEquals(1.0f, outFloat.getFloat(144 + 136), 1e-4f);
        assertEquals(1.0f, outFloat.getFloat(144 + 140), 1e-4f);

        // hidden_child hidden=1.0, emissive=0.0
        assertEquals(1.0f, outFloat.getFloat(2 * 144 + 132), 1e-4f);
        assertEquals(0.0f, outFloat.getFloat(2 * 144 + 136), 1e-4f);

        // HUD/preview fullbright packedLight must NOT mark non-glow root bone as emissive!
        ByteBuffer outFullBright = ByteBuffer.allocateDirect(3 * 144).order(ByteOrder.LITTLE_ENDIAN);
        assertTrue(SpmCoreBoneMatrixWriter.writeEvaluated(model, rootPose, rootNormal, params, null,
                SpmCoreBoneMatrixWriter.FULL_BRIGHT_LIGHT, outFullBright, true));
        assertEquals(0.0f, outFullBright.getFloat(136), 1e-4f, "non-glow bone must keep meta.z=0 at FULL_BRIGHT_LIGHT");
        assertEquals(1.0f, outFullBright.getFloat(144 + 136), 1e-4f, "glow bone must set meta.z=1 at FULL_BRIGHT_LIGHT");
        assertEquals(1.0f, outFullBright.getFloat(144 + 140), 1e-4f, "glow bone must set meta.w=1 for the raw GL shader");

        // locator for root: the anchor is the bone pivot in its parent frame, so the animated +8px
        // translation is deliberately NOT part of it (a follower loop closing over its own pivot must not
        // see its own position). Root pivot = (0, 16, 0) px; hidden_child stayed 0.
        assertEquals(0.0f, stateBuffer[0], 1e-3f);
        assertEquals(16.0f, stateBuffer[1], 1e-3f);
        assertEquals(0.0f, stateBuffer[2], 1e-3f);
        assertEquals(0.0f, stateBuffer[8], 1e-3f);

        // Verify int-tail (OpenGL GpuRenderPath layout)
        ByteBuffer outInt = ByteBuffer.allocateDirect(3 * 144).order(ByteOrder.LITTLE_ENDIAN);
        assertTrue(SpmCoreBoneMatrixWriter.writeEvaluated(model, rootPose, rootNormal, params, null, 0x00F0, outInt, false));
        assertEquals(0x00F0, outInt.getInt(128));
        assertEquals(0, outInt.getInt(132));
        assertEquals(0, outInt.getInt(136));
        assertEquals(SpmCoreBoneMatrixWriter.FULL_BRIGHT_LIGHT, outInt.getInt(144 + 128));
        assertEquals(1, outInt.getInt(144 + 136));
        assertEquals(1, outInt.getInt(144 + 140), "raw GL bone_skin.vsh reads its glow flag from the 4th tail slot (pad1)");
        assertEquals(0, outInt.getInt(128 + 12));
        assertEquals(1, outInt.getInt(2 * 144 + 132));
        assertEquals(0, outInt.getInt(2 * 144 + 136));
        assertEquals(0, outInt.getInt(2 * 144 + 140));

        Matrix4f[] localMats = new Matrix4f[3];
        boolean[] visible = new boolean[3];
        float[] fallbackState = new float[3 * 4];
        assertTrue(SpmCoreBoneMatrixWriter.evaluateBoneLocalTransforms(model, params, fallbackState, localMats, visible));
        assertTrue(visible[0]);
        assertTrue(visible[1]);
        assertFalse(visible[2]);
        float[] localChildArr = new float[16];
        float[] expLocalChildArr = new float[16];
        localMats[1].get(localChildArr);
        expectedChild.get(expLocalChildArr);
        for (int i = 0; i < 16; i++) {
            assertEquals(expLocalChildArr[i], localChildArr[i], 1e-4f, "local child matrix element " + i);
        }
        // Same anchor semantics as the stateBuffer path: pivot only, own animation excluded.
        assertEquals(16.0f, fallbackState[1], 1e-3f);
    }

    @Test
    void nativePackedFlagsKeepIntTailOutOfThePassBits() {
        // ABI: bit0 = float tail; bits1..2 = pass filter. INT_TAIL(=2) must never be passed raw:
        // it decodes as pass 1 (NON_GLOW) and hides every glowing bone (Trissy halo on 1.21.1).
        assertEquals(0, SpmCoreBoneMatrixWriter.nativePackedFlags(false), "int tail + PASS_ALL encodes as 0");
        assertEquals(1, SpmCoreBoneMatrixWriter.nativePackedFlags(true), "float tail + PASS_ALL encodes as 1");
        assertEquals(0, (SpmCoreBoneMatrixWriter.nativePackedFlags(false) >> 1) & 3, "int tail must use PASS_ALL");
    }

    /**
     * Loads the native library when {@code -Dspm.native.library} points at one.
     *
     * <p>The host's own loader only runs inside the mod, so a unit test that wants to exercise the
     * native path has to bind the library itself. Passing nothing is the normal case and leaves the
     * test on the Java path.
     */
    private static void loadNativeIfAvailable() {
        String library = System.getProperty("spm.native.library");
        if (library == null || library.isBlank()) {
            return;
        }
        try {
            java.nio.file.Path path = java.nio.file.Path.of(library);
            String hash = java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(java.nio.file.Files.readAllBytes(path)));
            dev.spm.core.nativejni.NativeTransforms.load(path, hash);
        } catch (Exception alreadyLoadedOrMissing) {
            // A second `load` of the same library is refused by the provider; that is fine, the
            // native methods are already bound.
        }
    }

    /**
     * The native packed path and the Java writer must produce the same records.
     *
     * <p>The native path is an optimisation, so it must be invisible in the output. This runs the
     * same frame through both and compares the buffers. The comparison is by tolerance rather than
     * byte for byte because the two implementations group their trigonometry differently, which can
     * differ by about one ULP; both are inside the documented precision budget.
     *
     * <p>Order matters: the Java reference has to be produced <em>before</em> the library is bound,
     * because the writer makes exactly one compile attempt per model and latches the outcome. If the
     * library were loaded first, the "reference" would come from the native path as well and the
     * comparison would be vacuous.
     *
     * <p>When the native library is not loaded the test still runs and simply returns: the Java
     * path is the contract, and it has already been exercised by the assertions above.
     */
    @Test
    void theNativePackedPathAgreesWithTheJavaWriter() {
        BuiltModel model = twoBoneModel(true);
        float[] params = new float[3 * 12];
        params[2] = (float) (Math.PI / 2.0);
        params[4] = 8.0f;
        params[6] = 1.0f;
        params[7] = 1.0f;
        params[8] = 1.0f;
        params[11] = 1.0f;
        params[12 + 6] = 1.0f;
        params[12 + 7] = 1.0f;
        params[12 + 8] = 1.0f;
        params[12 + 11] = 1.0f;
        params[24 + 6] = 1.0f;
        params[24 + 7] = 1.0f;
        params[24 + 8] = 1.0f;
        params[24 + 9] = 1.0f;
        params[24 + 11] = 1.0f;

        Matrix4f rootPose = new Matrix4f().translate(1.0f, 2.0f, 3.0f);
        Matrix3f rootNormal = new Matrix3f().identity();
        int bytes = 3 * 144;

        // Java reference first: no library is bound yet, so this is the contract implementation.
        ByteBuffer reference = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
        assertTrue(SpmCoreBoneMatrixWriter.writeEvaluated(model, rootPose, rootNormal, params,
                new float[3 * 4], 0x00F0, reference, true));

        BuiltModel.ComputeCache cache = model.ensureComputeCache();
        assertNotNull(cache);
        // Re-arm the per-model compile latch so the library bound below is actually picked up.
        cache.closePacked();
        loadNativeIfAvailable();
        dev.spm.core.nativejni.NativePackedBoneEvaluator evaluator = cache.packedEvaluator();
        if (evaluator == null) {
            // No native build on this machine; the Java path is the contract and already ran.
            return;
        }
        assertEquals(3, evaluator.boneCount());
        System.out.println("[test] native packed path engaged for " + evaluator.boneCount() + " bones");
        try {
            ByteBuffer nativeOut = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
            assertTrue(SpmCoreBoneMatrixWriter.writeEvaluated(model, rootPose, rootNormal, params,
                    new float[3 * 4], 0x00F0, nativeOut, true));
            for (int i = 0; i < bytes; i += 4) {
                float expected = reference.getFloat(i);
                float actual = nativeOut.getFloat(i);
                float error = Math.abs(actual - expected) / Math.max(Math.abs(expected), 1f);
                assertTrue(error <= 1e-4f,
                        "native and Java records differ by " + error + " at byte " + i
                                + ": " + expected + " vs " + actual);
            }
        } finally {
            cache.closePacked();
        }
    }
}
