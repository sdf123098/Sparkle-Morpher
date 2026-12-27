package com.micaftic.morpher.client.action;

import com.micaftic.morpher.client.action.binding.ModelBindingCompiler;
import com.micaftic.morpher.client.animation.IAnimationPredicate;
import com.micaftic.morpher.client.animation.predicate.ImportedWeaponAnimationPredicate;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.entity.IPreviewAnimatable;
import com.micaftic.morpher.client.input.InputStateKey;
import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.client.model.PlayerModelBundle;
import com.micaftic.morpher.core.config.ConfigPolicies;
import dev.spm.core.api.action.ActionChannel;
import dev.spm.core.api.action.ActionFormatKind;
import dev.spm.core.api.action.ActionPerspective;
import dev.spm.core.scene.CodedLoopMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Mode-aware third-person imported weapon predicate installed on {@code imported.weapon}.
 *
 * <p>Delegates to {@link ImportedWeaponAnimationPredicate} in {@code LEGACY} mode, drives selection
 * from {@link ActionStateMachine} in {@code NEW} mode, and compares both in {@code SHADOW} mode.</p>
 */
public final class ActionImportedWeaponPredicate implements IAnimationPredicate<CustomPlayerEntity> {

    private static final int SWING_START_MARKER = 211;
    private static final int USE_START_MARKER = 212;

    private final ImportedWeaponAnimationPredicate legacyFallback = new ImportedWeaponAnimationPredicate();
    private @Nullable PlayerModelBundle cachedBundle;
    private @Nullable ActionStateMachine stateMachine;

    @Override
    public HostPlayState.Decision predicate(HostActionEvent<CustomPlayerEntity> event) {
        ActionEngineMode mode = ConfigPolicies.actionEngineMode();
        if (mode == ActionEngineMode.LEGACY) {
            return this.legacyFallback.predicate(event);
        }
        if (mode == ActionEngineMode.SHADOW) {
            return evaluateShadow(event);
        }
        return evaluateNew(event);
    }

    private HostPlayState.Decision evaluateNew(HostActionEvent<CustomPlayerEntity> event) {
        CustomPlayerEntity animatable = event.getAnimatable();
        Player player = animatable.getEntity();
        if (player == null || animatable instanceof IPreviewAnimatable) {
            return HostPlayState.Decision.STOP;
        }
        ModelAssembly assembly = animatable.getModelAssembly();
        PlayerModelBundle bundle = assembly == null ? null : assembly.getAnimationBundle();
        if (bundle == null) {
            return HostPlayState.Decision.STOP;
        }
        ActionStateMachine machine = stateMachineFor(bundle);
        ActionContext ctx = ActionContextFactory.fromEvent(event, bundle.getSourceFormat());
        List<ActionSelection> selections = machine.evaluatePerspective(ctx, ActionPerspective.THIRD_PERSON);

        // Priority: ITEM_SWING > ITEM_USE > ITEM_HOLD (matching layer order)
        ActionSelection swing = findFirst(selections, ActionChannel.ITEM_SWING);
        if (swing != null && !player.isSleeping() && InputStateKey.isAnyHandSwinging(player)) {
            boolean swingStart = InputStateKey.getSwingTicks(player, event.getPartialTick()) < 1.0f
                    && animatable.getPositionTracker().markProcessed(SWING_START_MARKER);
            if (swingStart && swing.hasClip() && hasAnimation(animatable, swing.clipName())) {
                event.getController().stopTransition();
                return IAnimationPredicate.playAnimationWithLoop(event, swing.clipName(), CodedLoopMode.PLAY_ONCE);
            }
            return HostPlayState.Decision.CONTINUE;
        }

        ActionSelection use = findFirst(selections, ActionChannel.ITEM_USE);
        if (use != null && !player.isSleeping()) {
            InteractionHand usedHand = InputStateKey.getUsedItemHand(player);
            if (InputStateKey.isUsingItem(player, usedHand)) {
                if (InputStateKey.getTicksUsingItem(player) == 1
                        && animatable.getPositionTracker().markProcessed(USE_START_MARKER)) {
                    event.getController().stopTransition();
                }
                if (use.hasClip() && hasAnimation(animatable, use.clipName())) {
                    return IAnimationPredicate.playContinuousAnimation(event, use.clipName());
                }
            }
        }

        ActionSelection hold = findFirst(selections, ActionChannel.ITEM_HOLD);
        if (hold != null && hold.hasClip() && hasAnimation(animatable, hold.clipName())) {
            return IAnimationPredicate.playContinuousAnimation(event, hold.clipName());
        }
        return HostPlayState.Decision.STOP;
    }

    private HostPlayState.Decision evaluateShadow(HostActionEvent<CustomPlayerEntity> event) {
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
            List<ActionSelection> selections = machine.evaluatePerspective(ctx, ActionPerspective.THIRD_PERSON);
            ActionSelection top = findHighestItemSelection(selections);
            String newClip = top != null && top.hasClip() ? top.clipName() : null;
            ActionShadowRecorder.global().recordIfDifferent(
                    event.getAnimatable().getModelId(),
                    top != null ? top.channel() : ActionChannel.ITEM_HOLD,
                    top != null ? top.actionId() : null,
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

    private static @Nullable ActionSelection findFirst(List<ActionSelection> list, ActionChannel channel) {
        for (ActionSelection s : list) {
            if (s.channel() == channel) {
                return s;
            }
        }
        return null;
    }

    private static @Nullable ActionSelection findHighestItemSelection(List<ActionSelection> list) {
        ActionSelection swing = findFirst(list, ActionChannel.ITEM_SWING);
        if (swing != null) return swing;
        ActionSelection use = findFirst(list, ActionChannel.ITEM_USE);
        if (use != null) return use;
        return findFirst(list, ActionChannel.ITEM_HOLD);
    }

    private static boolean hasAnimation(CustomPlayerEntity entity, @Nullable String animationName) {
        if (animationName == null || animationName.isEmpty()) {
            return false;
        }
        ClipSpec animation = entity.getAnimation(animationName);
        return animation != null && !animation.isEmpty();
    }
}
