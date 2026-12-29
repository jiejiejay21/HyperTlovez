package com.jiejie.hypertlovez.hook

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import kotlin.math.ceil
import kotlin.math.max

/**
 * 1.5.26: the user's own location-arrow symbol, shown
 * directly as text per his correction ("不用重绘、不用
 * 自己画，直接把他发的这个符号加到状态栏上").
 *
 * The symbol is U+E0F9, a private-use code point (from the
 * icon font on his phone). It is rendered with the system
 * default typeface inside SystemUI; if that font has no
 * glyph for U+E0F9 the device will show a tofu box instead
 * (fallback then: bundle the icon font or go back to a
 * drawn arrow). Colour follows the clock (status-bar
 * inversion), pushed by the caller via [arrowColor].
 *
 * Logic unchanged from 1.5.25: shown right of the clock for
 * ~2s when location use starts, then removed and the
 * system location icon restored for the rest of the
 * session.
 *
 * 1.5.38: at 18sp the glyph overflowed the replaced icon's
 * fixed box and was clipped on the right/bottom. The box
 * now grows with the chosen size (never below the native
 * icon box the caller captured in [baseBoxWidthPx] /
 * [baseBoxHeightPx]), font padding is kept, and clipping
 * is released on the arrow itself, so the whole glyph
 * shows at every slider value. Only this view's box
 * changes; other privacy icons are untouched.
 */
class IosLocationArrowView(context: Context) : TextView(context) {

    /** Symbol colour (clock tint, pushed by caller). */
    var arrowColor: Int = Color.WHITE
        set(value) {
            field = value
            setTextColor(value)
        }

    /** Native icon box captured by the caller; floor size. */
    var baseBoxWidthPx: Int = 0
    var baseBoxHeightPx: Int = 0

    private val glyphBounds = Rect()

    /**
     * Width the glyph actually needs at the current text
     * size: advance width and ink bounds (a private-use
     * glyph can ink past its advance on either side), plus
     * a small safety margin each side.
     */
    fun requiredBoxWidthPx(): Int {
        paint.getTextBounds(text, 0, text.length, glyphBounds)
        val ink = glyphBounds.right - minOf(0, glyphBounds.left)
        val advance = paint.measureText(text.toString())
        val safety = ceil(2f * resources.displayMetrics.density)
        return ceil(max(ink.toFloat(), advance) + 2f * safety).toInt()
    }

    /** Height the glyph ink needs, plus safety top/bottom. */
    fun requiredBoxHeightPx(): Int {
        paint.getTextBounds(text, 0, text.length, glyphBounds)
        val safety = ceil(2f * resources.displayMetrics.density)
        return ceil(glyphBounds.height() + 2f * safety).toInt()
    }

    /**
     * Grow (or shrink back toward the native floor) this
     * view's layout box so the glyph is never clipped.
     * Idempotent; safe before attach (caller sets the same
     * size into the initial LayoutParams).
     */
    fun fitBoxToGlyph() {
        val lp = layoutParams ?: return
        val wantW = max(baseBoxWidthPx, requiredBoxWidthPx())
        val wantH = if (lp.height > 0) {
            max(baseBoxHeightPx, requiredBoxHeightPx())
        } else {
            lp.height
        }
        if (lp.width != wantW || lp.height != wantH) {
            lp.width = wantW
            lp.height = wantH
            layoutParams = lp
        }
        requestLayout()
        invalidate()
    }

    /**
     * 1.5.40: put the glyph ink centre exactly on the box
     * centre (the box is gravity-centred in the status-bar
     * row, same centre as the clock digits). 1.5.39 only
     * compensated growth relative to 15sp, but that
     * reference itself sat below the digits (measured
     * ~6px low in the 1.5.39 screenshot), so every size
     * stayed low. Absolute centring fixes 15/18/24sp
     * alike. Compensation is translationY only -- layout
     * box, squeeze budget and entry/exit translationX
     * poses are untouched.
     */
    private fun inkCentreOffsetPx(): Float {
        paint.getTextBounds(text, 0, text.length, glyphBounds)
        val fm = paint.fontMetrics
        // Baseline under gravity-centre single line with font
        // padding, relative to box centre.
        val baseline = -(fm.top + fm.bottom) / 2f
        return baseline + (glyphBounds.top + glyphBounds.bottom) / 2f
    }

    fun alignInkToClock() {
        // 1.5.41: 1.5.40 absolute centring still sat low on
        // device -- screenshot 18515 (943px wide) digit centre
        // ~70px vs arrow circle centre ~75px, ~5px low, i.e.
        // ~6px at the 1156px panel (~2dp). The arrow box
        // centre is evidently below the clock digit centre in
        // the row, so lift by that measured amount on top of
        // ink centring. Constant across sizes (box centre does
        // not move with text size).
        translationY = -inkCentreOffsetPx() -
            2.2f * resources.displayMetrics.density +
            Prefs.iosLocationArrowOffsetYTenthDp / 10f *
            resources.displayMetrics.density
    }

    fun setArrowSizeSp(sp: Int) {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp.coerceIn(
            Prefs.MIN_IOS_LOCATION_ARROW_SIZE_SP,
            Prefs.MAX_IOS_LOCATION_ARROW_SIZE_SP,
        ).toFloat())
        // 1.5.38: box follows the glyph, live while showing.
        fitBoxToGlyph()
        // 1.5.39: ink stays level with the clock at any size.
        alignInkToClock()
    }

    init {
        // U+E0F9: user's location-arrow symbol (private use).
        text = "\uE0F9"
        gravity = Gravity.CENTER
        // 1.5.38: keep font padding -- without it the glyph
        // descent inked below the line box and clipped at
        // the bottom once the size grew past 15sp.
        includeFontPadding = true
        setPadding(0, 0, 0, 0)
        clipToOutline = false
        // Sized to sit with the clock digits (~15sp glyph).
        setTextSize(TypedValue.COMPLEX_UNIT_SP, Prefs.iosLocationArrowSizeSp.toFloat())
        setTextColor(arrowColor)
        alignInkToClock()
    }
}
