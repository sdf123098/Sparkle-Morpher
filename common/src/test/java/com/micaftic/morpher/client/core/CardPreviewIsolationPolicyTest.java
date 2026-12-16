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
            System.setProperty(CardPreviewIsolationPolicy.LIVE_PREVIEW_PROPERTY, "true");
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
