package com.micaftic.morpher.client.entity;

import com.micaftic.morpher.cloud.client.CloudPlayerMotionSync;
import com.micaftic.morpher.client.animation.controller.UnifiedPlayerActionController;
import com.micaftic.morpher.client.animation.molang.MolangEventDispatcher;
import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostMolangScript;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.client.render.RenderContext;
import com.micaftic.morpher.core.compat.oculus.OculusCompat;
import com.micaftic.morpher.resource.models.ModelProperties;
import com.micaftic.morpher.util.data.OrderedStringMap;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.util.AnimationRouletteDebugLog;

public abstract class CustomPlayerEntity extends LivingAnimatable<Player> implements RoamingPropertyHolder {

    public final boolean isLocalPlayer;

    public boolean isModelSwitching;

    public String selectedModelId;

    public boolean isDisabled;

    private boolean capActionObservedRunning;

    private List<HostMolangScript> syncIValues;

    public CustomPlayerEntity(Player player, boolean isLocalPlayer, boolean isActive) {
        super(player, isActive);
        this.isModelSwitching = false;
        this.selectedModelId = "idle";
        this.isDisabled = false;
        this.capActionObservedRunning = false;
        this.syncIValues = null;
        this.isLocalPlayer = isLocalPlayer;
        if (player instanceof LocalPlayer) {
            markModelInitialized();
        }
    }

    @Override
    public void registerAnimationControllers() {
        getModelAssembly().getAnimationBundle().getPlayerControllerInstaller().accept(this);
    }

    @Override
    public void resetModel() {
        super.resetModel();
        this.syncIValues = null;
    }

    @Override
    public void reset() {
        super.reset();
        this.isModelSwitching = false;
        this.selectedModelId = "idle";
        this.isDisabled = false;
        this.capActionObservedRunning = false;
    }

    @Override
    public boolean shouldSkipAnimation(HostActionEvent<?> event) {
        // World / first-person-arm suppression only. In the classic HUD and in previews the doll owns
        // the pose, and skipping evaluation there freezes it instead of animating it.
        return (event.isFirstPerson() && !RenderContext.isOldHud() && !RenderContext.isAnyPreview())
                || (!this.isLocalPlayer && OculusCompat.isPBRActive());
    }

    @Override
    public boolean supportsAsync() {
        return false;
    }

    @Override
    @Nullable
    public RoamingStruct getServerVarContainer() {
        return null;
    }

    public boolean isLocalPlayerModel() {
        return this.isLocalPlayer;
    }

    @Override
    public void onModelLoaded(ModelAssembly context) {
        super.onModelLoaded(context);
        this.syncIValues = context.getExpressionCache().getEvents().get(MolangEventDispatcher.SYNC);
    }

    public void requestModelSwitch(String str) {
        String animationName = resolvePlayableAnimation(str);
        if (animationName != null) {
            AnimationRouletteDebugLog.info("client playback request={} resolved={} fallback={}",
                    str, animationName, !animationName.equals(str));
            this.selectedModelId = animationName;
            this.isModelSwitching = true;
            this.isDisabled = true;
            this.capActionObservedRunning = false;
            return;
        }
        // 诊断：轮盘发来的动画 key 在当前模型的 mainAnimations 中不存在时，
        // 播放链会静默放弃（这正是"部分模型点了轮盘没有动作"的直接原因）。
        // 运行层降级必须可观测：未命中改为 debug 级无条件留痕（默认不刷屏，需要时开 debug 即可看到），
        // 原 debug 开关（animationRouletteDebugLog）下的 warn 继续保留，便于确认根因
        // （例如 legacy extra_animation_names 合成的 "extraN" 与真实动画名不一致，
        // 或 ysm.json 引用了不存在的 extraN）。
        if (str != null && !str.isBlank()) {
            YesSteveModel.LOGGER.debug("[SM-ANIM] roulette key '{}' resolved to no clip in model '{}'",
                    str, getModelId());
            if (AnimationRouletteDebugLog.enabled() && !"idle".equals(str)) {
                try {
                    YesSteveModel.LOGGER.warn(
                            "[SM] 轮盘动画 '{}' 在当前模型的动画列表中不存在，已忽略播放；该模型可用动画: {}",
                            str, getModelAssembly().getAnimationBundle().getMainAnimations().keySet());
                } catch (Exception ignored) {
                }
            }
        }
        this.isModelSwitching = false;
        this.capActionObservedRunning = false;
    }

    private @Nullable String resolvePlayableAnimation(String animationName) {
        if (animationName == null || animationName.isBlank()) {
            return null;
        }
        if (getAnimation(animationName) != null) {
            return animationName;
        }
        ModelProperties properties = getModelAssembly().getModelData().getModelProperties();
        String resolved = resolveExtraAnimationValue(properties.getExtraAnimation(), animationName);
        if (resolved != null) {
            return resolved;
        }
        for (OrderedStringMap<String, String> group : properties.getExtraAnimationClassify().values()) {
            resolved = resolveExtraAnimationValue(group, animationName);
            if (resolved != null) {
                return resolved;
            }
        }
        return null;
    }

    private @Nullable String resolveExtraAnimationValue(OrderedStringMap<String, String> animations, String key) {
        if (animations == null || key == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : animations.entrySet()) {
            if (key.equals(entry.getKey())) {
                String value = entry.getValue();
                return value != null && getAnimation(value) != null ? value : null;
            }
        }
        return null;
    }

    public void enableModel() {
        this.isDisabled = false;
    }

    public boolean isModelSwitching() {
        return this.isModelSwitching;
    }

    public boolean isDisabledState() {
        return this.isDisabled;
    }

    public String getSelectedModelId() {
        return this.selectedModelId;
    }

    public void clearModelSwitch() {
        this.isModelSwitching = false;
        this.capActionObservedRunning = false;
    }

    @Override
    public void setAnimationState(String name, HostPlayState.State state) {
        super.setAnimationState(name, state);
        if (this.isModelSwitching && !this.isDisabled
                && state != HostPlayState.State.IDLE
                && getCapControllerKey().equals(name)) {
            this.capActionObservedRunning = true;
        }
    }

    public static boolean shouldStopCompletedModelSwitch(
            boolean isLocalPlayer,
            boolean isModelSwitching,
            boolean isDisabled,
            boolean capActionObservedRunning,
            HostPlayState.State capState) {
        return isLocalPlayer
                && isModelSwitching
                && !isDisabled
                && capActionObservedRunning
                && capState == HostPlayState.State.IDLE;
    }

    @Override
    public void setupAnim(float seekTime, boolean isFirstPerson) {
        super.setupAnim(seekTime, isFirstPerson);
        getEvaluationContext().setRoamingProperties(getServerVarContainer());
    }

    @Override
    public void afterSetupAnim(float seekTime, boolean isFirstPerson) {
        super.afterSetupAnim(seekTime, isFirstPerson);
        if (shouldStopCompletedModelSwitch(
                this.isLocalPlayer,
                isModelSwitching(),
                isDisabledState(),
                this.capActionObservedRunning,
                getAnimationState(getCapControllerKey()))) {
            CloudPlayerMotionSync.stop(this);
        }
    }

    private String getCapControllerKey() {
        return UnifiedPlayerActionController.CAP_CONTROLLER_KEY;
    }

    public void executeAnimationExpression(FloatArrayList floatArrayList) {
        if (this.syncIValues != null) {
            executeExpression(MolangEventDispatcher.createExpression(this.syncIValues, floatArrayList), true, false, null);
        }
    }
}
