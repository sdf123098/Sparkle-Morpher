package com.micaftic.morpher.client.action;

import com.micaftic.morpher.client.action.binding.ModelBindingCompiler;
import com.micaftic.morpher.client.animation.AnimationManager;
import com.micaftic.morpher.client.animation.ControllerActionResolver;
import com.micaftic.morpher.client.animation.IAnimationPredicate;
import com.micaftic.morpher.client.animation.PlayerActionState;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostControllerSlot;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.entity.CustomPlayerEntity;
import com.micaftic.morpher.client.entity.IPreviewAnimatable;
import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.client.model.PlayerModelBundle;
import com.micaftic.morpher.core.compat.create.CreateCompat;
import com.micaftic.morpher.core.compat.gun.swarfare.SWarfareCompat;
import com.micaftic.morpher.core.compat.gun.tacz.TacCompat;
import com.micaftic.morpher.core.compat.parcool.ParcoolCompat;
import com.micaftic.morpher.core.compat.slashblade.SlashBladeCompat;
import com.micaftic.morpher.core.config.ConfigPolicies;
import dev.spm.core.api.action.ActionChannel;
import dev.spm.core.api.action.ActionFormatKind;
import dev.spm.core.api.action.ActionPerspective;
import dev.spm.core.scene.CodedLoopMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * Mode-aware main locomotion/body-pose predicate installed on {@code player.main}.
 *
 * <ul>
 *   <li>{@link ActionEngineMode#LEGACY}: delegates directly to {@link AnimationManager}.</li>
 *   <li>{@link ActionEngineMode#NEW}: evaluates {@link ActionStateMachine} directly without ever
 *       invoking {@link AnimationManager}.</li>
 *   <li>{@link ActionEngineMode#SHADOW}: runs both, records any clip difference to
 *       {@link ActionShadowRecorder}, and returns the LEGACY decision.</li>
 * </ul>
 */
public final class ActionMainChannelPredicate implements IAnimationPredicate<CustomPlayerEntity> {

    private final AnimationManager legacyFallback = new AnimationManager();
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
        Player player = event.getAnimatable().getEntity();
        if (player == null || event.getAnimatable() instanceof IPreviewAnimatable) {
            return HostPlayState.Decision.STOP;
        }
        ModelAssembly modelAssembly = event.getAnimatable().getModelAssembly();
        PlayerModelBundle bundle = modelAssembly == null ? null : modelAssembly.getAnimationBundle();
        if (bundle == null) {
            return HostPlayState.Decision.STOP;
        }
        if (ParcoolCompat.isPlayerParcooling(player)) {
            return HostPlayState.Decision.STOP;
        }
        Entity vehicle = player.getVehicle();
        if (vehicle != null && vehicle.isAlive()) {
            return HostPlayState.Decision.STOP;
        }
        if (CreateCompat.isPlayerOnCreateContraption(player)) {
            return IAnimationPredicate.predicate(event, "parcool:ride_zipline");
        }

        ActionStateMachine machine = stateMachineFor(bundle);
        HostControllerSlot<?> slot = event.getController();
        if (slot != null && slot.isFinished()) {
            machine.markChannelFinished(ActionPerspective.THIRD_PERSON, ActionChannel.BODY_POSE);
            machine.markChannelFinished(ActionPerspective.THIRD_PERSON, ActionChannel.LOCOMOTION);
        }

        ActionContext ctx = ActionContextFactory.fromEvent(event, bundle.getSourceFormat());
        // Keep per-frame ControllerActionResolver cache populated for Molang ctrl.* consumers.
        event.getAnimatable().getPositionTracker().setCachedControllerState(ctx.locomotionState().animationName());

        ActionSelection selection = selectMainChannelAction(machine, ctx);
        if (selection == null) {
            return HostPlayState.Decision.STOP;
        }

        String clipName = resolveClipNameForMainSlot(selection, ctx);
        if (clipName == null || clipName.isEmpty()) {
            return HostPlayState.Decision.STOP;
        }

        CodedLoopMode loopMode = resolveMainLoopMode(selection, ctx.locomotionState());
        if (slot != null) {
            slot.setWeight(selection.weight());
            slot.setLockedUntilFinished(selection.lockedUntilFinished());
        }

        HostPlayState.Decision slashBladePlayState = SlashBladeCompat.handleSlashBladeAnim(player, event, clipName, loopMode);
        if (slashBladePlayState != null) {
            return slashBladePlayState;
        }
        HostPlayState.Decision taczPlayState = TacCompat.handleTaczAnimState(player, event, clipName, loopMode);
        if (taczPlayState == null) {
            taczPlayState = SWarfareCompat.handleTaczAnim(player, event, clipName, loopMode);
        }
        return Objects.requireNonNullElseGet(taczPlayState, () -> IAnimationPredicate.playAnimationWithLoop(event, clipName, loopMode));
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
            ActionSelection selection = selectMainChannelAction(machine, ctx);
            String newClip = selection == null ? null : resolveClipNameForMainSlot(selection, ctx);
            ActionChannel channel = selection != null ? selection.channel() : ActionChannel.LOCOMOTION;
            String modelId = event.getAnimatable().getModelId();
            ActionShadowRecorder.global().recordIfDifferent(
                    modelId,
                    channel,
                    selection == null ? null : selection.actionId(),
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

    private static @Nullable ActionSelection selectMainChannelAction(ActionStateMachine machine, ActionContext ctx) {
        List<ActionSelection> selections = machine.evaluatePerspective(ctx, ActionPerspective.THIRD_PERSON);
        ActionSelection bodyPose = null;
        ActionSelection locomotion = null;
        for (ActionSelection s : selections) {
            if (s.channel() == ActionChannel.BODY_POSE) {
                bodyPose = s;
            } else if (s.channel() == ActionChannel.LOCOMOTION) {
                locomotion = s;
            }
        }
        return bodyPose != null ? bodyPose : locomotion;
    }

    private static @Nullable String resolveClipNameForMainSlot(ActionSelection selection, ActionContext ctx) {
        if (selection.hasClip() && selection.clipName() != null) {
            return selection.clipName();
        }
        // Preserve historical YSM controller behavior when a state has a vanilla fallback name
        // but no clip in the inventory (allows JSON controllers / aliases to still match the name).
        PlayerActionState state = ctx.locomotionState();
        if (state != null && !state.isEmpty() && state != PlayerActionState.RIDE) {
            return state.animationName();
        }
        return null;
    }

    private static CodedLoopMode resolveMainLoopMode(ActionSelection selection, PlayerActionState state) {
        if (state == PlayerActionState.DEATH || state == PlayerActionState.ATTACKED) {
            return CodedLoopMode.PLAY_ONCE;
        }
        CodedLoopMode coreMode = selection.toCodedLoopMode();
        return coreMode == CodedLoopMode.CLIP_DEFAULT ? CodedLoopMode.LOOP : coreMode;
    }
}
