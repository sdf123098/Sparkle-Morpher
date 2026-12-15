package com.micaftic.morpher.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;

public interface MultiBufferSource {
    VertexConsumer getBuffer(RenderType renderType);

    static BufferSource submit(SubmitNodeCollector collector, PoseStack poseStack) {
        if (collector == null || poseStack == null) {
            return noop();
        }
        return new SubmitBufferSource(collector, poseStack);
    }

    static BufferSource noop() {
        return NoopBufferSource.INSTANCE;
    }

    interface BufferSource extends MultiBufferSource {
        default void endBatch() {
        }

        default void endBatch(RenderType renderType) {
        }
    }

    final class SubmitBufferSource implements BufferSource {
        private final SubmitNodeCollector collector;
        private final PoseStack poseStack;
        private final Map<RenderType, RecordingVertexConsumer> buffers = new IdentityHashMap<>(4);

        private SubmitBufferSource(SubmitNodeCollector collector, PoseStack poseStack) {
            this.collector = collector;
            this.poseStack = poseStack;
        }

        @Override
        public VertexConsumer getBuffer(RenderType renderType) {
            return this.buffers.computeIfAbsent(renderType, type -> {
                RecordingVertexConsumer buffer = new RecordingVertexConsumer();
                this.collector.submitCustomGeometry(this.poseStack, type, (pose, target) -> buffer.replay(target));
                return buffer;
            });
        }
    }

    final class NoopBufferSource implements BufferSource {
        private static final NoopBufferSource INSTANCE = new NoopBufferSource();
        private static final VertexConsumer NOOP_BUFFER = new NoopVertexConsumer();

        private NoopBufferSource() {
        }

        @Override
        public VertexConsumer getBuffer(RenderType renderType) {
            return NOOP_BUFFER;
        }
    }

    final class NoopVertexConsumer implements VertexConsumer {
        @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
        @Override public VertexConsumer setColor(int red, int green, int blue, int alpha) { return this; }
        @Override public VertexConsumer setColor(int color) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setUv3(float u, float v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float lineWidth) { return this; }
        @Override public void addVertex(float x, float y, float z, int color, float u, float v, int overlay, int light, float nx, float ny, float nz) { }
    }

    final class RecordingVertexConsumer implements VertexConsumer {
        private static final byte OP_FULL_VERTEX = 1;
        private static final byte OP_VERTEX = 2;
        private static final byte OP_COLOR_RGBA = 3;
        private static final byte OP_COLOR_INT = 4;
        private static final byte OP_UV = 5;
        private static final byte OP_UV1 = 6;
        private static final byte OP_UV2 = 7;
        private static final byte OP_UV3 = 8;
        private static final byte OP_NORMAL = 9;
        private static final byte OP_LINE_WIDTH = 10;

        private byte[] ops = new byte[256];
        private float[] floats = new float[1024];
        private int[] ints = new int[512];
        private int opCount;
        private int floatCount;
        private int intCount;

        private void pushOp(byte op) {
            if (this.opCount == this.ops.length) {
                this.ops = Arrays.copyOf(this.ops, this.ops.length << 1);
            }
            this.ops[this.opCount++] = op;
        }

        private void ensureFloats(int add) {
            int needed = this.floatCount + add;
            if (needed > this.floats.length) {
                int next = this.floats.length;
                while (next < needed) next <<= 1;
                this.floats = Arrays.copyOf(this.floats, next);
            }
        }

        private void ensureInts(int add) {
            int needed = this.intCount + add;
            if (needed > this.ints.length) {
                int next = this.ints.length;
                while (next < needed) next <<= 1;
                this.ints = Arrays.copyOf(this.ints, next);
            }
        }

        private void replay(VertexConsumer target) {
            byte[] opsArr = this.ops;
            float[] f = this.floats;
            int[] iv = this.ints;
            int count = this.opCount;
            int fi = 0;
            int ii = 0;
            for (int i = 0; i < count; i++) {
                switch (opsArr[i]) {
                    case OP_FULL_VERTEX -> {
                        target.addVertex(f[fi], f[fi + 1], f[fi + 2], iv[ii], f[fi + 3], f[fi + 4], iv[ii + 1], iv[ii + 2], f[fi + 5], f[fi + 6], f[fi + 7]);
                        fi += 8;
                        ii += 3;
                    }
                    case OP_VERTEX -> {
                        target.addVertex(f[fi], f[fi + 1], f[fi + 2]);
                        fi += 3;
                    }
                    case OP_COLOR_RGBA -> {
                        target.setColor(iv[ii], iv[ii + 1], iv[ii + 2], iv[ii + 3]);
                        ii += 4;
                    }
                    case OP_COLOR_INT -> target.setColor(iv[ii++]);
                    case OP_UV -> {
                        target.setUv(f[fi], f[fi + 1]);
                        fi += 2;
                    }
                    case OP_UV1 -> {
                        target.setUv1(iv[ii], iv[ii + 1]);
                        ii += 2;
                    }
                    case OP_UV2 -> {
                        target.setUv2(iv[ii], iv[ii + 1]);
                        ii += 2;
                    }
                    case OP_UV3 -> {
                        target.setUv3(f[fi], f[fi + 1]);
                        fi += 2;
                    }
                    case OP_NORMAL -> {
                        target.setNormal(f[fi], f[fi + 1], f[fi + 2]);
                        fi += 3;
                    }
                    case OP_LINE_WIDTH -> target.setLineWidth(f[fi++]);
                }
            }
        }

        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v, int overlay, int light, float nx, float ny, float nz) {
            pushOp(OP_FULL_VERTEX);
            ensureFloats(8);
            ensureInts(3);
            int fi = this.floatCount;
            this.floats[fi] = x;
            this.floats[fi + 1] = y;
            this.floats[fi + 2] = z;
            this.floats[fi + 3] = u;
            this.floats[fi + 4] = v;
            this.floats[fi + 5] = nx;
            this.floats[fi + 6] = ny;
            this.floats[fi + 7] = nz;
            this.floatCount = fi + 8;
            int ii = this.intCount;
            this.ints[ii] = color;
            this.ints[ii + 1] = overlay;
            this.ints[ii + 2] = light;
            this.intCount = ii + 3;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            pushOp(OP_VERTEX);
            ensureFloats(3);
            int fi = this.floatCount;
            this.floats[fi] = x;
            this.floats[fi + 1] = y;
            this.floats[fi + 2] = z;
            this.floatCount = fi + 3;
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            pushOp(OP_COLOR_RGBA);
            ensureInts(4);
            int ii = this.intCount;
            this.ints[ii] = red;
            this.ints[ii + 1] = green;
            this.ints[ii + 2] = blue;
            this.ints[ii + 3] = alpha;
            this.intCount = ii + 4;
            return this;
        }

        @Override
        public VertexConsumer setColor(int color) {
            pushOp(OP_COLOR_INT);
            ensureInts(1);
            this.ints[this.intCount++] = color;
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            pushOp(OP_UV);
            ensureFloats(2);
            int fi = this.floatCount;
            this.floats[fi] = u;
            this.floats[fi + 1] = v;
            this.floatCount = fi + 2;
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            pushOp(OP_UV1);
            ensureInts(2);
            int ii = this.intCount;
            this.ints[ii] = u;
            this.ints[ii + 1] = v;
            this.intCount = ii + 2;
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            pushOp(OP_UV2);
            ensureInts(2);
            int ii = this.intCount;
            this.ints[ii] = u;
            this.ints[ii + 1] = v;
            this.intCount = ii + 2;
            return this;
        }

        @Override
        public VertexConsumer setUv3(float u, float v) {
            pushOp(OP_UV3);
            ensureFloats(2);
            int fi = this.floatCount;
            this.floats[fi] = u;
            this.floats[fi + 1] = v;
            this.floatCount = fi + 2;
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            pushOp(OP_NORMAL);
            ensureFloats(3);
            int fi = this.floatCount;
            this.floats[fi] = x;
            this.floats[fi + 1] = y;
            this.floats[fi + 2] = z;
            this.floatCount = fi + 3;
            return this;
        }

        @Override
        public VertexConsumer setLineWidth(float lineWidth) {
            pushOp(OP_LINE_WIDTH);
            ensureFloats(1);
            this.floats[this.floatCount++] = lineWidth;
            return this;
        }
    }
}
