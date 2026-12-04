package io.github.jcrump97.promptdroid.engine

/** Where the suggestion row sits next to the field being typed in. */
object OverlayPlacement {
    /** The gap the row has always kept from the field. */
    const val DEFAULT_GAP_DP = 4
    const val MIN_GAP_DP = 0
    const val MAX_GAP_DP = 200

    /** The height the row was always placed by: one 40 dp chip plus its 4 dp padding above and below. */
    const val MIN_ROW_HEIGHT_DP = 48

    /**
     * The height to place the row by: its [measuredPx] height once its chips are laid out, which grows
     * with the system font size, but never less than [MIN_ROW_HEIGHT_DP]. [density] is pixels per dp.
     */
    fun rowHeightPx(measuredPx: Int, density: Float): Int = maxOf((MIN_ROW_HEIGHT_DP * density).toInt(), measuredPx)

    /** [gapDp] brought into the range Settings offers, so a hand-edited backup can't push the row far off. */
    fun clampGapDp(gapDp: Int): Int = gapDp.coerceIn(MIN_GAP_DP, MAX_GAP_DP)

    /**
     * The row's top edge, in screen pixels.
     *
     * [SuggestionPosition.AUTO] goes above the field when the row fits below [topMarginPx] (the status
     * bar), else below it. [SuggestionPosition.ABOVE] and [SuggestionPosition.BELOW] always go that side.
     * The row is [gapDp] (in dp, clamped by [clampGapDp]) from the field's edge, then kept fully on a
     * screen [screenHeight] pixels tall. [density] is pixels per dp.
     */
    fun rowTop(
        fieldTop: Int,
        fieldBottom: Int,
        rowHeight: Int,
        screenHeight: Int,
        topMarginPx: Int,
        density: Float,
        position: SuggestionPosition,
        gapDp: Int,
    ): Int {
        val gap = (clampGapDp(gapDp) * density).toInt()
        val above = fieldTop - rowHeight - gap
        val below = fieldBottom + gap
        val top = when (position) {
            SuggestionPosition.AUTO -> if (above > topMarginPx) above else below
            SuggestionPosition.ABOVE -> above
            SuggestionPosition.BELOW -> below
        }
        return top.coerceIn(0, (screenHeight - rowHeight).coerceAtLeast(0))
    }
}
