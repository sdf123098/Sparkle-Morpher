package com.micaftic.morpher.client.animation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 1.2.4（§14.3 验收）：{@link ControllerActionResolver#resolveState(PlayerActionSnapshot)}
 * 状态映射表 —— run/walk、ladder、swim、fly、jump、sneak、ride、idle 全覆盖，
 * 并锁定双轨收敛后的判定语义（ladder 死区、run 需 moving、RIDE 最高优先）。
 */
class PlayerActionSnapshotResolutionTest {

    @Test
    void airborneEmptySnapshotResolvesToJump() {
        // 全 false 快照 = 不在地面也不在水里（空中）→ JUMP（历史语义）
        assertState(PlayerActionState.JUMP, PlayerActionSnapshot.builder().build());
    }

    @Test
    void onGroundQuietSnapshotResolvesToIdle() {
        assertState(PlayerActionState.IDLE, PlayerActionSnapshot.builder().onGround(true).build());
    }

    @Test
    void ridingSuppressesAllOtherActions() {
        assertState(PlayerActionState.RIDE, PlayerActionSnapshot.builder()
                .riding(true).onGround(true).sprinting(true).moving(true).groundSpeed(4.5f).build());
        assertState(PlayerActionState.RIDE, PlayerActionSnapshot.builder()
                .riding(true).deadOrDying(true).build());
    }

    @Test
    void deathIsHighestPriorityState() {
        assertState(PlayerActionState.DEATH, PlayerActionSnapshot.builder().deadOrDying(true).build());
        assertState(PlayerActionState.DEATH, PlayerActionSnapshot.builder()
                .deadOrDying(true).swimming(true).flying(true).build());
    }

    @Test
    void resolvesRiptideSleepSwim() {
        assertState(PlayerActionState.RIPTIDE, PlayerActionSnapshot.builder().riptide(true).build());
        assertState(PlayerActionState.SLEEP, PlayerActionSnapshot.builder().sleeping(true).build());
        assertState(PlayerActionState.SWIM, PlayerActionSnapshot.builder().swimming(true).build());
    }

    @Test
    void resolvesClimbVsClimbing() {
        assertState(PlayerActionState.CLIMB, PlayerActionSnapshot.builder()
                .swimmingPose(true).moving(true).build());
        assertState(PlayerActionState.CLIMBING, PlayerActionSnapshot.builder()
                .swimmingPose(true).build());
        // swimming 状态优先于 swimmingPose
        assertState(PlayerActionState.SWIM, PlayerActionSnapshot.builder()
                .swimming(true).swimmingPose(true).moving(true).build());
    }

    @Test
    void resolvesLadderUpStillnessDownWithDeadZone() {
        assertState(PlayerActionState.LADDER_UP, PlayerActionSnapshot.builder()
                .onClimbable(true).verticalSpeed(0.5f).build());
        assertState(PlayerActionState.LADDER_DOWN, PlayerActionSnapshot.builder()
                .onClimbable(true).verticalSpeed(-0.5f).build());
        assertState(PlayerActionState.LADDER_STILLNESS, PlayerActionSnapshot.builder()
                .onClimbable(true).verticalSpeed(0.0f).build());
        // 收敛修复：±0.01 死区内的微小抖动视为静止
        assertState(PlayerActionState.LADDER_STILLNESS, PlayerActionSnapshot.builder()
                .onClimbable(true).verticalSpeed(0.005f).build());
        assertState(PlayerActionState.LADDER_STILLNESS, PlayerActionSnapshot.builder()
                .onClimbable(true).verticalSpeed(-0.005f).build());
    }

    @Test
    void resolvesFlyVsElytraFly() {
        assertState(PlayerActionState.ELYTRA_FLY, PlayerActionSnapshot.builder().elytraFlying(true).build());
        assertState(PlayerActionState.FLY, PlayerActionSnapshot.builder().flying(true).build());
        // 鞘翅飞行优先于普通飞行
        assertState(PlayerActionState.ELYTRA_FLY, PlayerActionSnapshot.builder()
                .elytraFlying(true).flying(true).build());
    }

    @Test
    void resolvesSwimStandInWaterAirborne() {
        assertState(PlayerActionState.SWIM_STAND, PlayerActionSnapshot.builder()
                .inWater(true).build());
        // 水中且浮空（onGround=false）→ swim_stand
        assertState(PlayerActionState.SWIM_STAND, PlayerActionSnapshot.builder()
                .inWater(true).moving(true).build());
        // 落地水中 → 落到 walk/idle 分支
        assertState(PlayerActionState.WALK, PlayerActionSnapshot.builder()
                .inWater(true).onGround(true).moving(true).build());
    }

    @Test
    void resolvesAttackedBeforeJump() {
        assertState(PlayerActionState.ATTACKED, PlayerActionSnapshot.builder().attacked(true).build());
        // 受击优先于跳跃（与历史注册顺序一致：attacked 在 jump 之前注册）
        assertState(PlayerActionState.ATTACKED, PlayerActionSnapshot.builder()
                .attacked(true).moving(true).build());
    }

    @Test
    void resolvesJumpAirborneOnlyWhenLeavingTheGround() {
        // A real take-off climbs.
        assertState(PlayerActionState.JUMP, PlayerActionSnapshot.builder()
                .moving(true).verticalSpeed(0.42f).build());
        assertState(PlayerActionState.JUMP, PlayerActionSnapshot.builder()
                .sprinting(true).moving(true).verticalSpeed(0.42f).build());
        // A real fall drops clearly below the leak threshold.
        assertState(PlayerActionState.JUMP, PlayerActionSnapshot.builder()
                .moving(true).verticalSpeed(-1.2f).build());
        // Walking with one leaked onGround=false frame (slab, slope, server re-prediction) used to
        // play the whole jump clip and set v.anim_jump. It must stay WALK — never JUMP, and never
        // IDLE, because authored idle controllers re-roll and then lock a 10-16 s idle clip.
        assertState(PlayerActionState.WALK, PlayerActionSnapshot.builder()
                .moving(true).verticalSpeed(0.0f).build());
        assertState(PlayerActionState.WALK, PlayerActionSnapshot.builder()
                .moving(true).verticalSpeed(0.10f).build());
        assertState(PlayerActionState.RUN, PlayerActionSnapshot.builder()
                .sprinting(true).moving(true).groundSpeed(4.5f).verticalSpeed(-0.3f).build());
        assertState(PlayerActionState.RUN, PlayerActionSnapshot.builder()
                .sprinting(true).moving(true).groundSpeed(4.5f).verticalSpeed(0.10f).build());
        // The leaked frame must also keep the crouch/sprint gait, not degrade to WALK or IDLE.
        assertState(PlayerActionState.SNEAK, PlayerActionSnapshot.builder()
                .crouching(true).moving(true).verticalSpeed(-0.1f).build());
        assertState(PlayerActionState.RUN, PlayerActionSnapshot.builder()
                .sprinting(true).moving(true).groundSpeed(4.5f).verticalSpeed(0.0f).build());
        // Falling straight down without horizontal input is still a jump state.
        assertState(PlayerActionState.JUMP, PlayerActionSnapshot.builder()
                .verticalSpeed(0.0f).build());
        // Crossing the apex of a real running/walking jump (verticalSpeed passes through [-0.5, +0.15]
        // while still airborne) must stay JUMP once airborneJumpLatched is set, never flickering to RUN/WALK.
        assertState(PlayerActionState.JUMP, PlayerActionSnapshot.builder()
                .sprinting(true).moving(true).verticalSpeed(0.0f).airborneJumpLatched(true).build());
        assertState(PlayerActionState.JUMP, PlayerActionSnapshot.builder()
                .sprinting(true).moving(true).verticalSpeed(-0.25f).airborneJumpLatched(true).build());
        assertState(PlayerActionState.JUMP, PlayerActionSnapshot.builder()
                .moving(true).verticalSpeed(0.05f).airborneJumpLatched(true).build());
        // Landing immediately clears jump priority even if a stale snapshot passed airborneJumpLatched=true.
        assertState(PlayerActionState.RUN, PlayerActionSnapshot.builder()
                .onGround(true).sprinting(true).moving(true).groundSpeed(4.5f).verticalSpeed(0.0f).airborneJumpLatched(true).build());
    }

    @Test
    void resolvesSneakVsSneaking() {
        assertState(PlayerActionState.SNEAK, PlayerActionSnapshot.builder()
                .onGround(true).crouching(true).moving(true).build());
        assertState(PlayerActionState.SNEAKING, PlayerActionSnapshot.builder()
                .onGround(true).crouching(true).build());
    }

    @Test
    void runRequiresMovingEvenWhenSprinting() {
        assertState(PlayerActionState.RUN, PlayerActionSnapshot.builder()
                .onGround(true).sprinting(true).moving(true).groundSpeed(4.5f).build());
        // Sprinting below run speed reads as running in place; keep WALK instead of the run clip.
        assertState(PlayerActionState.WALK, PlayerActionSnapshot.builder()
                .onGround(true).sprinting(true).moving(true).groundSpeed(0.8f).build());
        // 收敛修复：原地冲刺不再是 RUN
        assertState(PlayerActionState.IDLE, PlayerActionSnapshot.builder()
                .onGround(true).sprinting(true).build());
    }

    @Test
    void resolvesWalkVsIdle() {
        assertState(PlayerActionState.WALK, PlayerActionSnapshot.builder()
                .onGround(true).moving(true).build());
        assertState(PlayerActionState.IDLE, PlayerActionSnapshot.builder()
                .onGround(true).build());
    }

    @Test
    void ladderLosesToSwimmingLikeLegacyOrder() {
        // 历史注册顺序：climb/climbing（HIGHEST）先于 ladder_*（HIGHEST）
        assertState(PlayerActionState.CLIMB, PlayerActionSnapshot.builder()
                .swimmingPose(true).onClimbable(true).moving(true).build());
    }

    @Test
    void flyWinsOverSwimStand() {
        assertState(PlayerActionState.FLY, PlayerActionSnapshot.builder()
                .flying(true).inWater(true).build());
    }

    @Test
    void coastingAfterReleasingMovementKeysKeepsRunPose() {
        // Releasing the keys while still sliding must not restart the walk clip (that is the arm
        // flick at the end of a sprint); the run pose holds until the slide ends.
        assertState(PlayerActionState.RUN, PlayerActionSnapshot.builder()
                .onGround(true).moving(true).groundSpeed(2.0f).movementInput(false).coastingFromRun(true).build());
        assertState(PlayerActionState.RUN, PlayerActionSnapshot.builder()
                .onGround(true).moving(true).groundSpeed(5.6f).movementInput(false).coastingFromRun(true).build());
        // A walk that stops must keep the walk pose: no run flick before IDLE.
        assertState(PlayerActionState.WALK, PlayerActionSnapshot.builder()
                .onGround(true).moving(true).groundSpeed(1.4f).movementInput(false).coastingFromRun(false).build());
        // With movement held it is a normal walk.
        assertState(PlayerActionState.WALK, PlayerActionSnapshot.builder()
                .onGround(true).moving(true).groundSpeed(1.4f).movementInput(true).build());
        // Once fully stopped it is IDLE either way.
        assertState(PlayerActionState.IDLE, PlayerActionSnapshot.builder()
                .onGround(true).movementInput(false).build());
    }

    @Test
    void sprintStopFallsBackToWalkUntilStopped() {
        // Reverting the "hold RUN while braking" experiment: releasing sprint must keep the historical
        // gait ladder (RUN -> WALK -> IDLE); the walking-wave artifact is fixed at the clip/pose layer.
        assertState(PlayerActionState.WALK, PlayerActionSnapshot.builder()
                .onGround(true).moving(true).groundSpeed(3.2f).brakingFromRun(true).build());
        assertState(PlayerActionState.WALK, PlayerActionSnapshot.builder()
                .onGround(true).moving(true).groundSpeed(1.4f).build());
        assertState(PlayerActionState.IDLE, PlayerActionSnapshot.builder()
                .onGround(true).groundSpeed(0.0f).build());
    }

    private static void assertState(PlayerActionState expected, PlayerActionSnapshot snapshot) {
        assertEquals(expected, ControllerActionResolver.resolveState(snapshot));
    }
}
