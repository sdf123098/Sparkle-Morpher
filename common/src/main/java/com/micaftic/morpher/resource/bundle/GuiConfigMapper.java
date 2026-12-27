package com.micaftic.morpher.resource.bundle;

import com.micaftic.morpher.client.gui.custom.AbstractConfig;
import com.micaftic.morpher.client.gui.custom.ExtraAnimationButtons;
import com.micaftic.morpher.client.gui.custom.configs.CheckboxConfig;
import com.micaftic.morpher.client.gui.custom.configs.RadioConfig;
import com.micaftic.morpher.client.gui.custom.configs.RangeConfig;
import com.micaftic.morpher.model.format.ModelMetadata;
import com.micaftic.morpher.resource.models.AuthorInfo;
import com.micaftic.morpher.resource.models.MainModelInfo;
import com.micaftic.morpher.resource.models.Metadata;
import com.micaftic.morpher.resource.models.ModelProperties;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import com.micaftic.morpher.util.data.OrderedStringMap;
import com.micaftic.morpher.util.data.StringMapPair;
import com.micaftic.morpher.util.data.StringPair;
import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;

import java.util.ArrayList;
import java.util.List;

/**
 * 1.2.7 §24.1：从 {@code YSMClientMapper} 外提的元数据 / GUI 配置映射职责（行为等价，纯搬运）。
 *
 * 将 raw YSM 的 metadata、properties、footer 映射为运行时的 {@link ModelMetadata}
 * （作者、许可、额外动画按钮表单、分类、模型统计等）。不含几何或动画装配。
 */
public final class GuiConfigMapper {

    private GuiConfigMapper() {
    }

    public static ModelMetadata buildModelInfo(RawYsmModel raw) {
        RawYsmModel.RawMetadata rm = raw.metadata;
        List<AuthorInfo> authors = new ArrayList<>();
        for (RawYsmModel.RawMetadata.Author a : rm.authors) {
            authors.add(new AuthorInfo(a.name, a.role, new OrderedStringMap<>(new Object2ObjectArrayMap<>(a.contacts)), a.comment));
        }

        Metadata extraInfo = new Metadata(rm.name, rm.tips, new StringPair(rm.licenseType, rm.licenseDescription), authors.toArray(new AuthorInfo[0]), new OrderedStringMap<>(new Object2ObjectArrayMap<>(rm.links)));

        RawYsmModel.RawProperties rp = raw.properties;
        java.util.Map<String, String> cachedWritePrograms = readCachedWritePrograms(raw);
        List<StringMapPair> classifyList = new ArrayList<>();
        for (RawYsmModel.ExtraAnimationClassify rCls : rp.extraAnimationClassifies) {
            classifyList.add(new StringMapPair(rCls.id, new OrderedStringMap<>(new Object2ObjectArrayMap<>(rCls.extras))));
        }

        List<ExtraAnimationButtons> buttonsList = new ArrayList<>();
        for (RawYsmModel.ExtraAnimationButton rBtn : rp.extraAnimationButtons) {
            List<AbstractConfig> metaList = new ArrayList<>();
            int formIndex = 0;
            for (RawYsmModel.ConfigForm form : rBtn.forms) {
                String writeProgram = (form.writeProgram != null && !form.writeProgram.isBlank())
                        ? form.writeProgram
                        : cachedWritePrograms.getOrDefault((rBtn.id == null ? "" : rBtn.id) + ":" + formIndex, "");
                if ("checkbox".equals(form.type)) {
                    metaList.add(new CheckboxConfig(form.title, form.description, form.defaultValue, writeProgram));
                } else if ("radio".equals(form.type)) {
                    metaList.add(new RadioConfig(form.title, form.description, form.defaultValue, new OrderedStringMap<>(new Object2ObjectArrayMap<>(form.labels))));
                } else if ("range".equals(form.type)) {
                    metaList.add(new RangeConfig(form.title, form.description, form.defaultValue, writeProgram, form.step, form.min, form.max));
                }
                formIndex++;
            }
            buttonsList.add(new ExtraAnimationButtons(rBtn.id, rBtn.name, rBtn.description, metaList.toArray(new AbstractConfig[0])));
        }
        String defaultTexture = resolveDefaultTexture(raw);
        ModelProperties properties = new ModelProperties(rp.heightScale, rp.widthScale, defaultTexture, rp.previewAnimation, new OrderedStringMap<>(new Object2ObjectArrayMap<>(rp.extraAnimations)), buttonsList.toArray(new ExtraAnimationButtons[0]), classifyList.toArray(new StringMapPair[0]), rp.isFree, rp.renderLayersFirst, rp.disablePreviewRotation, rp.guiNoLighting);

        int bones = 0;
        int cubes = 0;
        int faces = 0;
        if (raw.mainEntity.mainModel != null) {
            bones = raw.mainEntity.mainModel.bones.size();
            for (RawYsmModel.RawBone bone : raw.mainEntity.mainModel.bones) {
                cubes += bone.cubes.size();
                for (RawYsmModel.RawCube cube : bone.cubes) {
                    faces += cube.faces.size();
                }
            }
        }
        MainModelInfo stats = new MainModelInfo(bones, cubes, faces);

        RawYsmModel.RawFooter footer = raw.footer;
        ModelMetadata info = new ModelMetadata(extraInfo,
                properties,
                stats,
                footer.version,
                rp.sha256 != null ? rp.sha256 : "",
                footer.extra, footer.time, footer.rand);
        if (raw.figuraArchiveBytes != null && raw.figuraArchiveBytes.length > 0) {
            info.setFiguraArchive(raw.figuraArchiveBytes, raw.figuraSourceName);
        }
        return info;
    }

    /** The exact expressions generated by MolangOption, parsed without running any GUI action. */
    public static java.util.List<com.micaftic.morpher.client.core.HostMolangScript> programExpressions(RawYsmModel.RawProperties properties) {
        var expressions = new java.util.ArrayList<com.micaftic.morpher.client.core.HostMolangScript>();
        for (var button : properties.extraAnimationButtons) for (var form : button.forms) {
            if (form.defaultValue != null && !form.defaultValue.isBlank()) expressions.add(AnimationMapper.parse(form.defaultValue));
            if ("checkbox".equals(form.type) || "range".equals(form.type)) {
                String writeExpr = com.micaftic.morpher.core.gui.molang.MolangOption.buildWriteExpression(
                        form.defaultValue, form.writeProgram, "0");
                expressions.add(AnimationMapper.parse(writeExpr));
            }
            if ("radio".equals(form.type)) for (String expression : form.labels.values()) expressions.add(AnimationMapper.parse(expression));
        }
        return java.util.List.copyOf(expressions);
    }

    private static java.util.Map<String, String> readCachedWritePrograms(RawYsmModel raw) {
        if (raw == null || raw.functionFiles == null) {
            return java.util.Map.of();
        }
        RawYsmModel.RawDataFile file = raw.functionFiles.get(
                com.micaftic.morpher.client.model.core.CoreClipRuntime.CACHE_MXC_WRITES_KEY);
        if (file == null || file.data == null || file.data.length == 0) {
            return java.util.Map.of();
        }
        try {
            com.google.gson.JsonElement parsed = com.google.gson.JsonParser.parseString(
                    new String(file.data, java.nio.charset.StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                return java.util.Map.of();
            }
            java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
            for (var entry : parsed.getAsJsonObject().entrySet()) {
                if (entry.getValue() != null && entry.getValue().isJsonPrimitive()) {
                    out.put(entry.getKey(), entry.getValue().getAsString());
                }
            }
            return out;
        } catch (RuntimeException ignored) {
            return java.util.Map.of();
        }
    }

    public static String resolveDefaultTexture(RawYsmModel raw) {
        String defaultTexture = raw.properties.defaultTexture;
        if (raw.mainEntity.textures.isEmpty()) {
            return defaultTexture;
        }
        return defaultTexture != null && !defaultTexture.isBlank() && raw.mainEntity.textures.containsKey(defaultTexture)
                ? defaultTexture
                : raw.mainEntity.textures.keySet().iterator().next();
    }
}
