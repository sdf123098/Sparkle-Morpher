package com.micaftic.morpher.core.gui.molang;

import com.micaftic.morpher.client.motion.ClientMotionSources;
import com.micaftic.morpher.YesSteveModel;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.core.HostMolangRegistry;
import com.micaftic.morpher.client.core.HostMolangScript;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.math.NumberUtils;
import com.micaftic.morpher.core.gui.Option;

import java.util.function.Consumer;

public final class MolangOption {

    private MolangOption() {
    }

    public static Option<Boolean> ofBoolean(String title, String description, HostAnimatable<?> animatable, String expr) {
        return ofBoolean(title, description, animatable, expr, null);
    }

    public static Option<Boolean> ofBoolean(String title, String description, HostAnimatable<?> animatable, String readExpr, String writeProgram) {
        boolean[] cache = new boolean[]{false};
        evaluate(animatable, readExpr, s -> cache[0] = toFloat(s) > 0.0f);
        return new LiveOption<>(title, description, () -> cache[0], v -> {
            cache[0] = v;
            String valueLiteral = v ? "1" : "0";
            execute(animatable, readExpr, buildWriteExpression(readExpr, writeProgram, valueLiteral));
        });
    }

    public static Option<Double> ofDouble(String title, String description, HostAnimatable<?> animatable, String expr) {
        return ofDouble(title, description, animatable, expr, null);
    }

    public static Option<Double> ofDouble(String title, String description, HostAnimatable<?> animatable, String readExpr, String writeProgram) {
        double[] cache = new double[]{0.0};
        evaluate(animatable, readExpr, s -> cache[0] = toFloat(s));
        return new LiveOption<>(title, description, () -> cache[0], v -> {
            cache[0] = v;
            execute(animatable, readExpr, buildWriteExpression(readExpr, writeProgram, Double.toString(v)));
        });
    }

    public static String buildWriteExpression(String readExpr, String writeProgram, String valueLiteral) {
        if (writeProgram != null && !writeProgram.isBlank()) {
            return "t.value=" + valueLiteral + ";" + writeProgram;
        }
        return readExpr + "=" + valueLiteral;
    }

    public static Option<Integer> ofIndex(String title, String description, HostAnimatable<?> animatable, String readExpr, String[] writeExprs) {
        int[] cache = new int[]{0};
        evaluate(animatable, readExpr, s -> cache[0] = Math.round(toFloat(s)));
        return new LiveOption<>(title, description, () -> cache[0], v -> {
            int idx = Math.max(0, Math.min(writeExprs.length - 1, v));
            cache[0] = idx;
            execute(animatable, readExpr, writeExprs[idx]);
        });
    }

    private static float toFloat(String s) {
        if (s == null || "null".equals(s)) return 0.0f;
        if (NumberUtils.isParsable(s)) return Float.parseFloat(s);
        Boolean b = BooleanUtils.toBooleanObject(s);
        return b != null && b ? 1.0f : 0.0f;
    }

    /**
     * 排一次异步求值读出当前值（首帧缓存起点是 0/false）。
     *
     * <p>为什么首帧不做同步读：{@code HostAnimatable#getPropertyGetter()} 只暴露
     * {@code HostAnimationProcessor.typedVariables()}，那是 core codedCollection 的变量表；而
     * {@code v.roaming.*} 存在处理器的 {@code adhocVariables} 里，要等一次真实 core step
     * （{@code pendingRoamingSync} 生效）才会进 codedCollection。GUI 打开时直接在渲染线程上
     * 强制跑一次 core 同步，等于跨线程改 core 变量表，风险高于收益，所以保持现状：读值在
     * 下一次求值后回到正确值（写入方向已经由 {@link #applyPendingNow} 同步生效）。</p>
     */
    private static void evaluate(HostAnimatable<?> animatable, String expr, Consumer<String> consumer) {
        HostMolangScript script = HostMolangRegistry.parseExpression(expr);
        if (!script.parsedSuccessfully()) {
            YesSteveModel.LOGGER.error("Failed to parse Molang expression '{}': {}", expr, script.failure());
            return;
        }
        animatable.executeExpression(script, true, false, consumer);
    }

    private static void execute(HostAnimatable<?> animatable, String control, String expr) {
        HostMolangScript script = HostMolangRegistry.parseExpression(expr);
        if (!script.parsedSuccessfully()) {
            YesSteveModel.LOGGER.error("Failed to parse Molang expression '{}': {}", expr, script.failure());
            return;
        }
        ClientMotionSources.beginEdit(animatable);
        com.micaftic.morpher.cloud.client.CloudEntityMotionSync.rememberSetting(animatable, control, expr);
        animatable.executeExpression(script, true, false, null);
        boolean roamingOnly = HostMolangRegistry.isRoamingVariableAssignment(expr);
        if (!roamingOnly) {
            ClientMotionSources.expression(animatable, expr, java.util.List.of());
        }
        // 旧内核（2.3.x geckolib）是「写变量立即生效」；2.4 的 HostAnimationProcessor.execute 只把
        // 表达式排进 pendingExpressions，等下一次动画求值才执行。模型设置屏打开时游戏通常是暂停的
        // （单机）或该模型本帧不再求值，于是部件开关点了没反应、"模型设置里看不到部件变化"。
        // 这里在写入后同步跑一次该 animatable 的求值，把队列里的赋值立刻落进变量表。
        applyPendingNow(animatable);
        persistLocalSetting(animatable, control, expr, roamingOnly);
    }

    public static void flushPending(HostAnimatable<?> animatable) {
        applyPendingNow(animatable);
    }

    private static void persistLocalSetting(HostAnimatable<?> animatable, String control, String expr, boolean roamingOnly) {
        if (!(animatable instanceof com.micaftic.morpher.capability.PlayerCapability cap) || !cap.isLocalPlayerModel()) {
            return;
        }
        String modelId = cap.getLocalSettingsModelId();
        if (modelId == null || modelId.isBlank()) {
            return;
        }
        if (!roamingOnly) {
            com.micaftic.morpher.util.LocalModelSettingsStore.saveControl(modelId, control, expr);
        }
        cap.flushLocalSettingsChanges();
    }

    /**
     * Applies the just-queued variable assignment without waiting for the next animation tick.
     *
     * <p>Only used by GUI config forms (a user click), so one extra evaluation per interaction is
     * acceptable; failures are swallowed so a model that is not ready can never break the screen.</p>
     */
    private static void applyPendingNow(HostAnimatable<?> animatable) {
        try {
            if (animatable.lastTick >= 0.0f && animatable.entity != null) {
                int tickCount = animatable instanceof com.micaftic.morpher.client.entity.IPreviewAnimatable
                        ? com.micaftic.morpher.client.event.ClientTickEvent.getTickCount()
                        : animatable.entity.tickCount;
                float livePartialTick = animatable.lastTick - tickCount;
                if (Float.isFinite(livePartialTick) && livePartialTick > 0.0f && livePartialTick <= 1.0f) {
                    animatable.processAnimation(livePartialTick);
                    return;
                }
            }
            animatable.processAnimation(0.0f);
        } catch (Throwable ignored) {
            // Model not ready / preview not initialised: the queued expression still runs on the next tick.
        }
    }

}
