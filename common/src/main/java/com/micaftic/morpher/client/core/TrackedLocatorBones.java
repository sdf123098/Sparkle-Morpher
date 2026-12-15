package com.micaftic.morpher.client.core;

import com.micaftic.morpher.resource.pojo.RawYsmModel;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Collects the bone names an animation pack reads through {@code ysm.bone_pivot_abs('<bone>')}.
 *
 * <p>{@code absPivotData} is only written for bones whose {@code matrixData[i*12+11]} locator flag is
 * set, and the host used to leave that flag at zero for every bone, so authored follow logic such as
 * {@code ysm.bone_pivot_abs('Root_nobike2')} always read 0 and detached followers never followed. The
 * flag is not derivable from the skeleton now, so the literal arguments are harvested once while the
 * model loads and pushed into the pose with {@code ModelScenePose.markTrackedLocators}.
 *
 * <p>Only constant quoted arguments are collected. A computed argument (a variable or a wrapped
 * function) is skipped instead of failing the model: it simply keeps the old zero behaviour.
 */
public final class TrackedLocatorBones {

    private static final String FUNCTION = "ysm.bone_pivot_abs";
    private static final int MAX_NAME_LENGTH = 256;

    private TrackedLocatorBones() {
    }

    /** Harvests every literal {@code ysm.bone_pivot_abs} argument from the given clips and controllers. */
    public static Set<String> collect(Collection<HostAnimationAssets.ClipSpec> clips, Collection<HostAnimationAssets.ControllerSpec> controllers) {
        Set<String> names = new LinkedHashSet<>();
        if (clips != null) {
            for (HostAnimationAssets.ClipSpec clip : clips) {
                collectClip(clip, names);
            }
        }
        if (controllers != null) {
            for (HostAnimationAssets.ControllerSpec controller : controllers) {
                collectController(controller, names);
            }
        }
        return names;
    }

    private static void collectClip(HostAnimationAssets.ClipSpec clip, Set<String> out) {
        if (clip == null) {
            return;
        }
        RawYsmModel.RawAnimation raw = clip.raw();
        if (raw == null) {
            return;
        }
        if (raw.boneAnimations != null) {
            for (RawYsmModel.RawBoneAnimation bone : raw.boneAnimations) {
                if (bone == null) {
                    continue;
                }
                collectKeyframes(bone.rotation, out);
                collectKeyframes(bone.position, out);
                collectKeyframes(bone.scale, out);
            }
        }
        if (raw.timelineEvents != null) {
            for (RawYsmModel.RawTimelineEvent event : raw.timelineEvents) {
                if (event == null || event.events == null) {
                    continue;
                }
                for (String script : event.events) {
                    scanText(script, out);
                }
            }
        }
    }

    private static void collectKeyframes(List<RawYsmModel.RawKeyframe> keyframes, Set<String> out) {
        if (keyframes == null) {
            return;
        }
        for (RawYsmModel.RawKeyframe keyframe : keyframes) {
            if (keyframe == null) {
                continue;
            }
            scanValues(keyframe.preData, out);
            scanValues(keyframe.postData, out);
        }
    }

    private static void scanValues(Object[] values, Set<String> out) {
        if (values == null) {
            return;
        }
        for (Object value : values) {
            if (value instanceof String text) {
                scanText(text, out);
            }
        }
    }

    private static void collectController(HostAnimationAssets.ControllerSpec controller, Set<String> out) {
        if (controller == null || controller.states() == null) {
            return;
        }
        for (Map.Entry<String, HostAnimationAssets.ControllerStateSpec> entry : controller.states().entrySet()) {
            HostAnimationAssets.ControllerStateSpec state = entry.getValue();
            if (state == null) {
                continue;
            }
            scanScripts(state.onEntry(), out);
            scanScripts(state.onExit(), out);
            for (HostAnimationAssets.TransitionEntry transition : state.transitions()) {
                if (transition != null) {
                    scanScript(transition.condition(), out);
                }
            }
            for (HostAnimationAssets.BlendEntry blend : state.animations()) {
                if (blend != null) {
                    scanScript(blend.weight(), out);
                }
            }
        }
    }

    private static void scanScripts(Collection<HostMolangScript> scripts, Set<String> out) {
        if (scripts == null) {
            return;
        }
        for (HostMolangScript script : scripts) {
            scanScript(script, out);
        }
    }

    private static void scanScript(HostMolangScript script, Set<String> out) {
        if (script != null) {
            scanText(script.source(), out);
        }
    }

    /** Finds every literal argument of {@code ysm.bone_pivot_abs(...)} inside one Molang source string. */
    static void scanText(String source, Set<String> out) {
        if (source == null || source.length() < FUNCTION.length() + 3) {
            return;
        }
        int from = 0;
        while (true) {
            int at = indexOfIgnoreCase(source, FUNCTION, from);
            if (at < 0) {
                return;
            }
            from = at + FUNCTION.length();
            if (at > 0 && isIdentifierPart(source.charAt(at - 1))) {
                continue;
            }
            int cursor = skipWhitespace(source, from);
            if (cursor >= source.length() || source.charAt(cursor) != '(') {
                continue;
            }
            cursor = skipWhitespace(source, cursor + 1);
            if (cursor >= source.length()) {
                return;
            }
            char quote = source.charAt(cursor);
            if (quote != '\'' && quote != '"') {
                // Computed argument: cannot be resolved statically.
                continue;
            }
            int end = source.indexOf(quote, cursor + 1);
            if (end < 0) {
                return;
            }
            String name = source.substring(cursor + 1, end);
            if (isUsableBoneName(name)) {
                out.add(name);
            }
            from = end + 1;
        }
    }

    private static boolean isUsableBoneName(String name) {
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '\n' || c == '\r' || c == '\0') {
                return false;
            }
        }
        return true;
    }

    private static int skipWhitespace(String source, int index) {
        int cursor = index;
        while (cursor < source.length() && Character.isWhitespace(source.charAt(cursor))) {
            cursor++;
        }
        return cursor;
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == ':';
    }

    private static int indexOfIgnoreCase(String haystack, String needle, int from) {
        int limit = haystack.length() - needle.length();
        for (int i = Math.max(0, from); i <= limit; i++) {
            if (haystack.regionMatches(true, i, needle, 0, needle.length())) {
                return i;
            }
        }
        return -1;
    }
}
