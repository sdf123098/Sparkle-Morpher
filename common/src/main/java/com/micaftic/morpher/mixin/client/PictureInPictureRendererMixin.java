package com.micaftic.morpher.mixin.client;

import com.micaftic.morpher.client.renderer.WorldRenderState;
import com.micaftic.morpher.client.renderer.preview.PreviewRenderBridge;
import com.micaftic.morpher.client.renderer.preview.NativeCardPreviewCache;
import com.micaftic.morpher.client.renderer.preview.StaticPreviewCache;
import com.micaftic.morpher.core.gpu.VulkanBoneArena;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Retains vanilla's texture lifecycle and only opts static model cards into its reuse hook. */
@Mixin(PictureInPictureRenderer.class)
public abstract class PictureInPictureRendererMixin {
    @Shadow @Final private Projection projection;
    @Unique private final StaticPreviewCache spm$cache=new StaticPreviewCache();
    @Unique private final Matrix4f spm$previewProjection=new Matrix4f();
    @Unique private Object spm$incomingKey;
    @Unique private boolean spm$previewProjectionBound;
    @Inject(method="prepare",at=@At("HEAD"),cancellable=true)
    private void spm$begin(PictureInPictureRenderState state,GuiRenderState gui,FeatureRenderDispatcher dispatcher,int scale,CallbackInfo ci){
        if (!NativeCardPreviewCache.isDedicatedRenderer(this) && state instanceof GuiEntityRenderState entity
                && NativeCardPreviewCache.prepare(entity,gui,dispatcher,scale)) {
            ci.cancel();
            return;
        }
        spm$incomingKey=state instanceof GuiEntityRenderState entity?PreviewRenderBridge.staticKey(entity.renderState()):null;
    }
    @Inject(method="prepare",at=@At(value="INVOKE",target="Lnet/minecraft/client/gui/render/pip/PictureInPictureRenderer;renderToTexture(Lnet/minecraft/client/renderer/state/gui/pip/PictureInPictureRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
    private void spm$bindPreviewProjection(PictureInPictureRenderState state,GuiRenderState gui,FeatureRenderDispatcher dispatcher,int scale,CallbackInfo ci){
        VulkanBoneArena.beginPreviewFrame();
        if (this.projection != null) {
            WorldRenderState.beginPreview(this.projection.getMatrix(spm$previewProjection));
            spm$previewProjectionBound = true;
        }
    }
    @Inject(method="textureIsReadyToBlit",at=@At("HEAD"),cancellable=true)
    private void spm$reuse(PictureInPictureRenderState state,CallbackInfoReturnable<Boolean> cir){
        if(spm$cache.canReuse(spm$incomingKey))cir.setReturnValue(true);
    }
    @Inject(method="prepare",at=@At("RETURN"))
    private void spm$finished(PictureInPictureRenderState state,GuiRenderState gui,FeatureRenderDispatcher dispatcher,int scale,CallbackInfo ci){
        VulkanBoneArena.endPreviewFrame();
        if (spm$previewProjectionBound) {
            WorldRenderState.endPreview();
            spm$previewProjectionBound = false;
        }
        spm$cache.rendered(spm$incomingKey);spm$incomingKey=null;
        if(state instanceof GuiEntityRenderState entity)PreviewRenderBridge.finishGuiState(entity.renderState());
    }
}
