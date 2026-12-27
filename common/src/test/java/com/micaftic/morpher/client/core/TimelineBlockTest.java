package com.micaftic.morpher.client.core;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TimelineBlockTest {
    @Test void insertsImplicitProductOnlyOutsideNamesAndStrings() {
        assertEquals("-1.5*(ysm.speed)+math.atan2(1,2)+q.test('2(x)')",
                HostAnimationAssets.normalizeLegacyMolang("-1.5(ysm.speed)+math.atan2(1,2)+q.test('2(x)')"));
    }

    @Test void foldsOnlyConstantOffsets() {
        assertEquals(-131.0, HostAnimationAssets.constantChannel("-(131+0)").doubleValue());
        assertEquals(120.0, HostAnimationAssets.constantChannel("(math.pow(10,2)+20)").doubleValue());
        org.junit.jupiter.api.Assertions.assertNull(HostAnimationAssets.constantChannel("v.x+1"));
        org.junit.jupiter.api.Assertions.assertNull(HostAnimationAssets.constantChannel("math.random(0,1)"));
    }

    @Test void joinsOnlyCompleteBlocks() {
        var parts = List.of("v.a?{", "v.b?{v.x=1;};", "}:0;", "ysm.test('{');", "v.c?{", "v.d=1;");
        assertEquals(List.of("v.a?{\nv.b?{v.x=1;};\n}:0;", "ysm.test('{');", "v.c?{", "v.d=1;"),
                HostAnimationAssets.joinTimelineBlocks(parts));
    }
}
