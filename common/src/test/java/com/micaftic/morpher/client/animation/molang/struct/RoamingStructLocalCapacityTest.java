package com.micaftic.morpher.client.animation.molang.struct;

import com.micaftic.morpher.client.render.BoneIds;
import dev.spm.core.scene.MolangValue;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地 {@code v.roaming.*} 变量表不设名字上限。
 *
 * <p>依据：原版 YSM {@code MAX_ROAMING_VARIABLES=64} 只用于网络报文校验（{@code ProtocolLimits}），
 * 本地 {@code MolangMemory} 的 {@code scopedMap} 没有上限。临战爱丽丝这类模型引用 154 个
 * {@code v.roaming.*}，旧逻辑在 64 个名字之后静默丢弃新名字（脚本写入 / GUI 写入都不落地），
 * 表现就是「待机、部件切换点了没反应 / 切了又变回去」。</p>
 */
class RoamingStructLocalCapacityTest {

    private static final int NAMES = 100;

    @Test
    void appliesEveryRoamingAssignmentBeyondThePublishWindow() {
        RoamingStruct struct = new RoamingStruct(7, null);

        struct.applyMolangDiff(structOf(NAMES));

        for (int i = 0; i < NAMES; i++) {
            assertEquals(i, struct.getFloat(name(i)), 0.001f, "v.roaming." + name(i) + " must reach the local table");
        }
        assertEquals(NAMES, struct.toMolangStruct().fields().size(),
                "the struct handed back to spm-core must carry every name, not just the first 64");
    }

    @Test
    void recordsEveryChangeForPersistenceAndSync() {
        RoamingStruct struct = new RoamingStruct(7, null);

        struct.applyMolangDiff(structOf(NAMES));

        assertTrue(struct.hasPendingChanges(), "a write past the 64th name must still be queued for persistence");
        RoamingSyncBatch batch = struct.consumePendingBoneData();
        assertEquals(NAMES, batch.changedVariables().size(),
                "every assignment must reach the delta batch that feeds LocalModelSettingsStore and motion sync");
    }

    @Test
    void keepsUpdatingExistingNamesBeyondThePublishWindow() {
        RoamingStruct struct = new RoamingStruct(7, null);
        struct.applyMolangDiff(structOf(NAMES));
        struct.consumePendingBoneData();

        struct.putProperty(BoneIds.id(name(70)), 42f);

        assertEquals(42f, struct.getProperty(BoneIds.id(name(70))), 0.001f);
        assertTrue(struct.hasPendingChanges(),
                "updating an existing name past the 64th must still be queued (it was silently dropped before)");
        assertEquals(1, struct.consumePendingBoneData().changedVariables().size());
    }

    @Test
    void seedsFromAServerSnapshotWithMoreThanTheWindow() {
        Int2FloatOpenHashMap seed = new Int2FloatOpenHashMap();
        for (int i = 0; i < NAMES; i++) {
            seed.put(BoneIds.id(name(i)), i);
        }
        RoamingStruct struct = RoamingStruct.readOnly(seed);
        // 镜像整张服务端表不丢名字；只有真正要「发布」的快照才被 64 项窗口裁剪。
        assertEquals(NAMES, struct.toMolangStruct().fields().size(),
                "a local mirror of a server table must not lose names");
        assertEquals(RoamingPublishWindow.LIMIT, struct.snapshotNumbers(NAMES).size(),
                "the publish snapshot stays inside the wire window");
    }

    private static MolangValue structOf(int count) {
        Map<String, MolangValue> fields = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            fields.put(name(i), MolangValue.number(i));
        }
        return MolangValue.struct(fields);
    }

    private static String name(int index) {
        return "var" + index;
    }
}
