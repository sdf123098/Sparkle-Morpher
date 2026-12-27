package com.micaftic.morpher.client.core;

import com.micaftic.morpher.resource.pojo.RawYsmModel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ControllerCacheTest {
    @Test void reuseIsScopedToLibraryAndMode() {
        var skeleton = HostAnimationAssets.buildSkeleton(null);
        var bind = HostAnimationAssets.buildBindPose(null);
        var library = HostAnimationAssets.compileLibrary("ysm:first", List.of(), skeleton, bind);
        var other = HostAnimationAssets.compileLibrary("ysm:second", List.of(), skeleton, bind);
        var raw = new RawYsmModel.RawAnimationController();
        raw.animationName = "controller.animation.test";
        var state = new RawYsmModel.RawControllerState();
        state.name = "default";
        raw.states.add(state);
        var spec = new HostAnimationAssets.ControllerSpec(raw.animationName, "default", Map.of(), raw);
        var first = spec.compile(library);
        assertNotNull(first);
        assertSame(first, spec.compile(library, false));
        var merged = spec.compile(library, true);
        assertNotNull(merged);
        assertNotSame(first, merged);
        var second = spec.compile(other);
        assertNotNull(second);
        assertNotSame(first, second);
        assertSame(first, spec.compile(library));
    }
}
