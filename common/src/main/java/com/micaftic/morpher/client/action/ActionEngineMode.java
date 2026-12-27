package com.micaftic.morpher.client.action;

/**
 * Runtime switch for the 2.4.0 semantic action selection engine.
 *
 * <ul>
 *   <li>{@link #LEGACY}: delegates exclusively to the pre-2.4.0 predicate stack ({@code AnimationManager} +
 *       17 predicates) as an escape hatch.</li>
 *   <li>{@link #SHADOW}: executes both legacy and new selection engines per frame, logs/records discrepancies
 *       to {@link ActionShadowRecorder}, and drives playback from the legacy decision.</li>
 *   <li>{@link #NEW}: drives playback directly from {@link ActionStateMachine} without invoking
 *       {@code AnimationManager}. Default in 2.4.0.</li>
 * </ul>
 */
public enum ActionEngineMode {
    LEGACY,
    SHADOW,
    NEW
}
