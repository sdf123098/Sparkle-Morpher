package com.micaftic.morpher.client.action;

import com.micaftic.morpher.client.action.binding.ModelBindingCompiler;
import com.micaftic.morpher.client.animation.ControllerActionResolver;
import com.micaftic.morpher.client.animation.PlayerActionSnapshot;
import com.micaftic.morpher.client.animation.PlayerActionState;
import com.micaftic.morpher.client.animation.RidingAnimationPlan;
import com.micaftic.morpher.client.animation.controller.FirstPersonArmAnimationController;
import com.micaftic.morpher.client.animation.controller.PlayerAnimationController;
import com.micaftic.morpher.client.core.HostActionEvent;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.core.HostControllerSlot;
import com.micaftic.morpher.client.core.HostPlayState;
import com.micaftic.morpher.client.model.BuiltinBbmodelActionPreset;
import com.micaftic.morpher.client.model.BuiltinDefaultActionPreset;
import com.micaftic.morpher.client.model.ModelSourceFormat;
import com.micaftic.morpher.client.model.SemanticSkeleton;
import com.micaftic.morpher.client.model.core.CoreEulerCompat;
import com.micaftic.morpher.core.api.item.WeaponKind;
import com.micaftic.morpher.core.config.ConfigPolicies;
import dev.spm.core.api.action.ActionCatalog;
import dev.spm.core.api.action.ActionChannel;
import dev.spm.core.api.action.ActionFormatKind;
import dev.spm.core.api.action.ActionId;
import dev.spm.core.api.action.ActionPerspective;
import dev.spm.core.api.action.ActionResolutionSource;
import dev.spm.core.api.skeleton.BoneNode;
import dev.spm.core.api.skeleton.BoneSemantic;
import dev.spm.core.api.skeleton.SkeletonBinding;
import dev.spm.core.scene.EulerConventions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 2.4.0 Gate 1: Semantic action selection matrix test.
 *
 * <p>Asserts deterministic {@link ActionId} sequences for fixed model + snapshot inputs across
 * YSM, BBMODEL, and FIGURA formats without depending on legacy predicates.</p>
 */
class ActionSelectionMatrixTest {

    @AfterEach
    void restoreConfigOverride() {
        ConfigPolicies.clearActionEngineModeOverride();
    }

    @Test
    void defaultActionEngineModeIsNewAndOverrideIsDeterministic() {
        ConfigPolicies.clearActionEngineModeOverride();
        assertEquals(ActionEngineMode.NEW, ConfigPolicies.actionEngineMode());

        ConfigPolicies.setActionEngineModeOverride(ActionEngineMode.LEGACY);
        assertEquals(ActionEngineMode.LEGACY, ConfigPolicies.actionEngineMode());

        ConfigPolicies.setActionEngineModeOverride(ActionEngineMode.SHADOW);
        assertEquals(ActionEngineMode.SHADOW, ConfigPolicies.actionEngineMode());

        ConfigPolicies.clearActionEngineModeOverride();
        assertEquals(ActionEngineMode.NEW, ConfigPolicies.actionEngineMode());
    }

    @Test
    void everyPlayerActionStateMapsToRegisteredCatalogActionId() {
        ActionCatalog catalog = ActionCatalog.defaultCatalog();
        assertNull(PlayerActionState.NONE.toActionId());
        assertNull(ControllerActionResolver.toActionId(PlayerActionState.NONE));
        assertNull(ControllerActionResolver.toActionId(null));

        for (PlayerActionState state : PlayerActionState.values()) {
            if (state == PlayerActionState.NONE) {
                continue;
            }
            ActionId id = state.toActionId();
            assertNotNull(id, "Missing ActionId for " + state);
            assertTrue(catalog.contains(id), "ActionCatalog missing " + id);
            assertEquals(id, ControllerActionResolver.toActionId(state));
            assertEquals(state, PlayerActionState.fromActionId(id));
        }
    }

    @Test
    void locomotionAndBodyPoseMatrixAcrossAllFormats() {
        Map<PlayerActionSnapshot, ActionId> matrix = Map.ofEntries(
                Map.entry(PlayerActionSnapshot.builder().onGround(true).build(), ActionId.of("action.idle")),
                Map.entry(PlayerActionSnapshot.builder().onGround(true).moving(true).build(), ActionId.of("action.walk")),
                Map.entry(PlayerActionSnapshot.builder().onGround(true).sprinting(true).moving(true).build(), ActionId.of("action.run")),
                Map.entry(PlayerActionSnapshot.builder().moving(true).verticalSpeed(0.42f).build(), ActionId.of("action.jump")),
                Map.entry(PlayerActionSnapshot.builder().flying(true).build(), ActionId.of("action.fly")),
                Map.entry(PlayerActionSnapshot.builder().elytraFlying(true).build(), ActionId.of("action.elytra_fly")),
                Map.entry(PlayerActionSnapshot.builder().swimming(true).build(), ActionId.of("action.swim")),
                Map.entry(PlayerActionSnapshot.builder().inWater(true).build(), ActionId.of("action.swim_stand")),
                Map.entry(PlayerActionSnapshot.builder().onGround(true).crouching(true).moving(true).build(), ActionId.of("action.sneak")),
                Map.entry(PlayerActionSnapshot.builder().onGround(true).crouching(true).build(), ActionId.of("action.sneaking")),
                Map.entry(PlayerActionSnapshot.builder().swimmingPose(true).moving(true).build(), ActionId.of("action.climb")),
                Map.entry(PlayerActionSnapshot.builder().swimmingPose(true).build(), ActionId.of("action.climbing")),
                Map.entry(PlayerActionSnapshot.builder().onClimbable(true).verticalSpeed(0.5f).build(), ActionId.of("action.ladder_up")),
                Map.entry(PlayerActionSnapshot.builder().onClimbable(true).build(), ActionId.of("action.ladder_stillness")),
                Map.entry(PlayerActionSnapshot.builder().onClimbable(true).verticalSpeed(-0.5f).build(), ActionId.of("action.ladder_down")),
                Map.entry(PlayerActionSnapshot.builder().deadOrDying(true).build(), ActionId.of("action.death")),
                Map.entry(PlayerActionSnapshot.builder().riptide(true).build(), ActionId.of("action.riptide")),
                Map.entry(PlayerActionSnapshot.builder().sleeping(true).build(), ActionId.of("action.sleep")),
                Map.entry(PlayerActionSnapshot.builder().attacked(true).build(), ActionId.of("action.attacked"))
        );

        for (ModelSourceFormat format : List.of(ModelSourceFormat.YSM_NATIVE, ModelSourceFormat.BBMODEL, ModelSourceFormat.FIGURA_BBMODEL)) {
            ModelBindingCompiler.CompiledModelActions compiled = compileFixture(format);
            for (var entry : matrix.entrySet()) {
                ActionStateMachine machine = new ActionStateMachine(
                        compiled.catalog(), compiled.bindingTable(), compiled.engineLibrary(), compiled.format());
                ActionContext ctx = ActionContext.builder()
                        .locomotionSnapshot(entry.getKey())
                        .formatKind(compiled.format())
                        .build();
                ActionFrame frame = machine.evaluate(ctx);
                assertEquals(List.of(entry.getValue()), frame.actionIds(ActionPerspective.THIRD_PERSON),
                        "Format " + format + " mismatch for snapshot " + entry.getKey());
            }
        }
    }

    @Test
    void ridingKindsResolveToDistinctSemanticActionsAndFallbackCleanly() {
        ModelBindingCompiler.CompiledModelActions bb = compileFixture(ModelSourceFormat.BBMODEL);
        Map<RidingAnimationPlan.Kind, ActionId> expected = Map.of(
                RidingAnimationPlan.Kind.SEATED, ActionId.of("action.sit"),
                RidingAnimationPlan.Kind.STRADDLE, ActionId.of("action.ride"),
                RidingAnimationPlan.Kind.PIG, ActionId.of("action.ride_pig"),
                RidingAnimationPlan.Kind.BOAT, ActionId.of("action.boat")
        );
        PlayerActionSnapshot ridingSnap = PlayerActionSnapshot.builder().riding(true).build();
        for (var entry : expected.entrySet()) {
            ActionStateMachine machine = new ActionStateMachine(
                    bb.catalog(), bb.bindingTable(), bb.engineLibrary(), bb.format());
            ActionContext ctx = ActionContext.builder()
                    .locomotionSnapshot(ridingSnap)
                    .ridingKind(entry.getKey())
                    .formatKind(ActionFormatKind.BBMODEL)
                    .build();
            ActionFrame frame = machine.evaluate(ctx);
            assertEquals(List.of(entry.getValue()), frame.actionIds(ActionPerspective.THIRD_PERSON));
            ActionSelection sel = frame.thirdPerson().get(0);
            assertEquals(ActionChannel.BODY_POSE, sel.channel());
            assertEquals("ride", sel.clipName(), "BBMODEL riding fallback chain must resolve to builtin 'ride'");
        }
    }

    @Test
    void actionFramePreservesAscendingActionChannelOrderAcrossAllLayers() {
        ModelBindingCompiler.CompiledModelActions ysm = compileFixture(ModelSourceFormat.YSM_NATIVE);
        ActionStateMachine machine = new ActionStateMachine(
                ysm.catalog(), ysm.bindingTable(), ysm.engineLibrary(), ysm.format());
        ActionContext ctx = ActionContext.builder()
                .locomotionSnapshot(PlayerActionSnapshot.builder().onGround(true).moving(true).build())
                .mainHand(ActionContext.ItemState.ofType("sword"))
                .offHand(ActionContext.ItemState.ofType("shield"))
                .usingItem(true)
                .usedHand(ActionContext.Hand.OFF)
                .swinging(true)
                .swingingHand(ActionContext.Hand.MAIN)
                .requestedEmote(ActionId.of("action.emote_slot:0"))
                .equippedArmor(Set.of(ActionContext.ArmorSlot.HEAD))
                .activeCompatAction(ActionId.of("action.compat.tac"))
                .formatKind(ActionFormatKind.YSM)
                .build();

        ActionFrame frame = machine.evaluate(ctx);
        List<ActionSelection> tp = frame.thirdPerson();
        assertTrue(tp.size() >= 5, "Expected multi-layer frame, got: " + tp);
        for (int i = 1; i < tp.size(); i++) {
            assertTrue(tp.get(i - 1).channel().ordinal() <= tp.get(i).channel().ordinal(),
                    "ActionFrame must be sorted by ActionChannel.ordinal(): " + tp);
        }
        assertEquals(ActionChannel.LOCOMOTION, tp.get(0).channel());
        assertEquals(ActionId.of("action.walk"), tp.get(0).actionId());
        assertTrue(frame.actionIds(ActionPerspective.THIRD_PERSON).contains(ActionId.of("action.item_swing:sword")));
        assertTrue(frame.actionIds(ActionPerspective.THIRD_PERSON).contains(ActionId.of("action.emote_slot:0")));
        assertTrue(frame.actionIds(ActionPerspective.THIRD_PERSON).contains(ActionId.of("action.compat.tac")));
    }

    @Test
    void bbmodelSemanticEmotesResolveWithoutExtraSlotCoupling() {
        ModelBindingCompiler.CompiledModelActions bb = compileFixture(ModelSourceFormat.BBMODEL);
        Map<ActionId, String> expectedEmotes = Map.of(
                ActionId.of("action.wave"), "extra0",
                ActionId.of("action.sit_emote"), "extra1",
                ActionId.of("action.cheer"), "extra2",
                ActionId.of("action.point"), "extra3"
        );
        for (var entry : expectedEmotes.entrySet()) {
            ActionStateMachine machine = new ActionStateMachine(
                    bb.catalog(), bb.bindingTable(), bb.engineLibrary(), bb.format());
            ActionContext ctx = ActionContext.builder()
                    .locomotionSnapshot(PlayerActionSnapshot.builder().onGround(true).build())
                    .requestedEmote(entry.getKey())
                    .formatKind(ActionFormatKind.BBMODEL)
                    .build();
            ActionFrame frame = machine.evaluate(ctx);
            ActionSelection emote = frame.firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.EMOTE)
                    .orElseThrow();
            assertEquals(entry.getKey(), emote.actionId());
            assertEquals(entry.getValue(), emote.clipName());
            assertEquals(ActionResolutionSource.ENGINE_LIBRARY, emote.source());
        }
    }

    @Test
    void interruptPolicyNeverLocksUntilChannelFinishedAndOnlyIfIdleYields() {
        ModelBindingCompiler.CompiledModelActions bb = compileFixture(ModelSourceFormat.BBMODEL);
        ActionStateMachine machine = new ActionStateMachine(
                bb.catalog(), bb.bindingTable(), bb.engineLibrary(), bb.format());

        // Enter action.death (BODY_POSE, InterruptPolicy.NEVER)
        ActionContext deathCtx = ActionContext.builder()
                .locomotionSnapshot(PlayerActionSnapshot.builder().deadOrDying(true).build())
                .formatKind(ActionFormatKind.BBMODEL)
                .build();
        ActionFrame deathFrame = machine.evaluate(deathCtx);
        ActionSelection deathSel = deathFrame.firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.BODY_POSE)
                .orElseThrow();
        assertEquals(ActionId.of("action.death"), deathSel.actionId());
        assertTrue(deathSel.lockedUntilFinished());
        assertTrue(machine.isChannelLocked(ActionPerspective.THIRD_PERSON, ActionChannel.BODY_POSE));

        // Attempt to interrupt BODY_POSE with action.sleep while death is unfinished -> stays locked on death
        ActionContext sleepCtx = ActionContext.builder()
                .locomotionSnapshot(PlayerActionSnapshot.builder().sleeping(true).build())
                .formatKind(ActionFormatKind.BBMODEL)
                .build();
        ActionSelection stillDeath = machine.evaluate(sleepCtx)
                .firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.BODY_POSE)
                .orElseThrow();
        assertEquals(ActionId.of("action.death"), stillDeath.actionId(), "InterruptPolicy.NEVER must hold until finished");

        // Mark finished -> now sleep takes over
        machine.markChannelFinished(ActionPerspective.THIRD_PERSON, ActionChannel.BODY_POSE);
        assertFalse(machine.isChannelLocked(ActionPerspective.THIRD_PERSON, ActionChannel.BODY_POSE));
        ActionSelection nowSleep = machine.evaluate(sleepCtx)
                .firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.BODY_POSE)
                .orElseThrow();
        assertEquals(ActionId.of("action.sleep"), nowSleep.actionId());

        // Emote ONLY_IF_IDLE yields when another emote is still active on EMOTE channel
        ActionContext waveCtx = ActionContext.builder()
                .requestedEmote(ActionId.of("action.wave"))
                .formatKind(ActionFormatKind.BBMODEL)
                .build();
        ActionContext cheerCtx = ActionContext.builder()
                .requestedEmote(ActionId.of("action.cheer"))
                .formatKind(ActionFormatKind.BBMODEL)
                .build();
        assertEquals(ActionId.of("action.wave"),
                machine.evaluate(waveCtx).firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.EMOTE).orElseThrow().actionId());
        assertEquals(ActionId.of("action.wave"),
                machine.evaluate(cheerCtx).firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.EMOTE).orElseThrow().actionId(),
                "ONLY_IF_IDLE emote must not interrupt active unfinished emote");
        machine.markChannelFinished(ActionPerspective.THIRD_PERSON, ActionChannel.EMOTE);
        assertEquals(ActionId.of("action.cheer"),
                machine.evaluate(cheerCtx).firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.EMOTE).orElseThrow().actionId());
    }

    @Test
    void actionTriggerCombinatorsAndScriptRedlineEnforcement() {
        ActionTrigger combined = ActionTrigger.allOf(
                ActionTrigger.molang("q.is_sneaking"),
                ActionTrigger.not(ActionTrigger.anyOf(
                        ActionTrigger.molang("q.is_swimming"),
                        ActionTrigger.script("lua.wave", ActionId.of("action.wave"))
                ))
        );
        ActionContext matchCtx = ActionContext.builder()
                .molangEvaluator(expr -> "q.is_sneaking".equals(expr))
                .scriptEvaluator(sig -> false)
                .build();
        ActionContext blockedCtx = ActionContext.builder()
                .molangEvaluator(expr -> "q.is_sneaking".equals(expr))
                .scriptEvaluator(sig -> "lua.wave".equals(sig))
                .build();
        assertTrue(combined.matches(matchCtx));
        assertFalse(combined.matches(blockedCtx));

        // Redline: ScriptPredicate and ActionStateMachine.registerTrigger reject unregistered ActionId / arbitrary clip names
        assertThrows(IllegalArgumentException.class,
                () -> ActionTrigger.script("lua.arbitrary", ActionId.of("action.not_in_catalog_clip")));

        ModelBindingCompiler.CompiledModelActions figura = compileFixture(ModelSourceFormat.FIGURA_BBMODEL);
        ActionStateMachine machine = new ActionStateMachine(
                figura.catalog(), figura.bindingTable(), figura.engineLibrary(), figura.format());
        assertThrows(IllegalArgumentException.class,
                () -> machine.registerTrigger(ActionTrigger.always(), ActionId.of("action.custom_raw_clip")));

        // Valid ScriptPredicate triggers registered catalog ActionId (action.wave)
        machine.registerTrigger(ActionTrigger.script("lua.wave_key", ActionId.of("action.wave")), ActionId.of("action.wave"));
        ActionContext luaCtx = ActionContext.builder()
                .formatKind(ActionFormatKind.FIGURA)
                .scriptEvaluator("lua.wave_key"::equals)
                .build();
        ActionSelection luaEmote = machine.evaluate(luaCtx)
                .firstForChannel(ActionPerspective.THIRD_PERSON, ActionChannel.EMOTE)
                .orElseThrow();
        assertEquals(ActionId.of("action.wave"), luaEmote.actionId());
        assertEquals("extra0", luaEmote.clipName());
    }

    @Test
    void hostControllerSlotWeightAndLockedUntilFinishedHonorInterruptPolicyNever() {
        AtomicInteger predicateCalls = new AtomicInteger();
        HostControllerSlot<HostAnimatable<net.minecraft.world.entity.LivingEntity>> slot = new HostControllerSlot<>(
                null, "player.main", 2.0f,
                (com.micaftic.morpher.client.animation.IAnimationPredicate<HostAnimatable<net.minecraft.world.entity.LivingEntity>>) e -> {
                    predicateCalls.incrementAndGet();
                    e.getController().setAnimation("death");
                    e.getController().setWeight(0.75f);
                    e.getController().setLockedUntilFinished(true);
                    return HostPlayState.Decision.CONTINUE;
                });

        var event = new HostActionEvent<HostAnimatable<net.minecraft.world.entity.LivingEntity>>(
                null, 0f, 0f, 0, 0f, 0f, false, false, null);
        slot.evaluateCommand(event, false);
        assertEquals(1, predicateCalls.get());
        assertEquals(0.75f, slot.getWeight(), 1e-6f);
        assertTrue(slot.isLockedUntilFinished());
        assertEquals("death", slot.getRequestedAnimation());

        // Simulate core feedback: clip is actively playing and not finished -> locked!
        slot.updateFeedback("death", 0.25, true, false);
        assertFalse(slot.canInterrupt());
        var lockedCmd = slot.evaluateCommand(event, false);
        assertEquals(1, predicateCalls.get(), "Locked slot must not invoke predicate while active clip is unfinished");
        assertEquals("death", lockedCmd.animation());

        // Simulate clip finishing -> lock releases and predicate runs again
        slot.updateFeedback("death", 1.0, false, true);
        assertTrue(slot.canInterrupt());
        assertFalse(slot.isLockedUntilFinished());
        slot.evaluateCommand(event, false);
        assertEquals(2, predicateCalls.get());
    }

    @Test
    void controllerChannelOrdersAndThinShellDelegationsStayConsistent() {
        List<ActionChannel> tpOrder = PlayerAnimationController.deriveChannelOrder(ActionCatalog.defaultCatalog());
        assertFalse(tpOrder.isEmpty());
        for (int i = 1; i < tpOrder.size(); i++) {
            assertTrue(tpOrder.get(i - 1).ordinal() < tpOrder.get(i).ordinal());
        }
        assertFalse(tpOrder.contains(ActionChannel.FIRST_PERSON));

        List<ActionChannel> fpOrder = FirstPersonArmAnimationController.deriveFirstPersonChannelOrder(ActionCatalog.defaultCatalog());
        assertTrue(fpOrder.contains(ActionChannel.FIRST_PERSON));
        for (int i = 1; i < fpOrder.size(); i++) {
            assertTrue(fpOrder.get(i - 1).ordinal() < fpOrder.get(i).ordinal());
        }

        // CoreEulerCompat delegates bit-identically to EulerConventions
        float[] compatDeg = CoreEulerCompat.xyzToHostStorage(30.0f, -45.0f, 15.0f);
        float[] coreDeg = EulerConventions.toHostStorageDegrees(30.0f, -45.0f, 15.0f);
        assertArrayEquals(coreDeg, compatDeg, 0.0f);
        assertTrue(CoreEulerCompat.isNumeric(new Object[]{1.0, 2.0f, 3}));
        assertFalse(CoreEulerCompat.isNumeric(new Object[]{"q.anim_time", 0, 0}));

        // SemanticSkeleton delegates to SkeletonBinding
        SkeletonBinding coreBinding = SkeletonBinding.resolve(List.of(
                new BoneNode("Head", null, 0.0f),
                new BoneNode("Waist", null, 0.0f),
                new BoneNode("rightarm", null, 5.0f),
                new BoneNode("leftarm", null, -5.0f)
        ), null);
        SemanticSkeleton shell = SemanticSkeleton.fromBinding(coreBinding);
        assertEquals("Head", shell.getTarget("HEAD"));
        assertEquals("Waist", shell.getTarget("BODY"), "BODY falls back to WAIST");
        assertTrue(shell.mirrorsPresetBone("RightArm", "rightarm"));
        assertTrue(shell.mirrorsPresetBone("LeftArm", "leftarm"));
        assertEquals("rightarm", shell.getTarget(BoneSemantic.RIGHT_UPPER_ARM));

        // Preset ActionId indexes are populated
        assertFalse(BuiltinBbmodelActionPreset.mainActionsById().isEmpty());
        assertFalse(BuiltinBbmodelActionPreset.armActionsById().isEmpty());
        assertFalse(BuiltinDefaultActionPreset.mainActionsById().isEmpty());
        assertTrue(BuiltinBbmodelActionPreset.mainActionsById().containsKey(ActionId.of("action.wave")));
        assertTrue(BuiltinDefaultActionPreset.mainActionsById().containsKey(ActionId.of("action.emote_slot:0")));
    }

    @Test
    void firstPersonLanceAndWeaponSelectionsResolveByActionId() {
        ModelBindingCompiler.CompiledModelActions bb = compileFixture(ModelSourceFormat.BBMODEL);
        ActionStateMachine machine = new ActionStateMachine(
                bb.catalog(), bb.bindingTable(), bb.engineLibrary(), bb.format());

        ActionContext bowUse = ActionContext.builder()
                .mainHand(ActionContext.ItemState.ofWeapon(WeaponKind.NONE, "bow", "bow", "bow"))
                .usingItem(true)
                .usedHand(ActionContext.Hand.MAIN)
                .formatKind(ActionFormatKind.BBMODEL)
                .build();
        ActionFrame bowFrame = machine.evaluate(bowUse);
        assertEquals(List.of(ActionId.of("action.item_use:bow")), bowFrame.actionIds(ActionPerspective.FIRST_PERSON));
        assertEquals("use_mainhand:bow", bowFrame.firstPerson().get(0).clipName());

        ActionContext lanceCharge = ActionContext.builder()
                .mainHand(ActionContext.ItemState.ofWeapon(WeaponKind.LANCE, "lance", "lance", "spear"))
                .lanceUsing(true)
                .lanceCharging(true)
                .usingItem(true)
                .formatKind(ActionFormatKind.BBMODEL)
                .build();
        ActionFrame lanceFrame = machine.evaluate(lanceCharge);
        assertEquals(List.of(ActionId.of("action.lance_charge")), lanceFrame.actionIds(ActionPerspective.FIRST_PERSON));
        assertEquals("use_mainhand:lance", lanceFrame.firstPerson().get(0).clipName());
    }

    private static ModelBindingCompiler.CompiledModelActions compileFixture(ModelSourceFormat format) {
        if (format == ModelSourceFormat.YSM_NATIVE) {
            return ModelBindingCompiler.compile(
                    "fixture:ysm",
                    format,
                    BuiltinDefaultActionPreset.mainAnimations().keySet(),
                    BuiltinDefaultActionPreset.armAnimations().keySet());
        }
        return ModelBindingCompiler.compile(
                "fixture:" + format.name().toLowerCase(),
                format,
                List.of(),
                List.of());
    }
}
