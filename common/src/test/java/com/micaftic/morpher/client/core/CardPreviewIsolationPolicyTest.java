package com.micaftic.morpher.client.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CardPreviewIsolationPolicyTest {
    @Test
    void lightCardsAnimateByDefaultAndCanOptOut() {
        String previous = System.getProperty(CardPreviewIsolationPolicy.LIVE_PREVIEW_PROPERTY);
        System.clearProperty(CardPreviewIsolationPolicy.LIVE_PREVIEW_PROPERTY);
        try {
            assertTrue(CardPreviewIsolationPolicy.liveCardPreviewAllowed(100));
            System.setProperty(CardPreviewIsolationPolicy.LIVE_PREVIEW_PROPERTY, "false");
            assertFalse(CardPreviewIsolationPolicy.liveCardPreviewAllowed(100));
            assertFalse(CardPreviewIsolationPolicy.largeAuthoredPreviewAllowed(3976, true, "123456", false));
            System.setProperty(CardPreviewIsolationPolicy.LIVE_PREVIEW_PROPERTY, "true");
            assertTrue(CardPreviewIsolationPolicy.largeAuthoredPreviewAllowed(3976, true, "123456", false));
            assertFalse(CardPreviewIsolationPolicy.largeAuthoredPreviewAllowed(3976, false, "123456", false));
            assertFalse(CardPreviewIsolationPolicy.largeAuthoredPreviewAllowed(3976, true, "", false));
            assertFalse(CardPreviewIsolationPolicy.largeAuthoredPreviewAllowed(4097, true, "gui", false));
            assertTrue(CardPreviewIsolationPolicy.largeAuthoredPreviewAllowed(6409, true, "gui", true));
            assertTrue(CardPreviewIsolationPolicy.liveCardPreviewAllowed(645), "light skeleton may opt back in");
            assertFalse(CardPreviewIsolationPolicy.liveCardPreviewAllowed(6_409), "heavy skeletal mesh stays static");
        } finally {
            if (previous == null) {
                System.clearProperty(CardPreviewIsolationPolicy.LIVE_PREVIEW_PROPERTY);
            } else {
                System.setProperty(CardPreviewIsolationPolicy.LIVE_PREVIEW_PROPERTY, previous);
            }
        }
    }

}
