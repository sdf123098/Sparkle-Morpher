package com.micaftic.morpher.client.animation.ribbon;

import com.micaftic.morpher.client.animation.AnimationTracker;
import com.micaftic.morpher.client.core.HostAnimatable;
import com.micaftic.morpher.client.core.HostAnimationAssets.ClipSpec;
import com.micaftic.morpher.client.entity.IPreviewAnimatable;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RibbonPhysicsBindingTest {
    private static class Owner extends HostAnimatable<Entity> {
        Owner() { super(null); }
        public int getRefreshRate() { return 60; }
        public ResourceLocation getTextureLocation() { return null; }
        public boolean isModelReady() { return true; }
        public float getHeightScale() { return 1; }
        public float getWidthScale() { return 1; }
        public ClipSpec getAnimation(String name) { return null; }
        public void registerAnimationControllers() {}
    }

    private static final class Preview extends Owner implements IPreviewAnimatable {
        public AnimationTracker getAnimationStateMachine() { throw new AssertionError(); }
        public void setCustomAnimationActive(boolean active) {}
    }

    @Test void solverFollowsWorldOwnerAndSpecIdentity() {
        var player = new Owner();
        var spec = RibbonFixtures.linneaLikeSpec();
        var runtime = RibbonPhysicsRuntime.bind(player, spec, null);
        assertNotNull(runtime);
        assertSame(runtime, RibbonPhysicsRuntime.bind(player, spec, runtime));
        assertNull(RibbonPhysicsRuntime.bind(new Preview(), spec, runtime));
        assertNull(RibbonPhysicsRuntime.bind(new Preview(), spec, null));
        assertNotSame(runtime, RibbonPhysicsRuntime.bind(new Owner(), spec, runtime));
        assertNotSame(runtime, RibbonPhysicsRuntime.bind(player, RibbonFixtures.linneaLikeSpec(), runtime));
    }
}
