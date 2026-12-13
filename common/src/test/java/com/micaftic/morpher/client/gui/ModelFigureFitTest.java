package com.micaftic.morpher.client.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression for "the default model's head/shoulders are clipped by the card's top edge".
 *
 * <p>Root cause pinned here: the card used one fixed ratio ({@code coverH * 0.43}, i.e. "the model is at
 * most ~2.33 blocks tall") for every model, with the feet pinned 2 px above the cover bottom. The built-in
 * {@code default} model's rendered bind-pose extent reaches 2.62 blocks, so {@code 2.62 * 0.43 = 1.13} of
 * the cover height — 13% of the figure sat outside the card. {@link ModelFigureFit} fits by the measured
 * extent instead, which both keeps tall models whole and leaves the 8% safety margin.</p>
 */
class ModelFigureFitTest {

    /** A 60 px wide, 100 px tall figure box: a typical card cover once CARD_RADIUS is removed. */
    private static final int LEFT = 10;
    private static final int TOP = 20;
    private static final int RIGHT = 70;
    private static final int BOTTOM = 120;

    private static final float MARGIN = ModelPickerLayout.CARD_FIGURE_MARGIN;

    /** Steve-ish body: 1.0 blocks wide, feet at 0, head top at 1.8. */
    private static final ModelFigureFit.Bounds STEVE = new ModelFigureFit.Bounds(-0.5f, 0.5f, 0.0f, 1.8f);

    /** The built-in default model as measured from its baked geometry (see ModelFigureFit docs). */
    private static final ModelFigureFit.Bounds DEFAULT_MODEL =
            new ModelFigureFit.Bounds(-1.43f, 1.43f, 0.0f, 2.62f);

    /** A 3.5-block "big" YSM model with a cape behind it. */
    private static final ModelFigureFit.Bounds BIG = new ModelFigureFit.Bounds(-1.0f, 1.0f, 0.0f, 3.5f);

    @Test
    void aTallModelIsFullyInsideTheCardInsteadOfClipped() {
        ModelFigureFit.View view = ModelFigureFit.fit(LEFT, TOP, RIGHT, BOTTOM, DEFAULT_MODEL);
        assertNotNull(view);
        assertFigureFits(view, DEFAULT_MODEL);
    }

    @Test
    void everyBodyTypeFitsTheSameBox() {
        for (ModelFigureFit.Bounds bounds : new ModelFigureFit.Bounds[]{STEVE, DEFAULT_MODEL, BIG}) {
            ModelFigureFit.View view = ModelFigureFit.fit(LEFT, TOP, RIGHT, BOTTOM, bounds);
            assertNotNull(view);
            assertFigureFits(view, bounds);
            // ... and it must still fill the box: the usable height is 100 * 0.84 = 84 px.
            float renderedHeight = bounds.height() * view.scale();
            assertEquals(100 * (1 - 2 * MARGIN), renderedHeight, 0.01f, "the figure must fill the usable height");
        }
    }

    @Test
    void theOldFixedRatioWouldHaveOverflowedTheCard() {
        // Documents the bug: 2.62 blocks * 0.43 lands the figure above the cover top by ~13%.
        float oldScale = ModelPickerLayout.figureScale(BOTTOM - TOP);
        float oldOriginY = BOTTOM - 1.0f;
        float oldTop = oldOriginY - DEFAULT_MODEL.height() * oldScale;
        assertTrue(oldTop < TOP, "the old ratio pushed the head " + (TOP - oldTop) + "px above the cover");
    }

    @Test
    void aShortModelIsNotShrunkTowardTheBottom() {
        ModelFigureFit.Bounds chibi = new ModelFigureFit.Bounds(-0.4f, 0.4f, 0.0f, 1.2f);
        ModelFigureFit.View view = ModelFigureFit.fit(LEFT, TOP, RIGHT, BOTTOM, chibi);
        assertNotNull(view);
        // Fit, not the legacy ratio: 100 * 0.84 / 1.2 = 70 px/block versus the old 43.
        assertTrue(view.scale() > ModelPickerLayout.figureScale(BOTTOM - TOP) * 1.4f,
                "a short model should be scaled up to the card, not left small");
        assertFigureFits(view, chibi);
    }

    @Test
    void armAndCapeOverflowIsFramedAsAPortraitButShrinksWithTheFit() {
        // A 2.6-block-wide body over a 2.6-block-tall body: the card is a portrait, so the forearms stay
        // cropped (the old fixed ratio cropped ~50% of them), but the height fit must still be honoured and
        // the rendered width must be smaller than what the legacy ratio produced.
        ModelFigureFit.Bounds broad = new ModelFigureFit.Bounds(-1.3f, 1.3f, 0.0f, 2.6f);
        ModelFigureFit.View view = ModelFigureFit.fit(LEFT, TOP, RIGHT, BOTTOM, broad);
        assertNotNull(view);
        assertEquals(100 * (1 - 2 * MARGIN), broad.height() * view.scale(), 0.01f);
        float oldWidth = broad.width() * ModelPickerLayout.figureScale(BOTTOM - TOP);
        assertTrue(broad.width() * view.scale() < oldWidth,
                "the fitted figure must overflow the card less than the old fixed ratio");
    }

    @Test
    void theModelIsCentredOnItsOwnExtentNotOnTheSkeletonOrigin() {
        // Asymmetric hair: the bbox centre is +0.4 blocks, so the origin must shift left of the box centre.
        ModelFigureFit.Bounds asymmetric = new ModelFigureFit.Bounds(-0.6f, 1.4f, 0.0f, 2.0f);
        ModelFigureFit.View view = ModelFigureFit.fit(LEFT, TOP, RIGHT, BOTTOM, asymmetric);
        assertNotNull(view);
        float boxCentre = (LEFT + RIGHT) * 0.5f;
        assertTrue(view.originX() > boxCentre, "origin compensates for the off-centre bbox");
        float renderedCentre = view.originX() - asymmetric.centerX() * view.scale();
        assertEquals(boxCentre, renderedCentre, 0.01f);
    }

    @Test
    void unusableInputsFallBackToTheLegacyRatio() {
        assertNull(ModelFigureFit.fit(LEFT, TOP, RIGHT, BOTTOM, ModelFigureFit.Bounds.NONE));
        assertNull(ModelFigureFit.fit(LEFT, TOP, RIGHT, BOTTOM, null));
        // Degenerate box (a collapsed card at tiny GUI scale) must not divide by zero.
        assertNull(ModelFigureFit.fit(0, 0, 1, 1, STEVE));
        // A zero-height bbox is not measurable.
        assertNull(ModelFigureFit.fit(LEFT, TOP, RIGHT, BOTTOM, new ModelFigureFit.Bounds(-1f, 1f, 0f, 0f)));
    }

    /** Assert the whole bbox lands inside the box minus the safety margin on every side. */
    private static void assertFigureFits(ModelFigureFit.View view, ModelFigureFit.Bounds bounds) {
        float marginX = (RIGHT - LEFT) * MARGIN;
        float marginY = (BOTTOM - TOP) * MARGIN;
        float screenTop = view.originY() - bounds.maxY() * view.scale();
        float screenBottom = view.originY() - bounds.minY() * view.scale();
        float screenLeft = view.originX() - bounds.maxX() * view.scale();
        float screenRight = view.originX() - bounds.minX() * view.scale();
        assertTrue(screenTop >= TOP + marginY - 0.01f,
                "model top " + screenTop + " must stay below the top margin " + (TOP + marginY));
        assertTrue(screenBottom <= BOTTOM - marginY + 0.01f,
                "model bottom " + screenBottom + " must stay above the bottom margin " + (BOTTOM - marginY));
        if (bounds.width() * view.scale() <= (RIGHT - LEFT) * (1 - 2 * MARGIN)) {
            assertTrue(screenLeft >= LEFT + marginX - 0.01f, "model left " + screenLeft + " inside margin");
            assertTrue(screenRight <= RIGHT - marginX + 0.01f, "model right " + screenRight + " inside margin");
        }
    }
}
