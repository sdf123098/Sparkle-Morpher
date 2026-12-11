package com.micaftic.morpher.fabric.client;

import com.micaftic.morpher.api.SpmApi;
import com.micaftic.morpher.capability.PlayerCapability;
import com.micaftic.morpher.client.ClientModelManager;
import com.micaftic.morpher.client.model.ModelAssembly;
import com.micaftic.morpher.client.model.PlayerModelBundle;
import com.micaftic.morpher.client.motion.ClientMotionSources;
import com.micaftic.morpher.config.GeneralConfig;
import com.micaftic.morpher.core.architectury.event.events.client.ClientCommandRegistrationEvent;
import com.micaftic.morpher.core.compat.carryon.CarryOnCompat;
import com.micaftic.morpher.core.compat.firstperson.FirstPersonCompat;
import com.micaftic.morpher.core.compat.punchy.PunchyCompat;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Client-side {@code /spm} ({@code /ysm}) command tree.
 *
 * <p>SPM never registered a command before 2.4.2: the loader plumbing
 * ({@code ClientCommandRegistrationEvent} on Fabric, {@code RegisterClientCommandsEvent} on NeoForge)
 * existed but no listener was attached, so {@code /spm} and {@code /ysm} answered with vanilla's
 * "unknown command".</p>
 *
 * <p>Everything here runs on the client and only touches local state: the local player's model and
 * texture selection, extra-animation playback, the local model reload, the diagnostics switches, and
 * read-only listings of the compatibility and public-API surfaces. Nothing is sent to the server.</p>
 */
public final class SpmClientCommand {

    private static final String PREFIX = "[SPM] ";
    private static final String[] ROOTS = {"spm", "ysm"};

    /** Maximum model ids / entries printed per list command before summarising the rest. */
    private static final int LIST_LIMIT = 40;

    private SpmClientCommand() {
    }

    public static void register() {
        ClientCommandRegistrationEvent.EVENT.register((dispatcher, context) -> {
            for (String root : ROOTS) {
                registerTree(dispatcher, root);
            }
        });
    }

    private static void registerTree(CommandDispatcher<ClientCommandRegistrationEvent.ClientCommandSourceStack> dispatcher, String root) {
        var tree = LiteralArgumentBuilder.<ClientCommandRegistrationEvent.ClientCommandSourceStack>literal(root)
                .executes(SpmClientCommand::status)
                .then(lit("status").executes(SpmClientCommand::status))
                .then(lit("version").executes(SpmClientCommand::version))
                .then(lit("reload").executes(SpmClientCommand::reload))
                .then(lit("compat").executes(SpmClientCommand::compat))
                .then(lit("api").executes(SpmClientCommand::api))
                .then(lit("diag")
                        .executes(SpmClientCommand::diagStatus)
                        .then(lit("follow").executes(SpmClientCommand::followSnapshot))
                        .then(lit("on").executes(ctx -> diagSet(ctx, true)))
                        .then(lit("off").executes(ctx -> diagSet(ctx, false))))
                .then(lit("model")
                        .executes(ctx -> usage(ctx, "model <list|info|set|clear>"))
                        .then(lit("list").executes(SpmClientCommand::listModels))
                        .then(lit("clear").executes(SpmClientCommand::clearModel))
                        .then(lit("info")
                                .then(arg("model").executes(ctx -> modelInfo(ctx, StringArgumentType.getString(ctx, "model")))))
                        .then(lit("set")
                                .then(arg("model").executes(ctx -> setModel(ctx, StringArgumentType.getString(ctx, "model"))))))
                .then(lit("texture")
                        .executes(ctx -> usage(ctx, "texture <list|set>"))
                        .then(lit("list").executes(SpmClientCommand::listTextures))
                        .then(lit("set")
                                .then(arg("texture").executes(ctx -> setTexture(ctx, StringArgumentType.getString(ctx, "texture"))))))
                .then(lit("anim")
                        .executes(ctx -> usage(ctx, "anim <list|play|stop>"))
                        .then(lit("list").executes(SpmClientCommand::listAnimations))
                        .then(lit("stop").executes(SpmClientCommand::stopAnimation))
                        .then(lit("play")
                                .then(arg("animation").executes(ctx -> playAnimation(ctx, StringArgumentType.getString(ctx, "animation"))))));
        dispatcher.register(tree);
    }

    private static LiteralArgumentBuilder<ClientCommandRegistrationEvent.ClientCommandSourceStack> lit(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private static RequiredArgumentBuilder<ClientCommandRegistrationEvent.ClientCommandSourceStack, String> arg(String name) {
        return RequiredArgumentBuilder.argument(name, StringArgumentType.greedyString());
    }

    // ------------------------------------------------------------------ status / info

    private static int status(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        LocalPlayer player = Minecraft.getInstance().player;
        PlayerCapability capability = player == null ? null : PlayerCapability.get(player).orElse(null);
        String modelId = capability == null || capability.getModelId() == null || capability.getModelId().isBlank()
                ? "-"
                : capability.getModelId();
        Set<String> available = ClientModelManager.getAvailableModelIds();
        send(ctx, "Sparkle's Morpher " + SpmApi.modVersion() + " (api " + SpmApi.apiVersion() + ")"
                + " | 当前模型=" + modelId
                + " | 可用=" + (available == null ? 0 : available.size())
                + " | 已装配=" + ClientModelManager.getModelAssemblyMap().size());
        send(ctx, "兼容: punchy=" + PunchyCompat.isLoaded()
                + " firstperson=" + FirstPersonCompat.isLoaded() + "/" + FirstPersonCompat.isFirstPersonActive()
                + " carryon=" + CarryOnCompat.isLoaded()
                + " | 扩展=" + SpmApi.describe().size() + " 行 | diag=" + diagnosticsEnabled());
        send(ctx, "子命令: model / texture / anim / compat / api / diag / reload / version");
        return 1;
    }

    private static int version(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        send(ctx, "SPM " + SpmApi.modVersion() + " API v" + SpmApi.apiVersion());
        return 1;
    }

    private static int usage(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx, String usage) {
        send(ctx, "用法: /spm " + usage);
        return 0;
    }

    private static int listModels(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        Set<String> ids = ClientModelManager.getAvailableModelIds();
        if (ids == null || ids.isEmpty()) {
            send(ctx, "没有可用模型（本地模型目录为空？）");
            return 0;
        }
        List<String> sorted = new ArrayList<>(ids);
        sorted.sort(String::compareTo);
        send(ctx, "可用模型 " + sorted.size() + " 个:");
        int shown = Math.min(sorted.size(), LIST_LIMIT);
        for (int i = 0; i < shown; i++) {
            send(ctx, "  " + sorted.get(i));
        }
        if (sorted.size() > shown) {
            send(ctx, "  ... 其余 " + (sorted.size() - shown) + " 个未显示");
        }
        return 1;
    }

    private static int modelInfo(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx, String modelId) {
        ModelAssembly assembly = ClientModelManager.getModelContext(modelId).orElse(null);
        if (assembly == null) {
            send(ctx, "未装配的模型: " + modelId);
            return 0;
        }
        PlayerModelBundle bundle = assembly.getAnimationBundle();
        send(ctx, "模型 " + modelId + (assembly.isGltf() ? " (gltf)" : ""));
        send(ctx, "  clips=" + (bundle == null ? 0 : bundle.getMainAnimations().size())
                + " textures=" + (bundle == null ? 0 : bundle.getTextures().size())
                + " defaultTexture=" + (bundle == null ? "-" : bundle.getDefaultTextureName()));
        if (assembly.getModelData() != null && assembly.getModelData().getModelProperties() != null) {
            send(ctx, "  extraAnimations=" + assembly.getModelData().getModelProperties().getExtraAnimation().size());
        }
        return 1;
    }

    private static int setModel(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx, String raw) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            send(ctx, "当前没有本地玩家");
            return 0;
        }
        PlayerCapability capability = PlayerCapability.get(player).orElse(null);
        if (capability == null) {
            send(ctx, "本地玩家没有 SPM capability（隐私模式或尚未加载）");
            return 0;
        }
        String[] parts = raw == null ? new String[0] : raw.trim().split("\\s+", 2);
        String modelId = parts.length > 0 ? parts[0] : "";
        String textureId = parts.length > 1 ? parts[1] : null;
        if (modelId.isEmpty()) {
            return usage(ctx, "model set <模型> [贴图]");
        }
        Set<String> available = ClientModelManager.getAvailableModelIds();
        if (available == null || !available.contains(modelId)) {
            send(ctx, "未找到模型: " + modelId + "（/spm model list 查看）");
            return 0;
        }
        String resolvedTexture = resolveTexture(modelId, textureId);
        try {
            capability.initModelWithTexture(modelId, resolvedTexture);
            ClientModelManager.rememberSelectedModel(modelId, resolvedTexture);
            send(ctx, "已切换模型: " + modelId + (resolvedTexture.isEmpty() ? "" : " (" + resolvedTexture + ")"));
            return 1;
        } catch (RuntimeException e) {
            send(ctx, "切换失败: " + e);
            return 0;
        }
    }

    private static String resolveTexture(String modelId, String textureId) {
        ModelAssembly assembly = ClientModelManager.getModelContext(modelId).orElse(null);
        PlayerModelBundle bundle = assembly == null ? null : assembly.getAnimationBundle();
        if (bundle == null) {
            return textureId == null ? "" : textureId;
        }
        if (textureId != null && !textureId.isBlank() && bundle.getTextures().containsKey(textureId)) {
            return textureId;
        }
        String fallback = bundle.getDefaultTextureName();
        return fallback == null ? "" : fallback;
    }

    private static int clearModel(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        PlayerCapability capability = localCapability();
        if (capability == null) {
            send(ctx, "没有可用的本地玩家模型");
            return 0;
        }
        capability.clearModel();
        ClientModelManager.loadDefaultModel();
        send(ctx, "已清除本地模型，回退默认模型");
        return 1;
    }

    private static int reload(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        try {
            ClientModelManager.reloadLocalModels(error -> {
                if (error != null) {
                    com.micaftic.morpher.YesSteveModel.LOGGER.warn("重新加载本地模型失败: {}", error.getString());
                }
            });
            send(ctx, "已请求重新加载本地模型");
            return 1;
        } catch (RuntimeException e) {
            send(ctx, "重新加载失败: " + e);
            return 0;
        }
    }
    // ------------------------------------------------------------------ texture

    private static int listTextures(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        PlayerCapability capability = localCapability();
        if (capability == null) {
            send(ctx, "当前没有本地玩家");
            return 0;
        }
        ModelAssembly assembly = capability.getModelAssembly();
        PlayerModelBundle bundle = assembly == null ? null : assembly.getAnimationBundle();
        if (bundle == null || bundle.getTextures().isEmpty()) {
            send(ctx, "当前模型没有可切换贴图");
            return 0;
        }
        send(ctx, "贴图 " + bundle.getTextures().size() + " 个（默认 " + bundle.getDefaultTextureName() + "）:");
        int shown = 0;
        for (String name : bundle.getTextures().keySet()) {
            send(ctx, "  " + name);
            if (++shown >= LIST_LIMIT) {
                send(ctx, "  ... 其余 " + (bundle.getTextures().size() - shown) + " 个未显示");
                break;
            }
        }
        return 1;
    }

    private static int setTexture(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx, String texture) {
        PlayerCapability capability = localCapability();
        if (capability == null) {
            send(ctx, "当前没有本地玩家");
            return 0;
        }
        ModelAssembly assembly = capability.getModelAssembly();
        PlayerModelBundle bundle = assembly == null ? null : assembly.getAnimationBundle();
        if (bundle == null) {
            send(ctx, "当前模型未装配");
            return 0;
        }
        String name = texture == null ? "" : texture.trim();
        if (!bundle.getTextures().containsKey(name)) {
            send(ctx, "未找到贴图: " + name + "（/spm texture list 查看）");
            return 0;
        }
        capability.setCurrentTexture(name);
        ClientModelManager.rememberSelectedModel(capability.getModelId(), name);
        send(ctx, "贴图已切换: " + name);
        return 1;
    }

    // ------------------------------------------------------------------ extra animations

    private static int listAnimations(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        PlayerCapability capability = localCapability();
        if (capability == null) {
            send(ctx, "当前没有本地玩家");
            return 0;
        }
        ModelAssembly assembly = capability.getModelAssembly();
        if (assembly == null || assembly.getModelData() == null || assembly.getModelData().getModelProperties() == null) {
            send(ctx, "当前模型未装配");
            return 0;
        }
        var extra = assembly.getModelData().getModelProperties().getExtraAnimation();
        var bundle = assembly.getAnimationBundle();
        send(ctx, "clip=" + (bundle == null ? 0 : bundle.getMainAnimations().size())
                + " 轮盘动画=" + extra.size());
        int shown = 0;
        for (int i = 0; i < extra.size() && shown < LIST_LIMIT; i++, shown++) {
            send(ctx, "  " + extra.getKeyAt(i));
        }
        if (extra.size() > shown) {
            send(ctx, "  ... 其余 " + (extra.size() - shown) + " 个未显示");
        }
        return 1;
    }

    private static int playAnimation(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx, String animation) {
        PlayerCapability capability = localCapability();
        if (capability == null) {
            send(ctx, "当前没有本地玩家");
            return 0;
        }
        String name = animation == null ? "" : animation.trim();
        if (name.isEmpty()) {
            return usage(ctx, "anim play <动画名>");
        }
        try {
            ClientMotionSources.play(capability, name);
            send(ctx, "播放动画: " + name);
            return 1;
        } catch (RuntimeException e) {
            send(ctx, "播放失败: " + e);
            return 0;
        }
    }

    private static int stopAnimation(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        PlayerCapability capability = localCapability();
        if (capability == null) {
            send(ctx, "当前没有本地玩家");
            return 0;
        }
        ClientMotionSources.stop(capability);
        send(ctx, "已停止当前额外动画");
        return 1;
    }

    // ------------------------------------------------------------------ compat / api / diag

    private static int compat(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        send(ctx, "punchy=" + PunchyCompat.isLoaded()
                + (PunchyCompat.isLoaded() ? " (" + PunchyCompat.version() + ")" : ""));
        send(ctx, "firstperson=" + FirstPersonCompat.isLoaded()
                + " active=" + FirstPersonCompat.isFirstPersonActive());
        send(ctx, "carryon=" + CarryOnCompat.isLoaded());
        send(ctx, "提示: 第一人称手臂兼容走公开 API，详见 README 的「Public API」章节");
        return 1;
    }

    private static int api(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        for (String line : SpmApi.describe()) {
            send(ctx, line);
        }
        return 1;
    }

    /**
     * 跟随物诊断快照：把「跟随积分器」闭环里的三个量打出来。
     *
     * <p>模型作者写的是 {@code position = (v.follow_* - q.position(...)) -> 体位空间}，而 {@code v.follow_*}
     * 由 {@code ysm.bone_pivot_abs('<骨>')} 反推。三者单位/符号只要有一处不匹配，闭环就会发散——零件"会动
     * 但越跑越远"。这里把闭环的输入输出摊开，便于判定是 abs 的符号/量纲问题，还是 position 被重复叠加。</p>
     */
    private static int followSnapshot(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        LocalPlayer player = Minecraft.getInstance().player;
        PlayerCapability capability = player == null ? null : PlayerCapability.get(player).orElse(null);
        if (player == null || capability == null || capability.getCurrentModel() == null) {
            send(ctx, "没有可用的本地玩家模型");
            return 0;
        }
        var pose = capability.getCurrentModel();
        String[] candidates = {"6axis", "Root_nobike2", "Root_nobike2_follow_molang", "ViewLocator_follow_molang", "molang"};
        send(ctx, String.format(java.util.Locale.ROOT, "player=(%.3f, %.3f, %.3f) model=%s",
                player.getX(), player.getY(), player.getZ(), capability.getModelId()));
        for (String bone : candidates) {
            int offset = pose.boneMatrixOffset(bone);
            if (offset < 0) {
                continue;
            }
            var view = pose.getBone(bone);
            send(ctx, String.format(java.util.Locale.ROOT,
                    "  %s pos=(%.2f, %.2f, %.2f)px abs=(%.2f, %.2f, %.2f)px",
                    bone,
                    pose.getMatrixData()[offset + 3], pose.getMatrixData()[offset + 4], pose.getMatrixData()[offset + 5],
                    view == null ? 0f : view.getAbsPivotX(),
                    view == null ? 0f : view.getAbsPivotY(),
                    view == null ? 0f : view.getAbsPivotZ()));
        }
        send(ctx, "对照：abs 应约等于 -(世界坐标×16/height_scale) 的模型空间值；若 abs 与 pos 数量级差 16 倍或符号相反，闭环会发散");
        return 1;
    }

    private static int diagStatus(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx) {
        send(ctx, "FirstPersonRenderDiagnostics=" + diagnosticsEnabled());
        return 1;
    }

    private static int diagSet(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx, boolean enabled) {
        try {
            GeneralConfig.FIRST_PERSON_RENDER_DIAGNOSTICS.set(enabled);
            GeneralConfig.FIRST_PERSON_RENDER_DIAGNOSTICS.save();
            send(ctx, "FirstPersonRenderDiagnostics=" + enabled);
            return 1;
        } catch (RuntimeException e) {
            send(ctx, "设置失败: " + e);
            return 0;
        }
    }

    // ------------------------------------------------------------------ helpers

    private static PlayerCapability localCapability() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? null : PlayerCapability.get(player).orElse(null);
    }

    private static boolean diagnosticsEnabled() {
        try {
            return GeneralConfig.FIRST_PERSON_RENDER_DIAGNOSTICS.get();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Fabric hands the command a plain {@code ClientSuggestionProvider}: it implements
     * {@code FabricClientCommandSource}, never the event wrapper's nested source interface. Reading
     * {@code ctx.getSource()} as that nested type therefore throws ClassCastException the moment a
     * command runs, so the source is taken as {@code Object} and narrowed by {@code instanceof} —
     * the same shape the NeoForge twin uses.
     */
    private static void send(CommandContext<ClientCommandRegistrationEvent.ClientCommandSourceStack> ctx, String text) {
        Object raw = ctx.getSource();
        if (raw instanceof net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource source) {
            source.sendFeedback(Component.literal(PREFIX + text));
        }
    }
}
