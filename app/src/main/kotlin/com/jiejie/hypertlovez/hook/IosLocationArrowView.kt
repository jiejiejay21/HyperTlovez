package com.jiejie.hypertlovez.hook

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView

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
 * session. Occupies exactly the replaced clone's box, so
 * squeeze width never changes.
 */
class IosLocationArrowView(context: Context) : TextView(context) {

    /** Symbol colour (clock tint, pushed by caller). */
    var arrowColor: Int = Color.WHITE
        set(value) {
            field = value
            setTextColor(value)
        }

    init {
        // U+E0F9: user's location-arrow symbol (private use).
        text = "\uE0F9"
        gravity = Gravity.CENTER
        includeFontPadding = false
        // Sized to sit with the clock digits (~15sp glyph).
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(arrowColor)
    }
}
