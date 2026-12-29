package com.jiejie.hypertlovez.hook

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The status-bar return entry. The slot sits immediately before the clock
 * inside its horizontal LinearLayout parent with a real measured width
 * (MAX_WIDTH_DP) cancelled by an equal negative end margin, so layout
 * space is net zero and the clock never moves horizontally, while the
 * slot's visual bounds (moved by translationX to ~3% of bar width) are
 * a genuine touch target. 1.0.1 measured the slot 0 wide: drawing
 * overflowed fine, but ViewGroup touch hit-testing only dispatched
 * within the 0-wide slot bounds, so taps on the visible entry never
 * reached the button (no tap/click logs, entry never responded).
 * HarmonyBar's slot likewise has real animated width in layout flow.
 *
 * One progress value (0..1) drives clock upward shift, entry alpha/slide
 * and entry vertical position so every attribute moves in sync. Sync runs
 * only from animation frames and explicit events -- never per-frame
 * PreDraw correction (1.0.0 fought other modules' clock rewrites that
 * way; see the 1.0.0 troubleshooting report).
 *
 * Geometry (relative to the clock, matching the reference screenshot):
 * entry text size = clock text size x 0.8, weight 600; arrow bounds =
 * entry text size x 0.68; arrow-text gap 4dp; max width 56dp. At full
 * progress the clock is shifted up 7dp from its own baseline and the entry
 * ink center sits 13dp below the clock's original ink center (plus the
 * user offset slider, -6..+6dp, default 0), giving a 20dp center distance.
 */
class ReturnSlotView(context: Context) : FrameLayout(context) {

    val button: ReturnButton = ReturnButton(context)

    /** 0 = hidden, 1 = fully shown. Written by the animator / jump cuts. */
    var progress: Float = 0f
        private set

    private var animator: ValueAnimator? = null
    private var contentWidthPx: Int = 0

    /**
     * Clock ink bounds in slot-local coordinates, refreshed by the
     * controller while the entry is showing. The enlarged slot is
     * full-height, but a DOWN on the clock glyphs themselves is not
     * ours to take: it is rejected here so the status bar keeps its
     * native handling (shade pull / clock click). Empty = no guard.
     */
    val clockGuardRect = RectF()

    init {
        visibility = GONE
        clipChildren = false
        clipToPadding = false
        addView(
            button,
            LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL,
            ),
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Real width for touch hit-testing; the negative end margin set
        // at attach time cancels it in layout so the clock stays put.
        runCatching {
            val maxWidthPx = dp(
                if (Prefs.showFullLabel) FULL_MAX_WIDTH_DP else MAX_WIDTH_DP,
            )
            measureChild(
                button,
                MeasureSpec.makeMeasureSpec(maxWidthPx, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            contentWidthPx = button.measuredWidth
            // 1.2.0/1.4.3: slot bounds are the touch target and are
            // wider than the visual entry (MAX_WIDTH_DP); the button
            // ink stays at its measured content width, gravity START.
            // Height takes the full height the status-bar parent
            // offers (MATCH_PARENT), so the hit area reaches the
            // status-bar top and bottom; syncFrame positions the ink
            // in window coordinates, so the taller slot does not move
            // the visual entry.
            val heightMode = MeasureSpec.getMode(heightMeasureSpec)
            val heightPx = if (heightMode == MeasureSpec.UNSPECIFIED) {
                button.measuredHeight
            } else {
                MeasureSpec.getSize(heightMeasureSpec)
            }
            setMeasuredDimension(
                maxOf(dp(TOUCH_WIDTH_DP), contentWidthPx),
                heightPx,
            )
        }.onFailure {
            Log.w(Prefs.TAG, "return slot measure failed", it)
            setMeasuredDimension(dp(TOUCH_WIDTH_DP), dp(TOUCH_FALLBACK_HEIGHT_DP))
        }
    }

    fun animateTo(
        show: Boolean,
        onProgress: (Float) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        val target = if (show) 1f else 0f
        // 1.5.10: null first -- cancel() synchronously fires
        // onAnimationEnd, and the identity guard would pass and
        // jump progress to the OLD target before reversing.
        val oldAnimator = animator
        animator = null
        oldAnimator?.cancel()
        if (progress == target || !ValueAnimator.areAnimatorsEnabled()) {
            runCatching { setProgress(target, onProgress) }.onFailure(onError)
            return
        }
        visibility = VISIBLE
        val duration = if (show) ENTER_MS else EXIT_MS
        animator = ValueAnimator.ofFloat(progress, target).apply {
            this.duration = (duration * abs(target - progress)).toLong().coerceAtLeast(1L)
            interpolator = EASING
            // 1.0.0 left this callback unwrapped: any throw here crashed
            // SystemUI on the main thread. Always guard animation frames.
            addUpdateListener { anim ->
                runCatching { setProgress(anim.animatedValue as Float, onProgress) }
                    .onFailure(onError)
            }
            // Final-state guarantee: however the animator ends (finish,
            // cancel by reversal, system animator scale), the last sync
            // runs at the exact target progress so clock restore is
            // coupled to entry disappearance, not to a later event.
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (animator === animation) {
                        runCatching { setProgress(target, onProgress) }
                            .onFailure(onError)
                    }
                }
            })
            start()
        }
    }

    fun jumpTo(show: Boolean, onProgress: (Float) -> Unit) {
        val oldAnimator = animator
        animator = null
        oldAnimator?.cancel()
        setProgress(if (show) 1f else 0f, onProgress)
    }

    private fun setProgress(value: Float, onProgress: (Float) -> Unit) {
        progress = value.coerceIn(0f, 1f)
        if (progress > 0f) visibility = VISIBLE
        // No requestLayout: slot width is constant 0 and the button moves
        // by translation only, so progress changes never churn layout.
        onProgress(progress)
        if (progress == 0f) visibility = GONE
    }

    fun cancelAnimation() {
        val oldAnimator = animator
        animator = null
        oldAnimator?.cancel()
    }

    /**
     * Visual entry width (button content, capped at MAX_WIDTH_DP),
     * independent of the wider touch slot. ThreeIslandCenter uses
     * this for island clearance so enlarging the hit area cannot
     * push the centred island group right.
     */
    val visualWidthPx: Int
        get() = (if (button.width > 0) button.width else contentWidthPx)
            .coerceAtMost(
                dp(if (Prefs.showFullLabel) FULL_MAX_WIDTH_DP else MAX_WIDTH_DP),
            )

    /** Visual entry left edge relative to the slot's left edge. */
    val visualLeftOffsetPx: Int
        get() = if (layoutDirection == LAYOUT_DIRECTION_RTL) {
            (width - visualWidthPx).coerceAtLeast(0)
        } else {
            0
        }

    /**
     * Clock-ink guard, checked before child dispatch so even the
     * button's own (tall) box cannot swallow a tap aimed at the
     * clock glyphs above the entry. Only the DOWN is judged; once a
     * gesture starts in our area it stays ours (drag forwarding to
     * the shade is the button's existing touchSlop path).
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (progress > 0f &&
            event.actionMasked == MotionEvent.ACTION_DOWN &&
            !clockGuardRect.isEmpty &&
            clockGuardRect.contains(event.x, event.y)
        ) {
            Log.i(
                Prefs.TAG,
                "return slot down rejected: clock guard x=${event.x} y=${event.y}",
            )
            return false
        }
        return super.dispatchTouchEvent(event)
    }

    /**
     * 1.2.0/1.4.3 enlarged hit area: touches inside the slot but
     * outside the button are delegated to the button, so the
     * effective tap target is TOUCH_WIDTH_DP wide (wider still when
     * a full-name entry is wider) and spans the full status-bar
     * height down to its bottom edge, while the visual entry is
     * unchanged. The clock glyphs are protected by the guard in
     * dispatchTouchEvent; the island lives in its own window above
     * the status bar, so island taps/swipes win their overlap, and
     * later status-bar siblings (clock, notification icons) are
     * dispatched before this slot. Drags still hand over to the
     * shade via the button's touchSlop forwarding. At progress 0
     * the slot is GONE and this never runs, so the area is fully
     * released when hidden.
     */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (progress <= 0f) return false
        return runCatching {
            val copy = MotionEvent.obtain(event)
            try {
                copy.offsetLocation(
                    -(button.left + button.translationX),
                    -(button.top + button.translationY),
                )
                button.onTouchEvent(copy)
            } finally {
                copy.recycle()
            }
        }.getOrElse {
            Log.w(Prefs.TAG, "return slot touch delegate failed", it)
            false
        }
    }

    internal fun dp(value: Float): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics,
        ).roundToInt()

    companion object {
        const val MAX_WIDTH_DP = 56f
        // 1.3.6 full-name mode: entry may widen to this cap; longer
        // names shrink the font instead of truncating (see
        // ReturnButton.syncStyle). Slot layout stays net-zero (width
        // cancelled by negative end margin), so the clock never
        // moves; ThreeIslandCenter clearance reads visualWidthPx.
        const val FULL_MAX_WIDTH_DP = 132f
        // 1.2.0: touch-target width 84dp; 1.4.3: widened to 120dp;
        // 1.5.41: widened to 150dp on user request (slot layout
        // net-zero via negative end margin, visual entry and
        // clock position unchanged; island window stays above)
        // after feedback that the entry was still hard to tap
        // (visual entry stays <=56dp, full-name up to 132dp and the
        // slot follows the wider of the two). Height is the full
        // status-bar height; clock glyphs are guard-protected.
        const val TOUCH_WIDTH_DP = 150f
        // Only used if measuring the slot throws: still a usable
        // full-height-ish target instead of a 0-height dead slot.
        const val TOUCH_FALLBACK_HEIGHT_DP = 48f
        // iOS-like: slightly longer, decelerating ease-out; clock
        // shift, entry slide and alpha share this one progress value
        // so they move in lockstep.
        const val ENTER_MS = 300L
        const val EXIT_MS = 240L
        val EASING = PathInterpolator(0.32f, 0.72f, 0f, 1f)
    }
}

/** Entry label with a self-drawn back-arrow compound drawable. */
class ReturnButton(context: Context) : TextView(context) {

    private val arrow = ArrowDrawable()

    /** The status bar view that receives forwarded drag gestures. */
    var touchForwardTarget: View? = null

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var dragging = false
    private var dragForwarding = false

    /**
     * Reentrancy guard for touch forwarding. 1.0.0 forwarded every event
     * to the status bar, which dispatched it straight back into this
     * button, which forwarded again -- infinite recursion, ANR, SystemUI
     * restart loop (proven by ANR traces 2026-12-15 02:02/02:05, 467+
     * nested onTouchEvent frames). While a forwarded dispatch is on the
     * stack, re-entrant events are consumed silently.
     */
    private var forwarding = false

    // 1.4.3: tap tolerance a little above the system slop. A finger
    // tap on a thin status-bar entry rolls more than a normal button
    // tap; at the bare system slop those taps were reclassified as
    // shade drags and the entry felt unresponsive. The cost is the
    // shade handover starting a few dp later when pulling down from
    // the entry itself -- still well within one pull gesture.
    private val touchSlop = maxOf(
        ViewConfiguration.get(context).scaledTouchSlop,
        dp(TAP_SLOP_DP),
    )

    init {
        includeFontPadding = false
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        typeface = Typeface.create(Typeface.SANS_SERIF, 600, false)
        isClickable = true
        isFocusable = false
        val pad = dp(1f)
        setPaddingRelative(pad, 0, pad, 0)
        compoundDrawablePadding = dp(4f)
        maxWidth = dp(ReturnSlotView.MAX_WIDTH_DP)
        // Generous touch height; ink positioning uses the baseline, so
        // the taller box does not move the glyphs.
        minHeight = dp(MIN_TOUCH_HEIGHT_DP)
    }

    /** Sync size/color with the clock. Cheap no-ops when nothing changed. */
    fun syncStyle(clock: TextView) {
        // Entry size is user-adjustable relative to the clock
        // (Prefs.sizeRatio, default 0.8 = reference screenshot).
        // 1.3.6 full-name mode: no ellipsize, wider cap, and the
        // font shrinks just enough for the complete name to fit
        // the cap (never below 60% of the base size).
        val full = Prefs.showFullLabel
        val capPx = dp(if (full) ReturnSlotView.FULL_MAX_WIDTH_DP else ReturnSlotView.MAX_WIDTH_DP)
        if (maxWidth != capPx) maxWidth = capPx
        val wantEllipsize = if (full) null else TextUtils.TruncateAt.END
        if (ellipsize != wantEllipsize) ellipsize = wantEllipsize
        var entrySizePx = clock.textSize * Prefs.sizeRatio
        if (full) {
            val label = text?.toString().orEmpty()
            if (label.isNotEmpty()) {
                val chromePx = entrySizePx * ARROW_RATIO + dp(4f) + paddingLeft + paddingRight
                // 1.5.10: restore paint size after measuring --
                // leaving the unshrunk size in the paint made
                // glyphs draw larger than the shrunk layout.
                val savedPaintSize = paint.textSize
                paint.textSize = entrySizePx
                val textPx = paint.measureText(label)
                paint.textSize = savedPaintSize
                val availPx = (capPx - chromePx).coerceAtLeast(1f)
                if (textPx > availPx) {
                    entrySizePx = (entrySizePx * availPx / textPx)
                        .coerceAtLeast(clock.textSize * Prefs.sizeRatio * 0.6f)
                }
            }
        }
        if (abs(textSize - entrySizePx) > 0.01f) {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, entrySizePx)
        }
        val color = clock.currentTextColor
        if (currentTextColor != color) setTextColor(color)
        val arrowSize = (entrySizePx * ARROW_RATIO).roundToInt().coerceAtLeast(1)
        if (arrow.bounds.width() != arrowSize || arrow.color != color) {
            arrow.color = color
            arrow.setBounds(0, 0, arrowSize, arrowSize)
            setCompoundDrawablesRelative(arrow, null, null, null)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Re-entrant call from our own forwarded dispatch: swallow it.
        // This single check breaks the 1.0.0 recursion loop.
        if (forwarding) return true
        return runCatching { handleTouch(event) }
            .getOrElse {
                Log.w(Prefs.TAG, "return entry touch failed", it)
                true
            }
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Do NOT forward DOWN: a clean tap must stay entirely in
                // the entry. The shade gesture is handed over only once
                // a drag is confirmed (see ACTION_MOVE).
                Log.i(Prefs.TAG, "return entry down x=${event.x} y=${event.y}")
                downX = event.x
                downY = event.y
                downTime = event.eventTime
                dragging = false
                dragForwarding = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging &&
                    (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop)
                ) {
                    dragging = true
                    dragForwarding = true
                    Log.i(Prefs.TAG, "return entry drag handed to status bar")
                    // Replay a synthetic DOWN at the original point so
                    // the status bar gesture tracker sees a full stream,
                    // then forward this MOVE.
                    forwardSyntheticDown()
                    forward(event)
                } else if (dragForwarding) {
                    forward(event)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!dragForwarding) {
                    dragging = true
                    dragForwarding = true
                    forwardSyntheticDown()
                }
                forward(event)
            }
            MotionEvent.ACTION_UP -> {
                if (dragForwarding) {
                    forward(event)
                } else {
                    val isTap = !dragging &&
                        abs(event.x - downX) <= touchSlop &&
                        abs(event.y - downY) <= touchSlop &&
                        event.eventTime - downTime <= TAP_TIMEOUT_MS
                    if (isTap) {
                        Log.i(Prefs.TAG, "return entry tap")
                        performClick()
                    } else {
                        Log.i(
                            Prefs.TAG,
                            "return entry tap rejected dragging=$dragging " +
                                "dx=${event.x - downX} dy=${event.y - downY} " +
                                "dt=${event.eventTime - downTime}",
                        )
                    }
                }
                dragging = false
                dragForwarding = false
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragForwarding) forward(event)
                dragging = false
                dragForwarding = false
            }
            else -> if (dragForwarding) forward(event)
        }
        return true
    }

    private fun forwardSyntheticDown() {
        val down = MotionEvent.obtain(
            downTime, downTime, MotionEvent.ACTION_DOWN, downX, downY, 0,
        )
        try {
            forward(down)
        } finally {
            down.recycle()
        }
    }

    private fun forward(event: MotionEvent) {
        if (forwarding) return
        val target = touchForwardTarget ?: run {
            Log.w(Prefs.TAG, "return entry forward skipped: no target")
            return
        }
        forwarding = true
        try {
            runCatching {
                val copy = MotionEvent.obtain(event)
                try {
                    val btnLoc = IntArray(2)
                    val barLoc = IntArray(2)
                    getLocationInWindow(btnLoc)
                    target.getLocationInWindow(barLoc)
                    copy.offsetLocation(
                        (btnLoc[0] - barLoc[0]).toFloat(),
                        (btnLoc[1] - barLoc[1]).toFloat(),
                    )
                    // HarmonyBar forwards via bar.onTouchEvent, never
                    // dispatchTouchEvent: dispatch re-enters this button
                    // (the 1.0.0 recursion); onTouchEvent hands the
                    // gesture to the status bar handler directly.
                    target.onTouchEvent(copy)
                } finally {
                    copy.recycle()
                }
            }.onFailure { Log.w(Prefs.TAG, "return entry forward failed", it) }
        } finally {
            forwarding = false
        }
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics,
        ).roundToInt()

    companion object {
        // Default entry/clock text size ratio (reference screenshot).
        // The live value is user-adjustable via Prefs.sizeRatio.
        const val TEXT_SIZE_RATIO = 0.8f
        const val ARROW_RATIO = 0.68f
        const val TAP_TIMEOUT_MS = 500L
        const val TAP_SLOP_DP = 12f
        const val MIN_TOUCH_HEIGHT_DP = 40f
    }
}

/** Rounded left-pointing triangle, drawn in a unit box scaled to bounds. */
class ArrowDrawable : Drawable() {

    var color: Int = 0
        set(value) {
            if (field != value) {
                field = value
                paint.color = value
                invalidateSelf()
            }
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private var lastAlpha: Int = 255
    private var lastColorFilter: ColorFilter? = null

    override fun draw(canvas: Canvas) {
        val b: Rect = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        paint.strokeWidth = b.width() * 0.12f
        path.reset()
        path.moveTo(b.left + b.width() * 0.85f, b.top + b.height() * 0.06f)
        path.lineTo(b.left + b.width() * 0.10f, b.top + b.height() * 0.50f)
        path.lineTo(b.left + b.width() * 0.85f, b.top + b.height() * 0.94f)
        path.close()
        canvas.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) {
        // Change guard: unconditional invalidateSelf() can self-sustain
        // a redraw loop if the framework syncs drawable alpha per frame.
        if (alpha == lastAlpha) return
        lastAlpha = alpha
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        if (colorFilter === lastColorFilter) return
        lastColorFilter = colorFilter
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = bounds.width()
    override fun getIntrinsicHeight(): Int = bounds.height()
}

/**
 * Owns one slot + clock pair inside one status bar instance.
 *
 * Clock shift policy (1.0.1): the baseline is captured once when the
 * entry starts showing from rest; during the enter/exit animation we
 * write baseline - 7dp*progress; after the animation we write nothing.
 * External rewrites of the clock translation are never fought frame by
 * frame (1.0.0's PreDraw correction could saturate the main thread when
 * another module kept rewriting clock attributes). Restore touches only
 * our own last-written value.
 *
 * Circuit breaker: pathological show/hide churn or sync frequency
 * disables the entry (fail-open) instead of dragging SystemUI down.
 */
class ReturnSlotController(
    private val bar: View,
    private val clock: TextView,
    private val slot: ReturnSlotView,
    private val foreignSlot: View?,
    private val onClick: () -> Unit,
    private val onDetached: (ReturnSlotController) -> Unit,
) {
    private var label: String? = null
    private var showing = false

    /**
     * Read-only geometry/state for the three-island feature (1.1.0).
     * The entry anchor stays owned here and is computed from the bar
     * width only; it never follows clock translationX. The callback is
     * observational: ThreeIslandCenter wraps it fail-open and cannot
     * affect the return state machine.
     */
    val statusBar: View get() = bar
    val clockView: TextView get() = clock
    val entrySlot: ReturnSlotView get() = slot
    val isShowing: Boolean get() = showing
    val entryProgress: Float get() = slot.progress

    /**
     * 1.5.11: progress that actually corresponds to the clock's
     * current upward shift. Detach/fail restore the clock while
     * slot.progress stays frozen mid-animation; consumers that
     * mirror the clock shift (privacy-icon lift) must read 0
     * then, not the frozen progress, or they stick lifted.
     */
    val clockLiftProgress: Float
        get() = if (shiftApplied) slot.progress else 0f
    var onProgressChanged: ((ReturnSlotController) -> Unit)? = null
    private var lastNotifiedProgress = -1f
    private var lastNotifiedShowing: Boolean? = null

    private fun notifyProgressChanged(force: Boolean = false) {
        val progress = slot.progress
        if (!force && progress == lastNotifiedProgress && showing == lastNotifiedShowing) return
        lastNotifiedProgress = progress
        lastNotifiedShowing = showing
        runCatching { onProgressChanged?.invoke(this) }
    }

    // Clock translation bookkeeping: baseline is the value without our
    // shift (captured once per show-from-rest); lastApplied is the exact
    // value we last wrote.
    private var clockBaselineY: Float = clock.translationY
    private var lastAppliedY: Float = clock.translationY
    private var shiftApplied = false

    private val inkBounds = Rect()
    private var failed = false

    // Circuit breaker state.
    private val transitionTimes = ArrayDeque<Long>()
    private var syncWindowStartMs = 0L
    private var syncCountInWindow = 0

    // True while ensureAnchored() reparents the slot ourselves; the
    // detach callback must not tear the controller down for that.
    private var reanchoring = false

    private var preDrawObserver: android.view.ViewTreeObserver? = null
    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            // 1.5.10: register on the window observer and keep
            // the reference so detach can unregister from the
            // same observer (the old code never unregistered;
            // the listener outlived the controller on the
            // window observer and kept syncing every frame).
            val observer = v.viewTreeObserver
            if (preDrawObserver !== observer) {
                preDrawObserver?.let {
                    if (it.isAlive) {
                        it.removeOnPreDrawListener(preDrawListener)
                    }
                }
                preDrawObserver = observer
                observer.addOnPreDrawListener(preDrawListener)
            }
        }

        override fun onViewDetachedFromWindow(v: View) {
            if (reanchoring) return
            showing = false
            preDrawObserver?.let {
                if (it.isAlive) {
                    it.removeOnPreDrawListener(preDrawListener)
                }
            }
            preDrawObserver = null
            slot.removeOnAttachStateChangeListener(this)
            slot.cancelAnimation()
            restoreClock()
            notifyProgressChanged(force = true)
            onProgressChanged = null
            onDetached(this@ReturnSlotController)
        }
    }

    // HarmonyBar syncs its slot on every PreDraw while a target exists;
    // that is how its entry color/alpha/position continuously follow
    // the clock. 1.0.1 removed PreDraw sync entirely, leaving color
    // stale across appearance changes. Reintroduced here with change
    // guards on every write (stable state writes nothing, so no
    // redraw loop) and the sync circuit breaker as backstop.
    private var preDrawSyncing = false
    // 1.5.0: reusable location arrays + ink-bounds cache so the
    // PreDraw sync allocates nothing while the entry shows.
    private val tmpLocA = IntArray(2)
    private val tmpLocB = IntArray(2)
    private val tmpLocC = IntArray(2)
    // 1.5.10: two ink-cache slots (clock + button). The old
    // single slot alternated clock/button every syncFrame and
    // never hit, re-measuring glyph bounds 4x per frame.
    private val inkCacheViews = arrayOfNulls<TextView>(2)
    private val inkCacheTexts = arrayOfNulls<String>(2)
    private val inkCacheSizes = floatArrayOf(-1f, -1f)
    private val inkCacheTops = IntArray(2)
    private val inkCacheBottoms = IntArray(2)
    private var inkCacheNext = 0
    private val tmpInk = IntArray(2)
    private val preDrawListener = android.view.ViewTreeObserver.OnPreDrawListener {
        if (!preDrawSyncing && !failed &&
            (showing || slot.progress > 0f || shiftApplied)
        ) {
            preDrawSyncing = true
            try {
                runCatching { syncFrame() }.onFailure { fail(it) }
            } finally {
                preDrawSyncing = false
            }
        }
        true
    }

    init {
        if (slot.isAttachedToWindow) {
            preDrawObserver = slot.viewTreeObserver
            preDrawObserver?.addOnPreDrawListener(preDrawListener)
        }
        slot.button.touchForwardTarget = bar
        slot.button.setOnClickListener {
            runCatching { onClick() }
                .onFailure { Log.w(Prefs.TAG, "return click failed", it) }
        }
        slot.addOnAttachStateChangeListener(attachListener)
    }

    fun show(label: String, offsetYDp: Int) {
        if (failed) return
        // Avoid double entry: if another module's return slot (HarmonyBar)
        // is currently visible in the same parent, sit this one out.
        if (foreignSlot != null && foreignSlot.visibility == View.VISIBLE) {
            Log.i(Prefs.TAG, "return entry skipped: foreign slot visible")
            return
        }
        if (!noteTransition()) return
        runCatching {
            ensureAnchored()
            val fromRest = !showing && slot.progress == 0f
            this.label = label
            showing = true
            if (fromRest) {
                // If a previous cycle left our shift on the clock, force
                // it back to the old baseline first; never capture the
                // shifted value as the new baseline (that perpetuated
                // the stuck clock across cycles in 1.0.1).
                if (shiftApplied || isOurShiftedValue(clock.translationY)) {
                    clock.translationY = clockBaselineY
                    shiftApplied = false
                }
                clockBaselineY = clock.translationY
                lastAppliedY = clock.translationY
                shiftApplied = false
            }
            slot.button.text = label
            slot.button.contentDescription = "返回$label"
            slot.button.syncStyle(clock)
            syncSlotWidth()
            slot.animateTo(
                show = true,
                onProgress = { syncFrame(offsetYDp) },
                onError = { fail(it) },
            )
        }.onFailure { fail(it) }
    }

    fun hide(animate: Boolean = true) {
        if (!showing && slot.progress == 0f) {
            // Desync guard: entry already gone but our clock shift may
            // still be applied; restore it now, unconditionally.
            if (shiftApplied || isOurShiftedValue(clock.translationY)) restoreClock()
            return
        }
        showing = false
        if (!noteTransition()) return
        runCatching {
            if (animate) {
                slot.animateTo(
                    show = false,
                    onProgress = { syncFrame(Prefs.offsetYDp) },
                    onError = { fail(it) },
                )
            } else {
                slot.jumpTo(false) { syncFrame(Prefs.offsetYDp) }
            }
        }.onFailure { fail(it) }
    }

    fun clockMatches(view: View): Boolean = view === clock

    /** Re-apply position after the offset slider moved. */
    fun refreshOffset() = refreshStyle()

    /**
     * Re-sync style/position with the clock right now (appearance
     * inversion, foreground change, settings change). Color and alpha
     * are re-read from the clock in syncFrame, so the entry follows
     * status-bar dark/light switching while it is showing.
     */
    fun refreshStyle() {
        if (showing || slot.progress > 0f) {
            syncSlotWidth()
            runCatching { syncFrame() }.onFailure { fail(it) }
        } else if (shiftApplied || isOurShiftedValue(clock.translationY)) {
            restoreClock()
        }
    }

    /**
     * 1.3.6: slot width follows the visual entry width in full-name
     * mode (touch bounds cover the whole name), always cancelled by
     * an equal negative end margin so layout space stays net zero
     * and the clock never moves horizontally. Runs on show /
     * settings refresh only, never per frame.
     */
    private fun syncSlotWidth() {
        runCatching {
            val capPx = slot.dp(
                if (Prefs.showFullLabel) {
                    ReturnSlotView.FULL_MAX_WIDTH_DP
                } else {
                    ReturnSlotView.MAX_WIDTH_DP
                },
            )
            slot.button.measure(
                View.MeasureSpec.makeMeasureSpec(capPx, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val desired = maxOf(
                slot.dp(ReturnSlotView.TOUCH_WIDTH_DP),
                slot.button.measuredWidth,
            )
            val lp = slot.layoutParams as? LinearLayout.LayoutParams ?: return
            if (lp.width != desired || lp.marginEnd != -desired) {
                lp.width = desired
                lp.marginEnd = -desired
                slot.layoutParams = lp
            }
        }.onFailure { Log.w(Prefs.TAG, "return slot width sync failed", it) }
    }

    /**
     * Called only from animation frames and explicit events. Writes are
     * change-guarded; nothing here requests layout (slot width is 0 and
     * the button moves by translation), so sync can never churn the
     * status bar layout.
     */
    private fun syncFrame(offsetYDp: Int = Prefs.offsetYDp) {
        // Final frame (progress 0) must always run: it is what couples
        // clock restore to entry disappearance. The sync breaker must
        // never swallow it.
        if (slot.progress > 0f && !noteSync()) return
        val progress = slot.progress
        val density = slot.resources.displayMetrics.density

        val desiredClockY = clockBaselineY - CLOCK_SHIFT_DP * density * progress
        if (abs(clock.translationY - desiredClockY) > 0.01f) {
            clock.translationY = desiredClockY
        }
        lastAppliedY = desiredClockY
        shiftApplied = progress > 0f

        val button = slot.button
        button.syncStyle(clock)
        val clockVisible = clock.visibility == View.VISIBLE && clock.alpha > 0f
        val desiredAlpha = if (clockVisible) progress * clock.alpha else 0f
        if (abs(button.alpha - desiredAlpha) > 0.001f) button.alpha = desiredAlpha

        // Horizontal: overlay positioning against the bar. Entry left
        // edge at ENTRY_LEFT_FRACTION of bar width (reference: 3.0%),
        // independent of clock padding/margin other modules set.
        val rtl = slot.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val slide = SLIDE_DP * density * (1f - progress)
        // Move the slot (real bounds = touch target), not just the
        // button ink inside it.
        val desiredSlotX = entryTranslationX(rtl) + if (rtl) slide else -slide
        if (abs(slot.translationX - desiredSlotX) > 0.01f) {
            slot.translationX = desiredSlotX
        }
        if (button.translationX != 0f) button.translationX = 0f

        // Entry ink center: original clock ink center + (13 + offset)dp,
        // scaled by progress so the entry slides down as the clock rises.
        // Computed in window coordinates: other modules (Pengeek clock
        // repositioning, HyperChanger left-icon moves) can reparent the
        // clock or the slot, so parent-relative math is not trustworthy.
        val clockLoc = tmpLocA
        clock.getLocationInWindow(clockLoc)
        val clockInkCenter = clockLoc[1] - clock.translationY +
            clock.baseline + inkMid(clock) + clockBaselineY
        val desiredInkCenter = clockInkCenter +
            (ENTRY_DROP_DP + offsetYDp) * density * progress
        val buttonLoc = tmpLocB
        button.getLocationInWindow(buttonLoc)
        val buttonInkCenterNoShift = buttonLoc[1] - button.translationY +
            button.baseline + inkMid(button)
        val desiredButtonY = desiredInkCenter - buttonInkCenterNoShift
        if (abs(button.translationY - desiredButtonY) > 0.01f) {
            button.translationY = desiredButtonY
        }
        updateClockGuard(clockLoc)
        if (progress == 0f) restoreClock()
        notifyProgressChanged()
    }

    /**
     * Refresh the slot's clock-ink guard (1.4.3 full-height hit
     * area). The guard is the clock's actual glyph bounds -- not its
     * whole view box, which spans the entry band too -- converted to
     * slot-local coordinates, padded a little horizontally, and
     * clamped so it never covers the entry ink itself (small user
     * offset can bring the two close). Runs with syncFrame (animation
     * frames + PreDraw while showing), so clock horizontal moves
     * (island squeeze) carry the guard along.
     * Any failure clears the guard: entry stays tappable, fail-open.
     */
    private fun updateClockGuard(clockLoc: IntArray) {
        runCatching {
            val guard = slot.clockGuardRect
            val text = clock.text?.toString().orEmpty()
            if (slot.progress <= 0f || text.isEmpty() || slot.width == 0 ||
                clock.visibility != View.VISIBLE || clock.alpha <= 0f
            ) {
                guard.setEmpty()
                return
            }
            val slotLoc = tmpLocC
            slot.getLocationInWindow(slotLoc)
            inkTopBottom(clock, text, tmpInk)
            val clockInkTop = tmpInk[0]
            val clockInkBottom = tmpInk[1]
            var lineLeft = Float.MAX_VALUE
            var lineRight = -Float.MAX_VALUE
            var firstBaseline = clock.baseline.toFloat()
            var lastBaseline = clock.baseline.toFloat()
            val layout = clock.layout
            if (layout != null && layout.lineCount > 0) {
                for (i in 0 until layout.lineCount) {
                    lineLeft = minOf(lineLeft, layout.getLineLeft(i))
                    lineRight = maxOf(lineRight, layout.getLineRight(i))
                }
                firstBaseline = clock.paddingTop + layout.getLineBaseline(0).toFloat()
                lastBaseline = clock.paddingTop +
                    layout.getLineBaseline(layout.lineCount - 1).toFloat()
            } else {
                lineLeft = 0f
                lineRight = (clock.width - clock.paddingLeft - clock.paddingRight).toFloat()
            }
            val padX = slot.dp(4f).toFloat()
            val padY = slot.dp(1f).toFloat()
            val left = clockLoc[0] - slotLoc[0] + clock.paddingLeft + lineLeft - padX
            val right = clockLoc[0] - slotLoc[0] + clock.paddingLeft + lineRight + padX
            val top = clockLoc[1] - slotLoc[1] + firstBaseline + clockInkTop - padY
            var bottom = clockLoc[1] - slotLoc[1] + lastBaseline + clockInkBottom + padY
            // Never guard over the entry ink: where the two would
            // overlap, the entry wins its own glyphs.
            val button = slot.button
            val buttonText = button.text?.toString().orEmpty()
            if (buttonText.isNotEmpty()) {
                val buttonLoc = tmpLocB
                button.getLocationInWindow(buttonLoc)
                inkTopBottom(button, buttonText, tmpInk)
                val buttonInkTop = buttonLoc[1] - slotLoc[1] +
                    button.baseline + tmpInk[0]
                bottom = minOf(bottom, (buttonInkTop - slot.dp(1f)).toFloat())
            }
            if (right <= left || bottom <= top) {
                guard.setEmpty()
            } else {
                guard.set(left, top, right, bottom)
            }
        }.onFailure { slot.clockGuardRect.setEmpty() }
    }

    /**
     * Self-check before showing: if another module moved the clock to a
     * different container (Pengeek clock repositioning) or detached /
     * reparented our slot (HyperChanger left-icon reordering), re-anchor
     * the slot immediately before the clock. Runs only on show, never
     * per frame. If the clock's new parent is not a horizontal
     * LinearLayout, leave the slot where it is; window-coordinate
     * positioning still places the entry correctly.
     */
    private fun ensureAnchored() {
        val clockParent = clock.parent as? LinearLayout ?: return
        if (clockParent.orientation != LinearLayout.HORIZONTAL) return
        if (slot.parent === clockParent) return
        Log.i(
            Prefs.TAG,
            "return slot re-anchoring: slotParent=${slot.parent?.javaClass?.name} " +
                "clockParent=${clockParent.javaClass.name}",
        )
        reanchoring = true
        try {
            (slot.parent as? ViewGroup)?.removeView(slot)
            val index = clockParent.indexOfChild(clock)
            if (index < 0) return
            clockParent.addView(slot, index, slotLayoutParams(slot))
        } finally {
            reanchoring = false
        }
    }

    /**
     * translationX that puts the entry's outer edge at the reference
     * position. Falls back to 0 when the bar is not laid out yet.
     */
    private fun entryTranslationX(rtl: Boolean): Float {
        val barWidth = bar.width
        if (barWidth <= 0) return 0f
        val barLoc = tmpLocA
        val slotLoc = tmpLocC
        bar.getLocationInWindow(barLoc)
        slot.getLocationInWindow(slotLoc)
        val button = slot.button
        // Button's untranslated left edge in window coordinates
        // (slotLoc includes the slot's own translation; remove it).
        val buttonLeftInWindow = slotLoc[0] - slot.translationX + button.left
        return if (!rtl) {
            val desiredLeft = barLoc[0] + barWidth * ENTRY_LEFT_FRACTION
            desiredLeft - buttonLeftInWindow
        } else {
            val desiredRight = barLoc[0] + barWidth * (1f - ENTRY_LEFT_FRACTION)
            desiredRight - (buttonLeftInWindow + button.width)
        }
    }

    /** Ink top/bottom into [out] (dual-slot cache, see above). */
    private fun inkTopBottom(view: TextView, text: String, out: IntArray) {
        val sample = if (text.isEmpty()) "0" else text
        for (i in 0..1) {
            if (inkCacheViews[i] === view &&
                inkCacheTexts[i] == sample &&
                inkCacheSizes[i] == view.textSize
            ) {
                out[0] = inkCacheTops[i]
                out[1] = inkCacheBottoms[i]
                return
            }
        }
        view.paint.getTextBounds(sample, 0, sample.length, inkBounds)
        val slotIndex = inkCacheNext
        inkCacheNext = 1 - inkCacheNext
        inkCacheViews[slotIndex] = view
        inkCacheTexts[slotIndex] = sample
        inkCacheSizes[slotIndex] = view.textSize
        inkCacheTops[slotIndex] = inkBounds.top
        inkCacheBottoms[slotIndex] = inkBounds.bottom
        out[0] = inkBounds.top
        out[1] = inkBounds.bottom
    }

    /** Glyph ink midpoint relative to the TextView baseline. */
    private fun inkMid(view: TextView): Float {
        inkTopBottom(view, view.text?.toString().orEmpty(), tmpInk)
        return (tmpInk[0] + tmpInk[1]) / 2f
    }

    /** True when the clock still carries exactly our shifted value. */
    private fun isOurShiftedValue(value: Float): Boolean {
        val density = slot.resources.displayMetrics.density
        val shifted = clockBaselineY - CLOCK_SHIFT_DP * density
        return abs(value - shifted) <= 0.5f && abs(value - clockBaselineY) > 0.5f
    }

    /**
     * Force the clock back to its pre-entry baseline. 1.0.1 only
     * restored when the current value still matched our last write
     * within 0.5px; any external rewrite (shade animation, appearance
     * change, another module) made it refuse, leaving the clock stuck
     * up until some later event happened to reset it. Now: if we ever
     * applied the shift, hide completion restores the baseline
     * unconditionally.
     */
    private fun restoreClock() {
        if (shiftApplied || isOurShiftedValue(clock.translationY)) {
            runCatching {
                if (abs(clock.translationY - clockBaselineY) > 0.01f) {
                    Log.i(
                        Prefs.TAG,
                        "clock restore ${clock.translationY} -> $clockBaselineY",
                    )
                    clock.translationY = clockBaselineY
                }
            }
        }
        shiftApplied = false
        lastAppliedY = clockBaselineY
    }

    /** Circuit breaker: too many show/hide flips means detection churn. */
    private fun noteTransition(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        transitionTimes.addLast(now)
        while (transitionTimes.isNotEmpty() &&
            now - transitionTimes.first() > BREAKER_WINDOW_MS
        ) {
            transitionTimes.removeFirst()
        }
        if (transitionTimes.size > BREAKER_MAX_TRANSITIONS) {
            fail(IllegalStateException(
                "circuit breaker: ${transitionTimes.size} transitions in " +
                    "${BREAKER_WINDOW_MS}ms",
            ))
            return false
        }
        return true
    }

    /** Circuit breaker: sync must stay at animation-frame rates. */
    private fun noteSync(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - syncWindowStartMs > 1000L) {
            syncWindowStartMs = now
            syncCountInWindow = 0
        }
        syncCountInWindow++
        if (syncCountInWindow > BREAKER_MAX_SYNC_PER_SEC) {
            fail(IllegalStateException(
                "circuit breaker: $syncCountInWindow syncs in 1s",
            ))
            return false
        }
        return true
    }

    private fun fail(t: Throwable) {
        if (!failed) {
            failed = true
            Log.w(Prefs.TAG, "return slot disabled after failure", t)
        }
        showing = false
        runCatching {
            slot.cancelAnimation()
            slot.visibility = View.GONE
            restoreClock()
        }
        // 1.5.11: clock is back at rest; tell progress
        // consumers so mirrored shifts (privacy lift) drop too.
        notifyProgressChanged(force = true)
    }

    companion object {
        const val CLOCK_SHIFT_DP = 7f
        const val ENTRY_DROP_DP = 13f
        const val SLIDE_DP = 6f
        const val ENTRY_LEFT_FRACTION = 0.03f
        const val SLOT_TAG = "hypertlovez_return_slot"
        const val BREAKER_WINDOW_MS = 2000L
        const val BREAKER_MAX_TRANSITIONS = 24
        const val BREAKER_MAX_SYNC_PER_SEC = 600

        /**
         * Slot layout: real TOUCH_WIDTH_DP width (touch bounds)
         * cancelled by an equal negative end margin (net layout space
         * zero, clock horizontal position unchanged).
         */
        fun slotLayoutParams(slot: ReturnSlotView): LinearLayout.LayoutParams {
            val widthPx = slot.dp(ReturnSlotView.TOUCH_WIDTH_DP)
            return LinearLayout.LayoutParams(
                widthPx,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ).apply { marginEnd = -widthPx }
        }

        /**
         * Find the clock inside [bar] and insert an overlay slot before
         * it. Returns null (feature stays off for this bar) on any
         * mismatch.
         */
        fun attach(
            bar: View,
            onClick: () -> Unit,
            onDetached: (ReturnSlotController) -> Unit,
        ): ReturnSlotController? {
            val clock = findClock(bar) ?: run {
                Log.w(Prefs.TAG, "clock view not found in status bar")
                return null
            }
            val parent = clock.parent as? LinearLayout ?: run {
                Log.w(Prefs.TAG, "clock parent is not a LinearLayout: ${clock.parent?.javaClass?.name}")
                return null
            }
            if (parent.orientation != LinearLayout.HORIZONTAL) {
                Log.w(Prefs.TAG, "clock parent is not horizontal")
                return null
            }
            var foreignSlot: View? = null
            for (i in 0 until parent.childCount) {
                val child = parent.getChildAt(i)
                if (child.tag == SLOT_TAG) return null // already attached
                if (foreignSlot == null && isForeignReturnSlot(child)) {
                    foreignSlot = child
                }
            }
            // The entry overflows the 0-wide slot (left/down). Allow the
            // clock parent to draw outside its bounds; this only widens
            // clipping, it does not move anything.
            runCatching {
                if (parent.clipChildren) parent.clipChildren = false
                if (parent.clipToPadding) parent.clipToPadding = false
            }
            val slot = ReturnSlotView(bar.context).apply { tag = SLOT_TAG }
            val index = parent.indexOfChild(clock)
            parent.addView(slot, index, slotLayoutParams(slot))
            val clockLp = clock.layoutParams as? ViewGroup.MarginLayoutParams
            Log.i(
                Prefs.TAG,
                "return slot attached index=$index parent=${parent.javaClass.name} " +
                    "clockPadL=${clock.paddingLeft} clockPadR=${clock.paddingRight} " +
                    "clockMarginL=${clockLp?.leftMargin} clockTextSize=${clock.textSize} " +
                    "clockTransY=${clock.translationY} foreignSlot=${foreignSlot?.javaClass?.name}",
            )
            return ReturnSlotController(bar, clock, slot, foreignSlot, onClick, onDetached)
        }

        /** Heuristic for another module's return slot (e.g. HarmonyBar). */
        private fun isForeignReturnSlot(view: View): Boolean {
            val name = view.javaClass.name
            val simple = view.javaClass.simpleName
            return (simple.contains("Return") && simple.contains("Slot")) ||
                name.contains("harmony", ignoreCase = true)
        }

        private fun findClock(bar: View): TextView? {
            val res = bar.resources
            val id = res.getIdentifier("clock", "id", "com.android.systemui")
            if (id != 0) {
                (bar.findViewById<View>(id) as? TextView)?.let { return it }
            }
            // Fallback: depth-first search for a TextView whose id entry
            // name is "clock".
            val stack = ArrayDeque<View>()
            stack.add(bar)
            while (stack.isNotEmpty()) {
                val view = stack.removeLast()
                if (view is TextView && view.id != View.NO_ID) {
                    val name = runCatching { res.getResourceEntryName(view.id) }.getOrNull()
                    if (name == "clock") return view
                }
                if (view is ViewGroup) {
                    for (i in view.childCount - 1 downTo 0) stack.add(view.getChildAt(i))
                }
            }
            return null
        }
    }
}
