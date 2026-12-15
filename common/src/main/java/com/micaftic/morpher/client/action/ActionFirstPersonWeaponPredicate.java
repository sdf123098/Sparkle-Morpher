package com.micaftic.morpher.client.action;

import com.micaftic.morpher.client.action.binding.ModelBindingCompiler;
import com.micaftic.morpher.client.animation.IAnimationPredicate;
import com.micaftic.morpher.client.animation.predicate.FirstPersonWeaponAnimationPredicate;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.IPreviewAnimatable;
import com.micaftic.morpher.client.entity.SpmPlayerEntity;
import com.micaftic.morpher.client.input.InputStateKey;
import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.client.model.PlayerModelBundle;
import com.micaftic.morpher.core.compat.gun.tacz.TacCompat;
import com.micaftic.morpher.core.config.ConfigPolicies;
import dev.spm.core.api.action.ActionChannel;
import dev.spm.core.api.action.ActionFormatKind;
import dev.spm.core.api.action.ActionPerspective;
import dev.spm.core.scene.CodedLoopMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Mode-aware first-person weapon predicate installed on {@code fp.arm.weapon}.
 */
public final class ActionFirstPersonWeaponPredicate implements IAnimationPredicate<SpmPlayerEntity> {

    private static final int USE_START_MARKER = 203;
    private static final int SWING_START_MARKER = 202;

    private final FirstPersonWeaponAnimationPredicate legacyFallback = new FirstPersonWeaponAnimationPredicate();
    private @Nullable PlayerModelBundle cachedBundle;
    private @Nullable ActionStateMachine stateMachine;

    @Override
    public HostPlayState.Decision predicate(HostActionEvent<SpmPlayerEntity> event) {
        ActionEngineMode mode = ConfigPolicies.actionEngineMode();
        if (mode == ActionEngineMode.LEGACY) {
            return this.legacyFallback.predicate(event);
        }
        if (mode == ActionEngineMode.SHADOW) {
            return evaluateShadow(event);
        }
        return evaluateNew(event);
    }

    private HostPlayState.Decision evaluateNew(HostActionEvent<SpmPlayerEntity> event) {
        SpmPlayerEntity animatable = event.getAnimatable();
        LocalPlayer player = animatable.getEntity();
        if (player == null || animatable instanceof IPreviewAnimatable) {
            return HostPlayState.Decision.STOP;
        }
        if (TacCompat.ownsFirstPersonViewmodel(player)) {
            return HostPlayState.Decision.STOP;
        }
        ModelAssembly assembly = animatable.getModelAssembly();
        PlayerModelBundle bundle = assembly == null ? null : assembly.getAnimationBundle();
        if (bundle == null) {
            return HostPlayState.Decision.STOP;
        }
        ActionStateMachine machine = stateMachineFor(bundle);
        ActionContext ctx = ActionContextFactory.fromEvent(event, bundle.getSourceFormat());
        List<ActionSelection> selections = machine.evaluatePerspective(ctx, ActionPerspective.FIRST_PERSON);
        if (selections.isEmpty()) {
            return HostPlayState.Decision.STOP;
        }
        ActionSelection selected = selections.get(selections.size() - 1);
        if (selected.channel() == ActionChannel.ITEM_SWING) {
            boolean swingStart = InputStateKey.getSwingTicks(player, event.getPartialTick()) < 1.0f
                    && animatable.getPositionTracker().markProcessed(SWING_START_MARKER);
            if (swingStart && selected.hasClip() && hasAnimation(animatable, selected.clipName())) {
                event.getController().stopTransition();
                return IAnimationPredicate.playAnimationWithLoop(event, selected.clipName(), CodedLoopMode.PLAY_ONCE);
            }
            return HostPlayState.Decision.CONTINUE;
        }
        if (selected.channel() == ActionChannel.ITEM_USE) {
            InteractionHand usedHand = InputStateKey.getUsedItemHand(player);
            if (InputStateKey.isUsingItem(player, usedHand) && InputStateKey.getTicksUsingItem(player) == 1
                    && animatable.getPositionTracker().markProcessed(USE_START_MARKER)) {
                event.getController().stopTransition();
            }
        }
        if (selected.hasClip() && hasAnimation(animatable, selected.clipName())) {
            return IAnimationPredicate.playContinuousAnimation(event, selected.clipName());
        }
        return HostPlayState.Decision.STOP;
    }

    private HostPlayState.Decision evaluateShadow(HostActionEvent<SpmPlayerEntity> event) {
        HostPlayState.Decision legacyDecision = this.legacyFallback.predicate(event);
        String legacyClip = legacyDecision == HostPlayState.Decision.STOP || event.getController() == null
                ? null
                : event.getController().getRequestedAnimation();

        ModelAssembly assembly = event.getAnimatable().getModelAssembly();
        PlayerModelBundle bundle = assembly == null ? null : assembly.getAnimationBundle();
        if (bundle != null && event.getAnimatable().getEntity() != null
                && !(event.getAnimatable() instanceof IPreviewAnimatable)) {
            ActionStateMachine machine = stateMachineFor(bundle);
            ActionContext ctx = ActionContextFactory.fromEvent(event, bundle.getSourceFormat());
            List<ActionSelection> selections = machine.evaluatePerspective(ctx, ActionPerspective.FIRST_PERSON);
            ActionSelection selected = selections.isEmpty() ? null : selections.get(selections.size() - 1);
            String newClip = selected != null && selected.hasClip() ? selected.clipName() : null;
            ActionShadowRecorder.global().recordIfDifferent(
                    event.getAnimatable().getModelId(),
                    ActionChannel.FIRST_PERSON,
                    selected != null ? selected.actionId() : null,
                    legacyClip,
                    newClip);
        }
        return legacyDecision;
    }

    private ActionStateMachine stateMachineFor(PlayerModelBundle bundle) {
        if (this.cachedBundle != bundle || this.stateMachine == null) {
            ActionFormatKind format = ModelBindingCompiler.toActionFormatKind(bundle.getSourceFormat());
            this.stateMachine = new ActionStateMachine(
                    bundle.getActionCatalog(),
                    bundle.getActionBindingTable(),
                    ModelBindingCompiler.defaultEngineLibraryFor(format),
                    format);
            this.cachedBundle = bundle;
        }
        return this.stateMachine;
    }

    private static boolean hasAnimation(SpmPlayerEntity entity, @Nullable String animationName) {
        if (animationName == null || animationName.isEmpty()) {
            return false;
        }
        var animation = entity.getAnimation(animationName);
        return animation != null && !animation.isEmpty();
    }
}
