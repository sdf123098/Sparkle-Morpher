package com.micaftic.morpher.client.model.core;

import com.micaftic.morpher.client.render.ModelBoneView;
import com.micaftic.morpher.client.render.ModelScenePose;
import dev.spm.core.api.BonePose;
import dev.spm.core.api.ModelAsset;
import dev.spm.core.api.ModelDocument;
import dev.spm.core.api.ResourceBudget;
import dev.spm.core.api.ResourceKey;
import dev.spm.core.format.cpm.LegacySession;
import dev.spm.core.runtime.RemakeSession;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable per-model template for Gamepiaynmo CPM Legacy &amp; Remake runtime sessions.
 *
 * <p>Stores the imported {@link ModelDocument} (and optional {@code animation.js} source for
 * Remake) so each entity instantiates its own isolated {@link LegacySession} or
 * {@link RemakeSession} without sharing mutable timing or physics state across entities.</p>
 */
public final class CpmRuntimeTemplate {

    /** Hard cap on Remake {@code animation.js} size (1 MiB, matching Core corpus limits). */
    public static final int MAX_REMAKE_SCRIPT_BYTES = 1 << 20;
    /** Footer marker written by {@link CoreModelImporter} for CPM Legacy models. */
    public static final String CPM_LEGACY_EXTRA = "sparkle_morpher:cpm_legacy_import";
    /** Footer marker written by {@link CoreModelImporter} for CPM Remake models. */
    public static final String CPM_REMAKE_EXTRA = "sparkle_morpher:cpm_remake_import";

    public enum Series {
        LEGACY,
        REMAKE
    }

    private final Series series;
    private final ModelDocument document;
    private final ModelAsset asset;
    private final String animationScript;
    private final Map<String, Integer> docIndexByName;

    private CpmRuntimeTemplate(Series series, ModelDocument document, String animationScript) {
        this.series = Objects.requireNonNull(series, "series");
        this.document = Objects.requireNonNull(document, "document");
        this.asset = new ModelAsset(document, List.of());
        this.animationScript = animationScript == null ? "" : animationScript;
        List<String> names = document.skeleton().names();
        Map<String, Integer> index = new HashMap<>(names.size() * 2);
        for (int i = 0; i < names.size(); i++) {
            index.putIfAbsent(names.get(i), i);
        }
        this.docIndexByName = Map.copyOf(index);
    }

    public static CpmRuntimeTemplate legacy(ModelDocument document) {
        return new CpmRuntimeTemplate(Series.LEGACY, document, "");
    }

    public static CpmRuntimeTemplate remake(ModelDocument document, @Nullable String animationScript) {
        return new CpmRuntimeTemplate(Series.REMAKE, document, animationScript);
    }

    /** Loads {@code animation.js} from a {@link CoreModelSource} if present and within size limit. */
    public static String loadRemakeScript(CoreModelSource source) {
        Objects.requireNonNull(source, "source");
        byte[] bytes = source.resource(new ResourceKey("animation.js"));
        if (bytes == null || bytes.length == 0) {
            // Wrapped CPM ZIP archives keep model resources under a single subdirectory prefix.
            for (ModelDocument.Material material : source.document().materials()) {
                for (ResourceKey key : material.resources()) {
                    String path = key.path();
                    int slash = path.lastIndexOf('/');
                    if (slash >= 0) {
                        bytes = source.resource(new ResourceKey(path.substring(0, slash + 1) + "animation.js"));
                        if (bytes != null && bytes.length > 0) {
                            break;
                        }
                    }
                }
                if (bytes != null && bytes.length > 0) {
                    break;
                }
            }
        }
        if (bytes == null || bytes.length == 0) {
            bytes = readZipAnimationScript(source.sourceBytes());
        }
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_REMAKE_SCRIPT_BYTES) {
            return "";
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static byte @Nullable [] readZipAnimationScript(byte @Nullable [] data) {
        if (data == null || data.length < 4 || data[0] != 'P' || data[1] != 'K') {
            return null;
        }
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(data))) {
            java.util.zip.ZipEntry entry;
            int count = 0;
            while ((entry = zip.getNextEntry()) != null && ++count <= 16_384) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                if ("animation.js".equals(name) || name.endsWith("/animation.js")) {
                    byte[] content = zip.readNBytes(MAX_REMAKE_SCRIPT_BYTES + 1);
                    return content.length <= MAX_REMAKE_SCRIPT_BYTES ? content : null;
                }
            }
        } catch (java.io.IOException ignored) {
        }
        return null;
    }

    public Series series() {
        return this.series;
    }

    public ModelDocument document() {
        return this.document;
    }

    public String animationScript() {
        return this.animationScript;
    }

    public LegacySession openLegacySession(ResourceBudget budget) {
        if (this.series != Series.LEGACY) {
            throw new IllegalStateException("Not a CPM Legacy template");
        }
        return new LegacySession(this.asset, Objects.requireNonNull(budget, "budget"));
    }

    public RemakeSession openRemakeSession(ResourceBudget budget) {
        if (this.series != Series.REMAKE) {
            throw new IllegalStateException("Not a CPM Remake template");
        }
        return new RemakeSession(this.asset, this.animationScript, Objects.requireNonNull(budget, "budget"));
    }

    /**
     * Writes a Core {@link BonePose} produced by {@link LegacySession} or {@link RemakeSession}
     * into {@link ModelScenePose}, matching bones by exact name so synthetic locators added by
     * {@code LocatorInference} remain intact and any baking reorder cannot misalign channels.
     */
    public void applyPose(BonePose pose, ModelScenePose scenePose) {
        if (pose == null || scenePose == null) {
            return;
        }
        float[] rot = pose.rotations();
        float[] pos = pose.translations();
        float[] scale = pose.scales();
        boolean[] ownHidden = pose.ownHidden();
        boolean[] childrenHidden = pose.childrenHidden();
        int[] colors = pose.colorsRgba();
        int[] glow = pose.glow();
        float[] absPivotData = scenePose.getAbsPivotData();
        var bakedBones = scenePose.getGeoModel().bakedBones;
        int boneCount = pose.boneCount();
        for (ModelBoneView view : scenePose.getOrderedBones()) {
            Integer docIdx = this.docIndexByName.get(view.getName());
            if (docIdx == null || docIdx < 0 || docIdx >= boneCount) {
                continue;
            }
            int i = docIdx;
            int v = i * 3;
            float rx = rot[v], ry = rot[v + 1], rz = rot[v + 2];
            if (Float.isFinite(rx) && Float.isFinite(ry) && Float.isFinite(rz)) {
                view.setRotation(rx, ry, rz);
            }
            // Core uses blocks with +X right; ModelBoneView stores YSM pixels with -X.
            float px = pos[v], py = pos[v + 1], pz = pos[v + 2];
            if (Float.isFinite(px) && Float.isFinite(py) && Float.isFinite(pz)) {
                view.setPosition(-px * 16.0f, py * 16.0f, pz * 16.0f);
            }
            float sx = scale[v], sy = scale[v + 1], sz = scale[v + 2];
            if (Float.isFinite(sx) && Float.isFinite(sy) && Float.isFinite(sz)) {
                view.setScale(sx, sy, sz);
            }
            view.setCubesHidden(ownHidden[i] || (colors != null && (colors[i] >>> 24) == 0));
            view.setChildrenHidden(childrenHidden != null && childrenHidden[i]);
            int sceneIdx = view.getIndex();
            int glowOff = sceneIdx * ModelScenePose.ABS_PIVOT_STRIDE + 3;
            if (glowOff >= 0 && glowOff < absPivotData.length) {
                boolean staticGlow = bakedBones != null && sceneIdx < bakedBones.size() && bakedBones.get(sceneIdx).glow;
                int g = (glow != null && i < glow.length) ? glow[i] : (staticGlow ? 15 : 255);
                if (g >= 0 && g <= 15) {
                    absPivotData[glowOff] = (staticGlow && g == 15) ? 0.0f : (float) (g + 1);
                } else {
                    absPivotData[glowOff] = staticGlow ? -1.0f : 0.0f;
                }
            }
        }
    }
}
