package com.micaftic.morpher.client.action;

import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.core.config.ConfigPolicies;
import dev.spm.core.api.action.ActionChannel;
import dev.spm.core.api.action.ActionId;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded deduplicated recorder for {@link ActionEngineMode#SHADOW} dual-run comparisons.
 *
 * <p>Records discrepancies between LEGACY predicate selection and NEW {@link ActionStateMachine}
 * selection without affecting playback, and formats entries into the required SHADOW diff ledger
 * schema ({@code | 模型 | 动作 ID | LEGACY 选中 | NEW 选中 | 判定 | 理由 |}).</p>
 */
public final class ActionShadowRecorder {

    private static final int MAX_ENTRIES = 512;
    private static final ActionShadowRecorder GLOBAL = new ActionShadowRecorder();

    public record DiffKey(
            String modelId,
            ActionChannel channel,
            @Nullable ActionId actionId,
            String legacyClip,
            String newClip) {
    }

    public record DiffEntry(
            String modelId,
            ActionChannel channel,
            @Nullable ActionId actionId,
            String legacyClip,
            String newClip,
            long firstSeenMs,
            int occurrences) {
    }

    private final Map<DiffKey, DiffEntry> diffs = new LinkedHashMap<>();

    public static ActionShadowRecorder global() {
        return GLOBAL;
    }

    public boolean recordIfDifferent(
            @Nullable String modelId,
            ActionChannel channel,
            @Nullable ActionId actionId,
            @Nullable String legacyClip,
            @Nullable String newClip) {
        Objects.requireNonNull(channel, "channel");
        String normLegacy = normalizeClip(legacyClip);
        String normNew = normalizeClip(newClip);
        if (normLegacy.equals(normNew)) {
            return false;
        }
        String safeModel = (modelId == null || modelId.isEmpty()) ? "unknown" : modelId;
        DiffKey key = new DiffKey(safeModel, channel, actionId, normLegacy, normNew);
        boolean addedNew = false;
        synchronized (this.diffs) {
            DiffEntry existing = this.diffs.get(key);
            if (existing != null) {
                this.diffs.put(key, new DiffEntry(
                        existing.modelId(),
                        existing.channel(),
                        existing.actionId(),
                        existing.legacyClip(),
                        existing.newClip(),
                        existing.firstSeenMs(),
                        existing.occurrences() + 1));
            } else {
                if (this.diffs.size() >= MAX_ENTRIES) {
                    var oldest = this.diffs.keySet().iterator();
                    if (oldest.hasNext()) {
                        oldest.next();
                        oldest.remove();
                    }
                }
                this.diffs.put(key, new DiffEntry(
                        safeModel,
                        channel,
                        actionId,
                        normLegacy,
                        normNew,
                        System.currentTimeMillis(),
                        1));
                addedNew = true;
            }
        }
        if (addedNew && ConfigPolicies.isAnimationDebugLog()) {
            YesSteveModel.LOGGER.info(
                    "[SM-ACTION-SHADOW] model={} channel={} actionId={} legacy={} new={}",
                    safeModel,
                    channel,
                    actionId == null ? "-" : actionId.key(),
                    normLegacy,
                    normNew);
        }
        return true;
    }

    public List<DiffEntry> entries() {
        synchronized (this.diffs) {
            return new ArrayList<>(this.diffs.values());
        }
    }

    public int count() {
        synchronized (this.diffs) {
            return this.diffs.size();
        }
    }

    public void clear() {
        synchronized (this.diffs) {
            this.diffs.clear();
        }
    }

    public String formatMarkdownTable() {
        StringBuilder sb = new StringBuilder();
        sb.append("| 模型 | 动作 ID | LEGACY 选中 | NEW 选中 | 判定 | 理由 |\n");
        sb.append("|---|---|---|---|---|---|\n");
        for (DiffEntry entry : entries()) {
            sb.append("| ")
                    .append(entry.modelId()).append(" | ")
                    .append(entry.actionId() == null ? "-" : entry.actionId().key()).append(" | ")
                    .append(entry.legacyClip()).append(" | ")
                    .append(entry.newClip()).append(" | ")
                    .append("pending").append(" | ")
                    .append("occurrences=").append(entry.occurrences())
                    .append(" |\n");
        }
        return sb.toString();
    }

    private static String normalizeClip(@Nullable String clip) {
        return (clip == null || clip.isEmpty()) ? "<none>" : clip;
    }
}
