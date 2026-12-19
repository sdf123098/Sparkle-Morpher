package com.micaftic.morpher.core.gpu;

import com.micaftic.morpher.client.render.ModelRendererBridge.BoneRenderPass;
import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.core.compat.oculus.OculusCompat;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.*;
import net.minecraft.client.renderer.feature.submit.BatchableSubmit;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import java.util.ArrayList;
import java.util.List;

/** GPU skinning is a normal feature: Minecraft owns the world/hand/PIP phase and target. */
public final class VulkanModelFeatureRenderer implements FeatureRenderer<VulkanModelFeatureRenderer.Draw> {
    public static final FeatureRendererType<Draw> TYPE = FeatureRendererType.create("SparkleMorpherVulkanSkinning");
    private final List<Draw> prepared = new ArrayList<>();
    /** Frames whose prepared list was dropped because finishExecute never ran; diagnostic only. */
    private int staleFrames;

    public record Draw(RenderType renderType, Blaze3DGpuDraw prepared) implements BatchableSubmit {
        @Override public Object batchKey() { return renderType; }
        @Override public FeatureRendererType<Draw> featureType() { return TYPE; }
    }

    public static boolean trySubmitCustom(SubmitNodeCollector collector, RenderType renderType,
            Blaze3DGpuDraw prepared) {
        if (collector == null || renderType == null || prepared == null
                || !(collector.order(0) instanceof SubmitNodeCollection collection)) {
            return false;
        }
        submitPrepared(collection, renderType, prepared);
        return true;
    }

    public static boolean trySubmit(SubmitNodeCollector collector, RenderType renderType,
            PoseStack.Pose pose, BuiltModel model, float[] bones, float[] state, int packedLight,
            int packedOverlay, float r, float g, float b, float a, Identifier texture, BoneRenderPass bonePass) {
        return trySubmit(collector, renderType, pose, model, bones, state, packedLight, packedOverlay,
                r, g, b, a, texture, bonePass, 0);
    }

    public static boolean trySubmit(SubmitNodeCollector collector, RenderType renderType,
            PoseStack.Pose pose, BuiltModel model, float[] bones, float[] state, int packedLight,
            int packedOverlay, float r, float g, float b, float a, Identifier texture, BoneRenderPass bonePass,
            int renderPartMask) {
        return trySubmitPrepared(collector, renderType, pose, model, bones, state, packedLight, packedOverlay,
                r, g, b, a, texture, bonePass, renderPartMask) != null;
    }

    public static Blaze3DRenderPath.PreparedDraw trySubmitPrepared(SubmitNodeCollector collector, RenderType renderType,
            PoseStack.Pose pose, BuiltModel model, float[] bones, float[] state, int packedLight,
            int packedOverlay, float r, float g, float b, float a, Identifier texture, BoneRenderPass bonePass,
            int renderPartMask) {
        boolean shaderPackInUse = OculusCompat.isShaderPackInUse()
                && !com.micaftic.morpher.client.render.RenderContext.isAnyPreview();
        // Both OpenGL and Vulkan share the Blaze3D texel-buffer channel. Only the explicit
        // bone-storage rollback or renderer policy gates select the Java bridge.
        if (!Blaze3DRenderPath.isEnabled()) {
            if (!Blaze3DBoneStorageMode.isTexelEnabled() && model != null && model.bakedBones != null) {
                Blaze3DBoneTelemetry.recordCpuFallback(model.bakedBones.size());
            }
            return null;
        }
        if (shaderPackInUse || !(collector.order(0) instanceof SubmitNodeCollection collection)) return null;
        var prepared = Blaze3DRenderPath.prepare(model, pose, bones, state, renderPartMask, packedLight, packedOverlay,
                r, g, b, a, texture, renderType.hasBlending(), bonePass, renderType.isOutline());
        if (prepared == null) {
            // prepare() owns failure telemetry (texture/device/upload/snapshot); the gates above
            // are the only returns that have not recorded a rejected submission yet.
            return null;
        }
        submitPrepared(collection, renderType, prepared);
        return prepared;
    }

    public static boolean trySubmitSharedBones(SubmitNodeCollector collector, RenderType renderType,
            Blaze3DRenderPath.PreparedDraw source, float r, float g, float b, float a, Identifier texture) {
        boolean shaderPackInUse = OculusCompat.isShaderPackInUse()
                && !com.micaftic.morpher.client.render.RenderContext.isAnyPreview();
        if (source == null || shaderPackInUse || !(collector.order(0) instanceof SubmitNodeCollection collection)) {
            return false;
        }
        var prepared = Blaze3DRenderPath.prepareWithSharedBones(
                source, r, g, b, a, texture, renderType.hasBlending(), renderType.isOutline());
        if (prepared == null) {
            return false;
        }
        submitPrepared(collection, renderType, prepared);
        return true;
    }

    private static void submitPrepared(SubmitNodeCollection collection, RenderType renderType,
            Blaze3DGpuDraw prepared) {
        Draw draw = new Draw(renderType, prepared);
        if (renderType.isOutline()) collection.outline.submit(draw);
        else if (renderType.hasBlending()) collection.translucentCustomGeometry.submit(draw);
        else collection.solid.submit(draw);
    }

    @Override public void prepareGroup(FeatureFrameContext context, List<Draw> submits, boolean ordered) {
        // A frame that never reached finishExecute (skip / cancel / exception) must not leak its draws
        // into the next frame: their arena slices belong to a frame the GPU has already moved past.
        if (!prepared.isEmpty()) {
            staleFrames++;
            GpuDebugLog.warn("Blaze3D feature frame left {} prepared draw(s) uncleared; dropping them "
                    + "instead of carrying them into the next frame", prepared.size());
            prepared.clear();
        }
        prepared.addAll(submits);
        for (Draw draw : submits) draw.prepared.prepareView();
    }

    @Override public void executeGroup(FeatureFrameContext context, net.minecraft.client.renderer.oit.OitStage stage,
            com.mojang.renderpearl.api.commands.RenderPass pass, int group, List<Draw> submits, boolean ordered) {
        for (Draw draw : submits) {
            draw.prepared.drawInto(pass, stage);
        }
    }

    @Override public void finishExecute(FeatureFrameContext context) {
        // Bone storage is owned by VulkanBoneArena for the whole frame and fenced once at the frame
        // boundary, so there is nothing per-draw to retire — only the frame's references to drop.
        prepared.clear();
    }
}
