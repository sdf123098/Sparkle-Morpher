package com.micaftic.morpher.client.animation.molang.struct;

import com.micaftic.morpher.YesSteveModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code v.roaming.*} 走出进程（网络报文 / 云端运动快照）时的变量窗口：最多 64 个名字。
 *
 * <p>上限依据：原版 YSM 的 {@code MAX_ROAMING_VARIABLES=64} 只用于<b>网络报文校验</b>
 * （{@code ProtocolLimits}），本地 {@code MolangMemory} 的作用域表（{@code scopedMap}）没有名字上限。
 * 因此本项目同样把 64 放在这一层执行：本地 {@link RoamingStruct} 不再按名字数拒绝写入，
 * 只有 Peer 报文（{@code PeerMotion}）、云端报文（{@code CloudPlayerMotion}）这类发布点才截断。</p>
 *
 * <p>截断必须可观测（仓库「降级必须可观测」规范）：</p>
 * <ul>
 *   <li>截断按名字字典序进行，与 {@code PeerMotion} 的报文编码顺序一致，重启后留下的仍是同一批名字；</li>
 *   <li>每个通道只记录一次 WARN，避免每帧刷日志；{@link #truncatedChannels()} 保留可见的记录点，
 *       测试通过可注入的 {@link Recorder} 断言，不需要解析日志文本。</li>
 * </ul>
 */
public final class RoamingPublishWindow {

    /** 发布窗口上限；与 {@link RoamingStruct#MAX_VARS} 是同一个数值，含义只限「发布」，不是本地容量。 */
    public static final int LIMIT = RoamingStruct.MAX_VARS;

    /** 降级记录点；默认写 WARN，测试可注入收集器。 */
    public interface Recorder {
        void truncated(String channel, int requested, int kept);
    }

    private static final Recorder LOG_RECORDER = (channel, requested, kept) ->
            YesSteveModel.LOGGER.warn("[SM] roaming publish window truncated: {} kept {} of {} variables ({} dropped)",
                    channel, kept, requested, requested - kept);

    /** channel -> 该通道记录过的最大丢弃数量（可见，供测试断言）。 */
    private static final Map<String, Integer> TRUNCATED = new ConcurrentHashMap<>();

    private static volatile Recorder recorder = LOG_RECORDER;

    private RoamingPublishWindow() {
    }

    /** 替换降级记录点；传 {@code null} 恢复默认（WARN）。 */
    public static void setRecorder(Recorder next) {
        recorder = next == null ? LOG_RECORDER : next;
    }

    /** 测试用：恢复默认记录点并清空可见记录。 */
    public static void resetForTests() {
        recorder = LOG_RECORDER;
        TRUNCATED.clear();
    }

    /** 已记录过截断的通道，以及该通道记录到的最大丢弃数量（只读快照）。 */
    public static Map<String, Integer> truncatedChannels() {
        return Map.copyOf(TRUNCATED);
    }

    public static boolean wasTruncated(String channel) {
        return TRUNCATED.containsKey(channel);
    }

    public static int droppedFor(String channel) {
        return TRUNCATED.getOrDefault(channel, 0);
    }

    /**
     * 把一份待发布的变量表截断到窗口内（≤ {@link #LIMIT}）。
     *
     * <p>未超限时原样返回同一个 Map，不产生额外拷贝；超限时按名字字典序<b>保留前 64 个</b>，
     * 并通过 {@link Recorder} 记录一次。</p>
     */
    public static Map<String, Float> trim(String channel, Map<String, Float> values) {
        if (values == null) {
            return Map.of();
        }
        if (values.size() <= LIMIT) {
            return values;
        }
        List<String> names = new ArrayList<>(values.keySet());
        Collections.sort(names);
        Map<String, Float> kept = new LinkedHashMap<>(LIMIT * 2);
        for (int i = 0; i < LIMIT; i++) {
            String name = names.get(i);
            kept.put(name, values.get(name));
        }
        note(channel, values.size(), LIMIT);
        return kept;
    }

    /**
     * 累计型发布点（名字逐次并入一个长期 Map，例如 {@code PeerMotionSync}）已经做过自己的取舍时，
     * 用这个入口记录降级，避免「静默丢弃」。
     */
    public static void note(String channel, int requested, int kept) {
        if (requested <= kept) {
            return;
        }
        int dropped = requested - kept;
        Integer previous = TRUNCATED.putIfAbsent(channel, dropped);
        if (previous != null) {
            // 同一通道已经记过 WARN；只把可见的丢弃数量更新成观察到的最大值。
            TRUNCATED.put(channel, Math.max(previous, dropped));
            return;
        }
        try {
            recorder.truncated(channel, requested, kept);
        } catch (Throwable ignored) {
            // 记录点自身绝不能影响发布路径。
        }
    }
}
