package com.micaftic.morpher.client.action;

import dev.spm.core.api.action.ActionChannel;
import dev.spm.core.api.action.ActionId;
import dev.spm.core.api.action.ActionPerspective;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Per-frame action selection output carrying both third-person and first-person layers.
 *
 * <p>Both selection lists are guaranteed to be sorted in ascending {@link ActionChannel#ordinal()}
 * order (the authoritative compositing layer order defined by {@code spm-core} 1.3.8).</p>
 */
public record ActionFrame(
        List<ActionSelection> thirdPerson,
        List<ActionSelection> firstPerson) {

    private static final Comparator<ActionSelection> CHANNEL_ORDER =
            Comparator.comparingInt((ActionSelection s) -> s.channel().ordinal())
                    .thenComparingInt(ActionSelection::priority);

    private static final ActionFrame EMPTY = new ActionFrame(List.of(), List.of());

    public ActionFrame {
        thirdPerson = normalizeOrder(thirdPerson);
        firstPerson = normalizeOrder(firstPerson);
    }

    private static List<ActionSelection> normalizeOrder(List<ActionSelection> input) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        List<ActionSelection> sorted = new ArrayList<>(input.size());
        for (ActionSelection s : input) {
            sorted.add(Objects.requireNonNull(s, "selection"));
        }
        sorted.sort(CHANNEL_ORDER);
        return List.copyOf(sorted);
    }

    public static ActionFrame empty() {
        return EMPTY;
    }

    public List<ActionSelection> forPerspective(ActionPerspective perspective) {
        Objects.requireNonNull(perspective, "perspective");
        return perspective == ActionPerspective.FIRST_PERSON ? this.firstPerson : this.thirdPerson;
    }

    public List<ActionSelection> byChannel(ActionPerspective perspective, ActionChannel channel) {
        Objects.requireNonNull(channel, "channel");
        List<ActionSelection> source = forPerspective(perspective);
        List<ActionSelection> out = new ArrayList<>();
        for (ActionSelection selection : source) {
            if (selection.channel() == channel) {
                out.add(selection);
            }
        }
        return List.copyOf(out);
    }

    public Optional<ActionSelection> firstForChannel(ActionPerspective perspective, ActionChannel channel) {
        Objects.requireNonNull(channel, "channel");
        for (ActionSelection selection : forPerspective(perspective)) {
            if (selection.channel() == channel) {
                return Optional.of(selection);
            }
        }
        return Optional.empty();
    }

    public List<ActionId> actionIds(ActionPerspective perspective) {
        List<ActionSelection> source = forPerspective(perspective);
        List<ActionId> ids = new ArrayList<>(source.size());
        for (ActionSelection s : source) {
            ids.add(s.actionId());
        }
        return List.copyOf(ids);
    }

    public List<String> clipNames(ActionPerspective perspective) {
        List<ActionSelection> source = forPerspective(perspective);
        List<String> clips = new ArrayList<>(source.size());
        for (ActionSelection s : source) {
            if (s.clipName() != null) {
                clips.add(s.clipName());
            }
        }
        return List.copyOf(clips);
    }
}
