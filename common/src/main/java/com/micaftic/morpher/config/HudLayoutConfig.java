package com.micaftic.morpher.config;

import com.micaftic.morpher.core.api.config.ConfigSpecBuilder;
import com.micaftic.morpher.core.api.config.ConfigValue;

/**
 * 经典 HUD 的无级布局配置（横向/纵向位置 + 缩放 + yaw 朝向）。
 *
 * <p>通用布局编辑器（{@code client.gui.HudLayoutScreen}）以本对象为读写目标。
 */
public final class HudLayoutConfig {

    public final ConfigValue<Integer> posX;
    public final ConfigValue<Integer> posY;
    public final ConfigValue<Double> scale;
    public final ConfigValue<Double> yawOffset;

    private HudLayoutConfig(ConfigValue<Integer> posX, ConfigValue<Integer> posY,
                            ConfigValue<Double> scale, ConfigValue<Double> yawOffset) {
        this.posX = posX;
        this.posY = posY;
        this.scale = scale;
        this.yawOffset = yawOffset;
    }

    /**
     * 用统一键名前缀定义一组布局键。空前缀保持旧键名（PlayerPosX/...）不变，
     * 以兼容既有配置文件。
     */
    public static HudLayoutConfig define(ConfigSpecBuilder builder, String keyPrefix,
                                         int defaultX, int defaultY, double defaultScale, double defaultYaw) {
        return new HudLayoutConfig(
                builder.defineInRange(keyPrefix + "PlayerPosX", defaultX, -Integer.MAX_VALUE, Integer.MAX_VALUE),
                builder.defineInRange(keyPrefix + "PlayerPosY", defaultY, -Integer.MAX_VALUE, Integer.MAX_VALUE),
                builder.defineInRange(keyPrefix + "PlayerScale", defaultScale, 8.0d, 360.0d),
                builder.defineInRange(keyPrefix + "PlayerYawOffset", defaultYaw, -Double.MAX_VALUE, Double.MAX_VALUE));
    }

    public int getX() {
        return posX.get();
    }

    public int getY() {
        return posY.get();
    }

    public float getScale() {
        return scale.get().floatValue();
    }

    public float getYaw() {
        return yawOffset.get().floatValue();
    }

    public void set(int x, int y, float scale, float yaw) {
        posX.set(x);
        posY.set(y);
        this.scale.set((double) scale);
        yawOffset.set((double) yaw);
    }

    public void save() {
        posX.save();
        posY.save();
        scale.save();
        yawOffset.save();
    }
}
