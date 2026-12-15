package com.micaftic.morpher.client.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link HostMolangRegistry#isRoamingVariableAssignment(String)} 的 peer 同步判定。
 *
 * <p>语义基准：原版 YSM {@code CustomMolangParser.hasOnlyRoamingAssignment}
 * （{@code .sources/OhMyYesSteveModel-reference/src/main/java/com/elfmcys/ysm/client/animation/molang/CustomMolangParser.java:75-77}）
 * 要求整段表达式**全部语句**都是 roaming 赋值才跳过发布。</p>
 */
final class HostMolangRoamingAssignmentTest {

    @Test void singleRoamingAssignmentIsRoamingOnly() {
        assertTrue(HostMolangRegistry.isRoamingVariableAssignment("v.roaming.a = 1;"));
    }

    @Test void multiplePureRoamingStatementsAreRoamingOnly() {
        assertTrue(HostMolangRegistry.isRoamingVariableAssignment("v.roaming.a = 1; v.roaming.b = 2;"));
        // 结尾没有分号也要认
        assertTrue(HostMolangRegistry.isRoamingVariableAssignment("v.roaming.a = 1;v.roaming.b = q.life_time"));
        // 长短表记与大小写：与原版一样不区分大小写
        assertTrue(HostMolangRegistry.isRoamingVariableAssignment("variable.roaming.a = 1; V.Roaming.B = 2;"));
    }

    @Test void mixedStatementsAreNotRoamingOnlySoTheyPublish() {
        // 混入普通变量赋值：非 roaming 部分必须照旧发布
        assertFalse(HostMolangRegistry.isRoamingVariableAssignment("v.roaming.a = 1; v.other = 2;"));
        // 混入命令
        assertFalse(HostMolangRegistry.isRoamingVariableAssignment("v.roaming.a = 1; /say hi"));
        // roaming 赋值的值里带表达式本身没问题，但同一段里出现非赋值语句就不再是纯 roaming
        assertFalse(HostMolangRegistry.isRoamingVariableAssignment("math.sin(v.roaming.a); v.roaming.b = 2;"));
        // 纯非 roaming 段落
        assertFalse(HostMolangRegistry.isRoamingVariableAssignment("v.other = 1;"));
    }

    @Test void emptyOrBlankIsNotRoamingOnly() {
        assertFalse(HostMolangRegistry.isRoamingVariableAssignment(null));
        assertFalse(HostMolangRegistry.isRoamingVariableAssignment(""));
        assertFalse(HostMolangRegistry.isRoamingVariableAssignment("   "));
        assertFalse(HostMolangRegistry.isRoamingVariableAssignment(";;;"));
    }
}
