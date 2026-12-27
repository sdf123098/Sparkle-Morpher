package com.micaftic.morpher.client.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * 图标撞车的断言式检查：图集里 REFRESH / RELOAD 画的是同一个环形箭头，
 * 曾经并排出现在资源站工具栏（刷新 / 重试缩略图）。这条测试保证二者不会再指回同一格，
 * 也顺便保证这条自检本身可以重复调用（首帧之后每次渲染都会走一次）。
 */
class IconAssignmentTest {
    @Test
    void resourceToolbarNeverDrawsTwoIdenticalRingArrows() {
        assertDoesNotThrow(ModernPlayerModelScreen::verifyResourceToolIcons);
        assertDoesNotThrow(ModernPlayerModelScreen::verifyResourceToolIcons);
    }
}
