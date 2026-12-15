package com.micaftic.morpher.capability;

import com.micaftic.morpher.client.animation.molang.struct.RoamingStruct;
import com.micaftic.morpher.client.entity.SpmProjectileEntity;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;

import org.jetbrains.annotations.Nullable;

import java.util.Optional;

@Environment(EnvType.CLIENT)
public class ProjectileCapability extends SpmProjectileEntity {

    public static Optional<ProjectileCapability> get(Entity entity) {
        return com.micaftic.morpher.capability.fabric.ProjectileCapabilityImpl.get(entity);
    }

    public static Optional<ProjectileCapability> get(Projectile projectile) {
        return com.micaftic.morpher.capability.fabric.ProjectileCapabilityImpl.get(projectile);
    }

    public static Optional<ProjectileCapability> getIfPresent(Entity entity) {
        return com.micaftic.morpher.capability.fabric.ProjectileCapabilityImpl.getIfPresent(entity);
    }

    public static Optional<ProjectileCapability> getIfPresent(Projectile projectile) {
        return com.micaftic.morpher.capability.fabric.ProjectileCapabilityImpl.getIfPresent(projectile);
    }

    public static boolean hasAny() {
        return com.micaftic.morpher.capability.fabric.ProjectileCapabilityImpl.hasAny();
    }

    @Nullable
    private RoamingStruct floatProperties;

    public ProjectileCapability(Projectile projectile) {
        super(projectile);
    }

    public void updateModelId(String str) {
        setModelId(str);
        markModelInitialized();
    }

    public void setFloatProperties(Int2FloatOpenHashMap int2FloatOpenHashMap) {
        if (int2FloatOpenHashMap != null) {
            this.floatProperties = RoamingStruct.readOnly(int2FloatOpenHashMap);
        } else {
            this.floatProperties = null;
        }
    }

    @Override
    public void setupAnim(float seekTime, boolean isFirstPerson) {
        super.setupAnim(seekTime, isFirstPerson);
        getEvaluationContext().setRoamingProperties(this.floatProperties);
    }
}
