package com.micaftic.morpher.client.renderer;

import com.micaftic.morpher.capability.VehicleCapability;
import com.micaftic.morpher.client.ClientModelManager;
import com.micaftic.morpher.client.animation.particle.AnimationParticleRuntime;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostEntityModelData;
import com.micaftic.morpher.client.entity.LivingAnimatable;
import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.client.render.ModelScenePose;
import com.micaftic.morpher.client.render.RenderContext;
import com.micaftic.morpher.client.renderer.gltf.GltfMaterialResolver;
import com.micaftic.morpher.client.renderer.gltf.GltfPlayerActionMapper;
import com.micaftic.morpher.client.renderer.gltf.GltfRenderTypes;
import com.micaftic.morpher.client.renderer.gltf.GltfVertexConsumerRenderer;
import com.micaftic.morpher.client.renderer.layer.HeldItemLayer;
import com.micaftic.morpher.client.upload.IResourceLocatable;
import com.micaftic.morpher.client.upload.UploadManager;
import com.micaftic.morpher.core.api.client.RenderLivingBridge;
import com.micaftic.morpher.resource.gltf.GltfAnimationClock;
import com.micaftic.morpher.resource.gltf.GltfAnimationController;
import com.micaftic.morpher.resource.gltf.GltfHandNodeResolver;
import com.micaftic.morpher.resource.gltf.GltfModel;
import com.micaftic.morpher.resource.gltf.GltfSceneEvaluator;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;
import java.util.Optional;

@SuppressWarnings({"rawtypes", "unchecked"})
public abstract class SpmReplacedEntityRenderer<TEntity extends LivingEntity, T extends LivingAnimatable<TEntity>>
        extends LivingEntityRenderer implements ISpmRenderer<T> {

    public final List<SpmLayerRenderer<T>> layerRenderers = new ObjectArrayList<>();
    public Matrix4f dispatchedMat = new Matrix4f();
    public Matrix4f renderEarlyMat = new Matrix4f();
    public MultiBufferSource rtb;
    private RenderCycle currentModelRenderCycle = RenderCycle.INITIAL;
    private boolean fallFlyingPitchHandledByAnimation;

    public SpmReplacedEntityRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel(context.bakeLayer(ModelLayers.PLAYER_SLIM), true), 0.5f);
        this.rtb = null;
    }

    public static int packOverlayCoords(LivingEntity entity, float u) {
        return OverlayTexture.pack(OverlayTexture.u(u), OverlayTexture.v(entity.hurtTime > 0 || entity.deathTime > 0));
    }

    @Override
    @NotNull
    public RenderCycle getCurrentModelRenderCycle() {
        return this.currentModelRenderCycle;
    }

    @Override
    public void setCurrentModelRenderCycle(RenderCycle cycle) {
        this.currentModelRenderCycle = cycle;
    }

    @Override
    public void renderEarly(T animatable, PoseStack poseStack, float partialTick, MultiBufferSource bufferSource,
                            VertexConsumer buffer, int packedLight, int packedOverlayIn,
                            float red, float green, float blue, float alpha) {
        this.renderEarlyMat.set(poseStack.last().pose());
        ISpmRenderer.super.renderEarly(animatable, poseStack, partialTick, bufferSource, buffer, packedLight, packedOverlayIn, red, green, blue, alpha);
    }

    public void renderEntity(T animatable, float entityYaw, float partialTick, PoseStack poseStack,
                             MultiBufferSource bufferSource, int packedLight) {
        renderEntityWithTexture(animatable, null, entityYaw, partialTick, poseStack, bufferSource, packedLight);
    }

    public void renderEntityWithTexture(T animatable, @Nullable Identifier textureLocation, float entityYaw,
                                        float partialTick, PoseStack poseStack, MultiBufferSource multiBufferSource,
                                        int packedLight) {
        Direction bedOrientation;
        if (RenderLivingBridge.firePre(animatable.getEntity(), this, partialTick, poseStack, multiBufferSource, packedLight)) {
            return;
        }
        if (animatable.getModelAssembly() != null && animatable.getModelAssembly().isGltf()) {
            renderGltfEntity(animatable, textureLocation, entityYaw, partialTick, poseStack, multiBufferSource, packedLight);
            TEntity entity = animatable.getEntity();
            ((LivingEntityRendererAccessor) this).tlm$renderNameTag(entity, entityYaw, partialTick, poseStack, multiBufferSource, packedLight);
            RenderLivingBridge.firePost(entity, this, partialTick, poseStack, multiBufferSource, packedLight);
            return;
        }
        HostActionEvent<?> event = animatable.processAnimation(partialTick);
        TEntity entity = animatable.getEntity();
        Minecraft minecraft = Minecraft.getInstance();
        if (event != null && minecraft.player != null) {
            HostEntityModelData modelData = event.getModelData();
            this.dispatchedMat.set(poseStack.last().pose());
            setCurrentModelRenderCycle(RenderCycle.INITIAL);
            poseStack.pushPose();
            try {
                if (entity.getPose() == Pose.SLEEPING && (bedOrientation = entity.getBedOrientation()) != null) {
                    float eyeHeight = entity.getEyeHeight(Pose.STANDING) - 0.1f;
                    poseStack.translate((-bedOrientation.getStepX()) * eyeHeight, 0.0f, (-bedOrientation.getStepZ()) * eyeHeight);
                }
                boolean previousFallFlyingPitchState = this.fallFlyingPitchHandledByAnimation;
                boolean authoredPitchApplies = animatable.getModelAssembly() != null
                        && animatable.getModelAssembly().getAnimationBundle() != null
                        && animatable.getModelAssembly().getAnimationBundle().isFallFlyingPitchHandledByAnimation();
                this.fallFlyingPitchHandledByAnimation = authoredPitchApplies;
                try {
                    setupRotations(entity, poseStack, modelData.lerpedAge, modelData.lerpBodyRot, partialTick);
                } finally {
                    this.fallFlyingPitchHandledByAnimation = previousFallFlyingPitchState;
                }
                if (animatable.getEntity().getVehicle() != null && !RenderContext.isGuiPreview()) {
                    Entity vehicle = animatable.getEntity().getVehicle();
                    VehicleCapability.getIfPresent(vehicle).ifPresent(cap -> {
                        if (cap.isModelReady()) {
                            Vector3f offset = cap.getExpressionOffset();
                            if (offset != null) {
                                poseStack.rotate(new Quaternionf().rotateZYX(offset.z, 0.0f, offset.x).invert());
                            }
                        }
                    });
                }
                preRenderCallback(entity, poseStack, partialTick);
                poseStack.translate(0.0f, 0.01f, 0.0f);
                ModelScenePose scenePose = animatable.getCurrentModel();
                animatable.applyFiguraFrame(partialTick, scenePose);
                // Bones are evaluated by now, so the clip's own root pitch is known: correct the pose stack
                // to the vanilla target instead of guessing from a per-model boolean. See applyFallFlyingResidual.
                applyFallFlyingResidual(entity, poseStack, partialTick, authoredPitchApplies, scenePose);
                Identifier renderTexture = textureLocation == null ? animatable.getTextureLocation() : textureLocation;
                int textureIndex = textureLocation == null ? animatable.getTextureIndex() : 0;
                RenderType renderType = getRenderType(
                        renderTexture,
                        !entity.isInvisibleTo(minecraft.player),
                        false,
                        scenePose.getGeoModel().isTranslucentTexture(textureIndex));
                boolean useExtraPlayer = animatable.isRenderLayersFirst();
                int argb = getRenderColor(animatable, partialTick, poseStack, multiBufferSource, null, packedLight);
                float red = ((argb >>> 16) & 0xFF) / 255.0f;
                float green = ((argb >>> 8) & 0xFF) / 255.0f;
                float blue = (argb & 0xFF) / 255.0f;
                float alpha = ((argb >>> 24) & 0xFF) / 255.0f;
                int overlay = packOverlayCoords(entity, getHurtOverlayProgress(entity, partialTick));
                boolean isCardPreview = animatable instanceof com.micaftic.morpher.client.entity.PlayerPreviewEntity preview && preview.isCardPreview();
                renderWithBone(scenePose, animatable, partialTick, poseStack, multiBufferSource, null, packedLight, overlay, red, green, blue, alpha);
                if (!isCardPreview) {
                    AnimationParticleRuntime.flush(animatable, event, this.dispatchedMat, poseStack.last().pose());
                }
                if (!isCardPreview && useExtraPlayer && !entity.isSpectator()) {
                    render(animatable, partialTick, poseStack, multiBufferSource, packedLight, event, modelData);
                }
                if (renderType != null) {
                    renderWithBoneAndRenderType(scenePose, animatable, partialTick, renderType, poseStack, multiBufferSource, textureIndex, null, packedLight, overlay, red, green, blue, alpha, renderTexture);
                }
                if (!isCardPreview && !useExtraPlayer && !entity.isSpectator()) {
                    render(animatable, partialTick, poseStack, multiBufferSource, packedLight, event, modelData);
                }
            } finally {
                poseStack.popPose();
            }
        }
        ((LivingEntityRendererAccessor) this).tlm$renderNameTag(entity, entityYaw, partialTick, poseStack, multiBufferSource, packedLight);
        RenderLivingBridge.firePost(entity, this, partialTick, poseStack, multiBufferSource, packedLight);
    }

    private void renderGltfEntity(T animatable, @Nullable Identifier overrideTexture, float entityYaw, float partialTick,
                                  PoseStack poseStack, MultiBufferSource bufferSource, int packedLight) {
        TEntity entity = animatable.getEntity();
        ModelAssembly assembly = animatable.getModelAssembly();
        if (assembly == null || assembly.getGltfModel() == null) return;
        poseStack.pushPose();
        try {
            setupRotations(entity, poseStack, entity.tickCount + partialTick,
                    Mth.rotLerp(partialTick, entity.yBodyRotO, entity.yBodyRot), partialTick);
            preRenderCallback(entity, poseStack, partialTick);
            poseStack.translate(0.0f, 0.01f, 0.0f);
            GltfModel model = assembly.getGltfModel();
            float renderScale = model.recommendedMinecraftScale();
            poseStack.scale(renderScale, renderScale, renderScale);
            if (model.scenes().isEmpty() || model.defaultScene() < 0) return;
            GltfSceneEvaluator evaluator = assembly.getOrCreateGltfEvaluator();
            float clock = GltfAnimationClock.fromMinecraftTicks(entity.tickCount, partialTick);
            GltfAnimationController controller = animatable.getGltfAnimationController();
            if (controller == null) controller = new GltfAnimationController(model);
            controller.selectState(GltfPlayerActionMapper.resolveForMotion(entity), clock);
            GltfSceneEvaluator.Pose pose = controller.evaluate(evaluator, model.defaultScene(), clock);
            java.util.function.Function<GltfModel.Material, GltfMaterialResolver.ResolvedMaterial<Identifier>> materialResolver =
                    material -> GltfMaterialResolver.resolve(
                            material, ClientModelManager.getDefaultTexture(), overrideTexture, textureIndex -> {
                                if (material == null) return null;
                                var texture = assembly.getGltfTexture(material.baseColorTextureIndex());
                                if (texture == null) return null;
                                IResourceLocatable locatable = UploadManager.getOrCreateLocatable(texture, true);
                                return locatable.getResourceLocationOrNull();
                            });
            int overlay = packOverlayCoords(entity, getHurtOverlayProgress(entity, partialTick));
            net.minecraft.client.renderer.SubmitNodeCollector collector = SubmitRenderContext.get();
            if (collector == null || !com.micaftic.morpher.core.gpu.Blaze3DGltfRenderPath.trySubmit(
                    collector, model, pose, model.defaultScene(), poseStack.last(), materialResolver,
                    packedLight, overlay, 1.0f, 1.0f, 1.0f, 1.0f)) {
                java.util.function.Function<GltfModel.Material, VertexConsumer> consumerFactory = material -> {
                    GltfMaterialResolver.ResolvedMaterial<Identifier> resolved = materialResolver.apply(material);
                    return bufferSource.getBuffer(GltfRenderTypes.get(resolved.texture(), resolved.alphaMode(), resolved.doubleSided()));
                };
                GltfVertexConsumerRenderer.render(model, evaluator, pose, poseStack, consumerFactory,
                        packedLight, overlay, 1.0f, 1.0f, 1.0f, 1.0f);
            }
            renderGltfHeldItems(animatable, model, pose, poseStack, bufferSource, packedLight, partialTick, model.recommendedMinecraftScale());
        } finally {
            poseStack.popPose();
        }
    }

    private void renderGltfHeldItems(T animatable, GltfModel model, GltfSceneEvaluator.Pose pose,
                                     PoseStack poseStack, MultiBufferSource bufferSource, int packedLight,
                                     float partialTick, float renderScale) {
        HeldItemLayer itemLayer = null;
        for (SpmLayerRenderer<T> layerRenderer : this.layerRenderers) {
            if (layerRenderer instanceof HeldItemLayer) {
                itemLayer = (HeldItemLayer) layerRenderer;
                break;
            }
        }
        if (itemLayer == null) return;
        TEntity entity = animatable.getEntity();
        renderGltfHeldItem(itemLayer, entity, entity.getMainHandItem(), entity.getMainArm(), model, pose,
                poseStack, bufferSource, packedLight, partialTick, renderScale);
        renderGltfHeldItem(itemLayer, entity, entity.getOffhandItem(), entity.getMainArm().getOpposite(), model, pose,
                poseStack, bufferSource, packedLight, partialTick, renderScale);
    }

    private void renderGltfHeldItem(HeldItemLayer itemLayer, LivingEntity entity, ItemStack itemStack,
                                    HumanoidArm humanoidArm, GltfModel model, GltfSceneEvaluator.Pose pose,
                                    PoseStack poseStack, MultiBufferSource bufferSource, int packedLight,
                                    float partialTick, float renderScale) {
        if (itemStack == null || itemStack.isEmpty()) return;
        GltfHandNodeResolver.Hand hand = humanoidArm == HumanoidArm.LEFT
                ? GltfHandNodeResolver.Hand.LEFT : GltfHandNodeResolver.Hand.RIGHT;
        int handNode = GltfHandNodeResolver.find(model, hand);
        if (handNode < 0) return;
        poseStack.pushPose();
        try {
            poseStack.mulPose(pose.worldMatrix(handNode));
            if (renderScale != 0.0f && renderScale != 1.0f) {
                poseStack.scale(1.0f / renderScale, 1.0f / renderScale, 1.0f / renderScale);
            }
            itemLayer.renderGltfThirdPersonItem(entity, itemStack, humanoidArm, poseStack, bufferSource,
                    packedLight, partialTick);
        } finally {
            poseStack.popPose();
        }
    }

    public void render(T entity, float partialTick, PoseStack poseStack, MultiBufferSource bufferSource,
                       int packedLightIn, HostActionEvent<?> event, HostEntityModelData data) {
        if (entity instanceof com.micaftic.morpher.client.entity.PlayerPreviewEntity) return;
        for (SpmLayerRenderer<T> layerRenderer : this.layerRenderers) {
            layerRenderer.render(poseStack, bufferSource, packedLightIn, entity, event.getLimbSwing(),
                    event.getLimbSwingAmount(), partialTick, data.lerpedAge, data.rawNetHeadYaw, data.rawHeadPitch);
        }
    }

    public float getHurtOverlayProgress(TEntity entity, float partialTick) {
        return 0.0f;
    }

    public void preRenderCallback(TEntity entity, PoseStack poseStack, float partialTick) {
    }

    public void setupRotations(TEntity entity, PoseStack poseStack, float ageInTicks, float rotationYaw, float partialTicks) {
        int deathTime = entity.deathTime;
        boolean autoSpinAttack = entity.isAutoSpinAttack();
        if (deathTime > 0) {
            entity.deathTime = 0;
        }
        if (autoSpinAttack) {
            entity.setLivingEntityFlag(4, false);
        }
        if (entity.onClimbable() && !RenderContext.isGuiPreview()) {
            Optional<BlockPos> lastClimbablePos = entity.getLastClimbablePos();
            if (lastClimbablePos.isPresent()) {
                Optional<Direction> facing = entity.level().getBlockState(lastClimbablePos.get()).getOptionalValue(HorizontalDirectionalBlock.FACING);
                if (facing.isPresent()) {
                    rotationYaw = facing.get().getOpposite().get2DDataValue() * 90;
                }
            }
        }
        if (entity.getPose() == Pose.SLEEPING) {
            Direction bedOrientation = entity.getBedOrientation();
            float sleepRotation = bedOrientation == null ? rotationYaw : sleepDirectionToRotation(bedOrientation);
            poseStack.rotate(Axis.YP.rotationDegrees(sleepRotation));
            poseStack.rotate(Axis.ZP.rotationDegrees(90.0f));
            poseStack.rotate(Axis.YP.rotationDegrees(270.0f));
        } else {
            poseStack.rotate(Axis.YP.rotationDegrees(180.0f - rotationYaw));
            if (entity.isFallFlying() && !RenderContext.isGuiPreview()) {
                applyFallFlyingRotation(entity, poseStack, partialTicks, autoSpinAttack, this.fallFlyingPitchHandledByAnimation);
            }
        }
        if (deathTime > 0) {
            entity.deathTime = deathTime;
        }
        if (autoSpinAttack) {
            entity.setLivingEntityFlag(4, true);
        }
    }

    /**
     * Corrects the fall-flying pitch to the vanilla target once the bones are evaluated.
     *
     * <p>The old design split the work with a per-model boolean: either the pose stack added
     * {@code -(90 + xRot)} and the clip added nothing, or the reverse. That boolean only looked for a
     * root-bone rotation in a clip literally named {@code elytra_fly}, so any pack that pitched the body
     * on {@code AllBody}/{@code UpBody}, or named the clip {@code elytra}/{@code glide}, got the pose stack
     * pitch <em>and</em> its own pitch — the reported "weird pitch rotation". Here the clip's own root
     * pitch is measured after evaluation and only the difference to the vanilla target is applied, so the
     * total is correct no matter where the author put the rotation.</p>
     *
     * <p>Deliberately a no-op for the two cases that already looked right: authored pitch equals the target
     * (SPM presets), or no authored pitch while the pose stack already added the target (builtin models).</p>
     */
    private static void applyFallFlyingResidual(LivingEntity entity, PoseStack poseStack, float partialTicks,
                                                boolean animationHandlesPitch, ModelScenePose scenePose) {
        if (!entity.isFallFlying() || RenderContext.isGuiPreview() || entity.isAutoSpinAttack()) {
            return;
        }
        float ticks = (float) entity.getFallFlyingTicks() + partialTicks;
        float progress = Math.clamp(ticks * ticks / 100.0f, 0.0f, 1.0f);
        float target = progress * (-90.0f - Math.clamp(entity.getXRot(), -90.0f, 90.0f));
        float appliedByPoseStack = animationHandlesPitch ? 0.0f : target;
        // 静态检测认定「动画接管了俯仰」（作者的 elytra 片段在躯干链上写了旋转）：YSM 原版不加原版俯仰，这里也不补。
        if (animationHandlesPitch) {
            return;
        }
        float authored = authoredBodyPitchDegrees(scenePose);
        // 作者在 clip 里自己摆了飞行俯仰（火花写在 AllBody / elytra_fly1 上）：YSM 原版对这种模型
        // **根本不加**原版俯仰——它的 setupRotations 只调 LivingEntityRenderer 的版本，
        // PlayerRenderer 里那段 `progress * (-90 - xRot)` 永远不会执行。所以这里什么都不补，保住作者的角度。
        // 只有作者没摆时，才把 pose stack 已经加过的那一段补齐到原版目标（内置/预置模型的老行为）。
        if (Math.abs(authored) > AUTHORED_PITCH_EPSILON) {
            return;
        }
        float residual = target - appliedByPoseStack;
        // Below a tenth of a degree the correction is invisible; skipping it keeps the existing preset
        // models bit-identical instead of introducing float noise into every glide frame.
        if (Math.abs(residual) > 0.1f) {
            poseStack.rotate(Axis.XP.rotationDegrees(residual));
        }
    }

    /** 角度小于这个值视为「作者没有摆飞行俯仰」（0.5° 在任何分辨率下都看不出来）。 */
    private static final float AUTHORED_PITCH_EPSILON = 0.5f;

    /** 躯干链的终端骨名（小写）。作者把飞行俯仰写在链上任意一根，都要能被测出来。 */
    private static final String[] BODY_PITCH_CHAIN_TIPS = {"head", "allbody", "upbody", "bodys", "body", "torso"};

    /**
     * 作者摆出来的身体俯仰（度）：从头骨（或 AllBody/UpBody）沿父链累加 X 旋转。
     *
     * <p>为什么不再只看「第一根根骨」：YSM 包的躯干是 {@code Mroot → Root → AllBody → UpBody → Head}
     * 这样的单链，俯仰通常落在 AllBody/UpBody 上（火花 v1.0 的 {@code elytra_fly} 就是
     * {@code AllBody: [4,0,-7]}）。只读第一根根骨会得到 0，于是原版俯仰被加上去、作者的角度被顶掉。</p>
     */
    private static float authoredBodyPitchDegrees(@Nullable ModelScenePose scenePose) {
        if (scenePose == null) {
            return 0.0f;
        }
        var geo = scenePose.getGeoModel();
        if (geo == null || geo.bones == null || geo.bones.isEmpty()) {
            return 0.0f;
        }
        int index = -1;
        for (String tip : BODY_PITCH_CHAIN_TIPS) {
            index = findBoneIndex(geo.bones, tip);
            if (index >= 0) {
                break;
            }
        }
        if (index < 0) {
            for (int i = 0; i < geo.bones.size(); i++) {
                if (geo.bones.get(i).parentIdx < 0) {
                    index = i;
                    break;
                }
            }
        }
        float degrees = 0.0f;
        int guard = 0;
        while (index >= 0 && index < geo.bones.size() && guard++ < 16) {
            var bone = geo.bones.get(index);
            var view = scenePose.getBone(bone.getName());
            if (view != null) {
                degrees += (float) Math.toDegrees(view.getRotationX());
            }
            index = bone.parentIdx;
        }
        return degrees;
    }

    private static int findBoneIndex(java.util.List<com.micaftic.morpher.client.render.ModelBone> bones, String lowerName) {
        for (int i = 0; i < bones.size(); i++) {
            String name = bones.get(i).getName();
            if (name != null && name.toLowerCase(java.util.Locale.ROOT).equals(lowerName)) {
                return i;
            }
        }
        return -1;
    }

    private static void applyFallFlyingRotation(LivingEntity entity, PoseStack poseStack, float partialTicks,
                                                boolean autoSpinAttack, boolean animationHandlesPitch) {
        float ticks = (float) entity.getFallFlyingTicks() + partialTicks;
        float progress = Math.clamp(ticks * ticks / 100.0f, 0.0f, 1.0f);
        if (!autoSpinAttack && !animationHandlesPitch) {
            poseStack.rotate(Axis.XP.rotationDegrees(progress * (-90.0f - entity.getXRot())));
        }
        Vec3 view = entity.getViewVector(partialTicks);
        Vec3 movement = entity.getDeltaMovement();
        double movementHorizontal = movement.horizontalDistanceSqr();
        double viewHorizontal = view.horizontalDistanceSqr();
        if (movementHorizontal > 0.0d && viewHorizontal > 0.0d) {
            double dot = (movement.x * view.x + movement.z * view.z) / Math.sqrt(movementHorizontal * viewHorizontal);
            double cross = movement.x * view.z - movement.z * view.x;
            poseStack.rotate(Axis.YP.rotation((float) (Math.signum(cross) * Math.acos(Math.clamp(dot, -1.0d, 1.0d)))));
        }
    }

    private static float sleepDirectionToRotation(Direction direction) {
        return switch (direction) {
            case SOUTH -> 90.0f;
            case WEST -> 0.0f;
            case NORTH -> 270.0f;
            case EAST -> 180.0f;
            default -> 0.0f;
        };
    }

    public boolean shouldShowName(TEntity entity) {
        double d = entity.isDiscrete() ? 32.0d : 64.0d;
        return Minecraft.getInstance().getEntityRenderDispatcher().distanceToSqr(entity) < d * d
                && entity == Minecraft.getInstance().getEntityRenderDispatcher().crosshairPickEntity
                && entity.hasCustomName();
    }

    public final boolean addLayerRenderer(SpmLayerRenderer<T> layerRenderer) {
        return this.layerRenderers.add(layerRenderer);
    }

    @Override
    public MultiBufferSource getCurrentRTB() {
        return this.rtb;
    }

    @Override
    public void setCurrentRTB(MultiBufferSource bufferSource) {
        this.rtb = bufferSource;
    }
}
