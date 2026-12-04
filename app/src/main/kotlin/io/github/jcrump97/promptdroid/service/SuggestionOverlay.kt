package io.github.jcrump97.promptdroid.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.jcrump97.promptdroid.engine.OverlayPlacement
import io.github.jcrump97.promptdroid.engine.Suggestion
import io.github.jcrump97.promptdroid.engine.SuggestionPosition

/**
 * A small row of snippet suggestions shown just above (or below) the field being typed in, on the
 * side and at the distance chosen in Settings.
 * Drawn with plain views in an accessibility overlay window, so it needs no extra permission.
 */
class SuggestionOverlay(private val service: AccessibilityService) {

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: HorizontalScrollView? = null
    private var row: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null

    /** Whether the row is on screen. */
    val isShowing: Boolean get() = root?.isAttachedToWindow == true

    /** The window of the field the row is placed by, or -1 when the row isn't showing. */
    var anchorWindowId: Int = -1
        private set

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), service.resources.displayMetrics,
    ).toInt()

    private val dark: Boolean
        get() = (service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    fun show(
        node: AccessibilityNodeInfo,
        suggestions: List<Suggestion>,
        position: SuggestionPosition,
        gapDp: Int,
        onPick: (Suggestion) -> Unit,
    ) {
        ensureWindow()
        val row = row ?: return
        row.removeAllViews()
        for (s in suggestions) row.addView(chip(s, onPick))

        anchorWindowId = node.windowId
        val field = Rect()
        node.getBoundsInScreen(field)
        val screenH = service.resources.displayMetrics.heightPixels
        val view = root ?: return
        // Measured, since a larger system font makes the chips taller than their 40 dp minimum.
        view.measure(
            View.MeasureSpec.makeMeasureSpec(service.resources.displayMetrics.widthPixels, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val height = OverlayPlacement.rowHeightPx(view.measuredHeight, service.resources.displayMetrics.density)
        val p = params ?: return
        p.x = field.left.coerceAtLeast(0)
        p.y = OverlayPlacement.rowTop(
            fieldTop = field.top,
            fieldBottom = field.bottom,
            rowHeight = height,
            screenHeight = screenH,
            topMarginPx = dp(24),
            density = service.resources.displayMetrics.density,
            position = position,
            gapDp = gapDp,
        )
        p.width = WindowManager.LayoutParams.WRAP_CONTENT
        try {
            if (view.isAttachedToWindow) wm.updateViewLayout(view, p) else wm.addView(view, p)
            view.visibility = View.VISIBLE
        } catch (_: RuntimeException) {
            // The window token can go away mid-update; the next keystroke tries again.
        }
    }

    fun hide() {
        anchorWindowId = -1
        val r = root ?: return
        if (r.isAttachedToWindow) {
            try {
                wm.removeView(r)
            } catch (_: RuntimeException) {
            }
        }
    }

    private fun ensureWindow() {
        if (root != null) return
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        root = HorizontalScrollView(service).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        this.row = row
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
    }

    private fun chip(s: Suggestion, onPick: (Suggestion) -> Unit): View {
        val bg = if (dark) 0xFF2B2A33.toInt() else 0xFFFFFFFF.toInt()
        val fg = if (dark) 0xFFF1EFFA.toInt() else 0xFF1C1B22.toInt()
        val accent = 0xFF6C4CE0.toInt()
        val label = s.snippet.name.ifBlank { s.snippet.templates.firstOrNull().orEmpty().lineSequence().firstOrNull().orEmpty() }
        return LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(4))
            minimumHeight = dp(CHIP_HEIGHT_DP)
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(bg)
                setStroke(dp(1), accent)
            }
            elevation = dp(3).toFloat()
            addView(TextView(service).apply {
                text = s.snippet.keyword
                setTextColor(accent)
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            })
            if (label.isNotBlank()) addView(TextView(service).apply {
                text = label
                setTextColor(fg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(180)
            })
            contentDescription = "Insert ${s.snippet.keyword}"
            isClickable = true
            setOnClickListener { onPick(s) }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(6) }
        }
    }

    private companion object {
        const val CHIP_HEIGHT_DP = 40
    }
}
