package com.micaftic.morpher.client.animation.molang.struct;

import com.micaftic.morpher.client.render.BoneIds;
import dev.spm.core.scene.MolangValue;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Synchronized per-entity float variable container ({@code v.roaming.*}) with optional
 * delta change tracking and immutable snapshots for {@code spm-core}.
 *
 * <p>本地容量不设名字上限：原版 YSM 的 {@code MAX_ROAMING_VARIABLES=64} 只用于<b>网络报文校验</b>
 * （{@code ProtocolLimits}），本地 {@code MolangMemory} 的作用域表本身没有名字上限，脚本可以自由
 * 写入任意多个 {@code v.roaming.*}。因此这里的 {@link #putProperty} / {@link #applyMolangDiff}
 * 都不再按名字数拒绝写入（临战爱丽丝一类模型引用 154 个 {@code v.roaming.*}，超过 64 后旧逻辑会
 * 静默丢弃新名字，表现为「点了没反应 / 切了又变回去」）。</p>
 *
 * <p>64 只保留在对外发布这一层，见 {@link RoamingPublishWindow}（Peer 报文 / 云端报文 / 运动快照），
 * 那里截断是显式的并且会留 WARN。</p>
 */
public class RoamingStruct {

    /**
     * 对外发布（网络报文 / 云端运动快照）的变量名窗口；<b>不是</b>本地容量上限。
     * 本地写入不再受它约束，只在 {@link RoamingPublishWindow} 里执行。
     */
    public static final int MAX_VARS = 64;

    public static final int MAX_VAR_NAME_LENGTH = 32;

    private final Int2FloatOpenHashMap floatVars;

    private final IntOpenHashSet varNames;

    private final int modelHashId;

    private final boolean trackChanges;

    private RoamingSyncBatch pendingBoneData;

    private boolean dirty = false;

    private int revision = 0;

    public int revision() {
        return this.revision;
    }

    public RoamingStruct(int modelHashId, Int2FloatOpenHashMap floatVars) {
        this(modelHashId, floatVars, true);
    }

    private RoamingStruct(int modelHashId, Int2FloatOpenHashMap floatVars, boolean trackChanges) {
        this.pendingBoneData = new RoamingSyncBatch(modelHashId, 4);
        this.floatVars = floatVars == null ? new Int2FloatOpenHashMap() : floatVars;
        this.varNames = new IntOpenHashSet(this.floatVars.keySet());
        this.modelHashId = modelHashId;
        this.trackChanges = trackChanges;
    }

    public static RoamingStruct readOnly(Int2FloatOpenHashMap floatVars) {
        return new RoamingStruct(0, floatVars, false);
    }

    public float getProperty(int id) {
        return this.floatVars.get(id);
    }

    public float getFloat(String name) {
        return this.floatVars.get(BoneIds.id(name));
    }

    public void putProperty(int nameId, float value) {
        if (!Float.isFinite(value)) {
            value = 0.0f;
        }
        float previous = this.floatVars.put(nameId, value);
        if (Float.compare(value, previous) == 0 && this.varNames.contains(nameId)) {
            return;
        }
        this.varNames.add(nameId);
        this.revision++;
        // 本地变量表没有名字上限（原版 YSM 本地 MolangMemory 同样没有），所以这里不再按
        // varNames.size() 丢弃待同步项：早先超过 64 个名字后新写入不进 pendingBoneData，
        // 既不持久化也不同步，GUI 改动下一帧就被 core 快照覆盖回去（「切了又变回去」）。
        // 64 的截断只发生在发布点：RoamingPublishWindow。
        if (!this.trackChanges) {
            return;
        }
        this.pendingBoneData.changedVariables().put(nameId, value);
        this.dirty = true;
    }

    public void putProperty(int nameId, Object value) {
        putProperty(nameId, toFloat(value));
    }

    public void putFloat(String name, float value) {
        putProperty(BoneIds.id(name), value);
    }

    public boolean isWritable() {
        return this.trackChanges;
    }

    public void merge(Int2FloatMap values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        ObjectIterator<Int2FloatMap.Entry> it = values.int2FloatEntrySet().iterator();
        while (it.hasNext()) {
            Int2FloatMap.Entry entry = it.next();
            this.floatVars.put(entry.getIntKey(), entry.getFloatValue());
            this.varNames.add(entry.getIntKey());
        }
        this.revision++;
    }

    public boolean hasPendingChanges() {
        return this.dirty;
    }

    public RoamingSyncBatch consumePendingBoneData() {
        RoamingSyncBatch syncBatch = this.pendingBoneData;
        this.pendingBoneData = new RoamingSyncBatch(this.modelHashId, syncBatch.changedVariables().size());
        this.dirty = false;
        return syncBatch;
    }

    public void forEachVar(Consumer<String> consumer) {
        IntIterator it = this.varNames.iterator();
        while (it.hasNext()) {
            String str = BoneIds.name(it.nextInt());
            if (!str.isEmpty()) {
                consumer.accept(str);
            }
        }
    }

    /**
     * 取一份可发布的数值快照（供云端 / 运动快照使用）。
     *
     * <p>上限取调用方要求与 {@link RoamingPublishWindow#LIMIT} 的较小值：这个方法是「出进程」的一侧，
     * 报文侧最多接受 64 个名字。调用方要求更小（16 / 32）时按调用方要求裁剪，那属于调用方自己的
     * 预算，不算 64 窗口降级，因此只有真正的发布点（{@code RoamingPublishWindow.trim}）才记 WARN。</p>
     */
    public Map<String, Float> snapshotNumbers(int maxEntries) {
        int limit = Math.max(0, Math.min(maxEntries, RoamingPublishWindow.LIMIT));
        Map<String, Float> out = new LinkedHashMap<>();
        ObjectIterator<Int2FloatMap.Entry> it = this.floatVars.int2FloatEntrySet().iterator();
        while (it.hasNext() && out.size() < limit) {
            Int2FloatMap.Entry entry = it.next();
            String name = BoneIds.name(entry.getIntKey());
            float value = entry.getFloatValue();
            if (!name.isBlank() && name.length() <= MAX_VAR_NAME_LENGTH && Float.isFinite(value)) {
                out.put(name, value);
            }
        }
        return Map.copyOf(out);
    }

    public MolangValue.StructValue toMolangStruct() {
        if (this.floatVars.isEmpty()) {
            return MolangValue.struct(Map.of());
        }
        Map<String, MolangValue> fields = new LinkedHashMap<>(this.floatVars.size());
        ObjectIterator<Int2FloatMap.Entry> it = this.floatVars.int2FloatEntrySet().iterator();
        while (it.hasNext()) {
            Int2FloatMap.Entry entry = it.next();
            String name = BoneIds.name(entry.getIntKey());
            float value = entry.getFloatValue();
            if (!name.isBlank() && Float.isFinite(value)) {
                fields.put(name, MolangValue.number(value));
            }
        }
        return MolangValue.struct(fields);
    }

    /**
     * Applies the {@code roaming} struct produced by {@code spm-core} back onto this table.
     *
     * <p>不按名字数过滤：core 的变量表同样没有名字上限（原版 YSM 本地 {@code MolangMemory}
     * 的 {@code scopedMap} 也没有），早先 {@code varNames.size() < MAX_VARS} 的判断会让第 65 个
     * 之后的名字永远进不了本地表，而 {@code toMolangStruct()} 又把不带它们的旧快照写回 core，
     * 赋值被反复覆盖 —— 这正是「待机/部件切换没反应、切了又变回去」的直接原因。</p>
     */
    public void applyMolangDiff(MolangValue value) {
        if (!(value instanceof MolangValue.StructValue struct)) {
            return;
        }
        for (Map.Entry<String, MolangValue> entry : struct.fields().entrySet()) {
            String name = entry.getKey();
            if (name == null || name.isBlank() || name.length() > MAX_VAR_NAME_LENGTH) {
                continue;
            }
            float next = (float) entry.getValue().number();
            if (!Float.isFinite(next)) {
                continue;
            }
            int id = BoneIds.id(name);
            if (!this.floatVars.containsKey(id) || Float.compare(this.floatVars.get(id), next) != 0) {
                putProperty(id, next);
            }
        }
    }

    private static float toFloat(Object value) {
        if (value instanceof Number n) {
            float f = n.floatValue();
            return Float.isFinite(f) ? f : 0.0f;
        }
        if (value instanceof Boolean b) {
            return b ? 1.0f : 0.0f;
        }
        if (value instanceof MolangValue mv) {
            float f = (float) mv.number();
            return Float.isFinite(f) ? f : 0.0f;
        }
        return 0.0f;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("roaming{");
        boolean first = true;
        ObjectIterator<Int2FloatMap.Entry> it = this.floatVars.int2FloatEntrySet().iterator();
        while (it.hasNext()) {
            Int2FloatMap.Entry entry = it.next();
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(String.format("%s=%s", BoneIds.name(entry.getIntKey()), entry.getFloatValue()));
        }
        sb.append("}");
        return sb.toString();
    }
}
