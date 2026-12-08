package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayPlacementTest {
    private val density = 2.75f
    private fun dp(v: Int) = (v * density).toInt()
    private val rowHeight = dp(48)
    private val screen = 2400
    private val topMargin = dp(24)

    private fun top(fieldTop: Int, fieldBottom: Int, position: SuggestionPosition, gapDp: Int, screenHeight: Int = screen) =
        OverlayPlacement.rowTop(fieldTop, fieldBottom, rowHeight, screenHeight, topMargin, density, position, gapDp)

    /** The placement before the setting existed, copied from SuggestionOverlay. */
    private fun legacy(fieldTop: Int, fieldBottom: Int): Int =
        if (fieldTop - rowHeight - dp(4) > dp(24)) fieldTop - rowHeight - dp(4) else (fieldBottom + dp(4)).coerceAtMost(screen - rowHeight)

    @Test fun newSettingsDefaultToTodaysPlacement() {
        val s = Settings()
        assertEquals(SuggestionPosition.AUTO, s.suggestionPosition)
        assertEquals(4, s.suggestionGapDp)
    }

    @Test fun theDefaultPlacesTheRowWhereItAlwaysWent() {
        val s = Settings()
        for (fieldTop in 0..screen step 37) {
            for (height in listOf(0, 60, 150, 400, 1200)) {
                val fieldBottom = (fieldTop + height).coerceAtMost(screen)
                assertEquals(
                    "field $fieldTop..$fieldBottom",
                    legacy(fieldTop, fieldBottom),
                    top(fieldTop, fieldBottom, s.suggestionPosition, s.suggestionGapDp),
                )
            }
        }
    }

    @Test fun automaticGoesBelowWhenThereIsNoRoomAbove() {
        assertEquals(1000 - rowHeight - dp(40), top(1000, 1150, SuggestionPosition.AUTO, 40))
        assertEquals(200 + dp(40), top(150, 200, SuggestionPosition.AUTO, 40))
    }

    @Test fun aboveAndBelowKeepTheChosenDistanceFromTheField() {
        assertEquals(1000 - rowHeight - dp(60), top(1000, 1150, SuggestionPosition.ABOVE, 60))
        assertEquals(1150 + dp(60), top(1000, 1150, SuggestionPosition.BELOW, 60))
        assertEquals(1000 - rowHeight, top(1000, 1150, SuggestionPosition.ABOVE, 0))
        assertEquals(1150, top(1000, 1150, SuggestionPosition.BELOW, 0))
    }

    @Test fun theRowStaysOnScreen() {
        // Above a field near the top: pinned to the top edge rather than cut off.
        assertEquals(0, top(50, 200, SuggestionPosition.ABOVE, 100))
        // Below a field near the bottom: pinned to the bottom edge.
        assertEquals(screen - rowHeight, top(2200, 2350, SuggestionPosition.BELOW, 100))
        // A field already off screen.
        assertEquals(0, top(-500, -300, SuggestionPosition.AUTO, 4))
        assertEquals(screen - rowHeight, top(screen + 100, screen + 200, SuggestionPosition.AUTO, 4))
        // A screen shorter than the row.
        assertEquals(0, top(10, 20, SuggestionPosition.BELOW, 4, screenHeight = rowHeight / 2))
    }

    @Test fun anOutOfRangeDistanceIsClamped() {
        assertEquals(OverlayPlacement.MAX_GAP_DP, OverlayPlacement.clampGapDp(10_000))
        assertEquals(OverlayPlacement.MIN_GAP_DP, OverlayPlacement.clampGapDp(-50))
        assertEquals(36, OverlayPlacement.clampGapDp(36))
        assertEquals(1150 + dp(OverlayPlacement.MAX_GAP_DP), top(1000, 1150, SuggestionPosition.BELOW, 10_000))
        assertEquals(1150, top(1000, 1150, SuggestionPosition.BELOW, -50))
    }

    @Test fun aBackupKeepsThePlacementAndAnOlderOneGetsTheDefault() {
        val lib = Library(settings = Settings(suggestionPosition = SuggestionPosition.BELOW, suggestionGapDp = 64))
        assertEquals(lib.settings, BackupCodec.decode(BackupCodec.encode(lib), strictKeywords = true).settings)
        val older = """{"version":1,"folders":[],"snippets":[],"settings":{"expansionEnabled":true,"suggestionsEnabled":true,"suggestionMinChars":3}}"""
        assertEquals(Settings(suggestionMinChars = 3), BackupCodec.decode(older, strictKeywords = true).settings)
    }

    @Test fun aTallerRowFromALargerFontIsPlacedByItsRealHeight() {
        // A row measuring under 48 dp (a one-line chip) is placed by 48 dp, as before.
        assertEquals(rowHeight, OverlayPlacement.rowHeightPx(dp(40), density))
        val tall = dp(78)
        assertEquals(tall, OverlayPlacement.rowHeightPx(tall, density))
        val h = OverlayPlacement.rowHeightPx(tall, density)
        // Above: the row's bottom stays the chosen distance above the field.
        val above = OverlayPlacement.rowTop(1000, 1150, h, screen, topMargin, density, SuggestionPosition.ABOVE, 4)
        assertEquals(1000 - dp(4), above + h)
        // Below a field at the bottom: the whole row stays on screen.
        val below = OverlayPlacement.rowTop(2300, 2380, h, screen, topMargin, density, SuggestionPosition.BELOW, 4)
        assertEquals(screen, below + h)
    }
}
