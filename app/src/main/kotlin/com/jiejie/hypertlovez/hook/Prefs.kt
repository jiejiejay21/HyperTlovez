package com.jiejie.hypertlovez.hook

import android.content.SharedPreferences
import android.util.Log

/** Shared preference keys and the in-memory snapshot read by hook code. */
object Prefs {
    const val REMOTE_NAME = "hypertlovez_settings"
    const val KEY_ENABLED = "hypertlovez_return_enabled"
    const val KEY_OFFSET_Y_DP = "hypertlovez_return_y_dp"
    const val KEY_SIZE_PERCENT = "hypertlovez_return_size_percent"
    const val KEY_HAPTIC_ENABLED = "hypertlovez_haptic_enabled"
    const val KEY_HAPTIC_STRENGTH = "hypertlovez_haptic_strength"
    const val KEY_THREE_ISLAND_CENTER = "hypertlovez_three_island_center"
    const val KEY_ISLAND_SIDE_CENTER = "hypertlovez_island_side_center"
    const val KEY_HIDE_PRIVACY_WITH_ISLAND = "hypertlovez_hide_privacy_with_island"
    const val KEY_PRIVACY_HIDE_STATUS_BAR_ONLY =
        "hypertlovez_privacy_hide_status_bar_only"
    const val KEY_SHOW_FULL_LABEL = "hypertlovez_show_full_label"
    const val KEY_PREDICTIVE_ANIMATION = "hypertlovez_predictive_animation"
    const val KEY_PREDICTIVE_STRENGTH_DP = "hypertlovez_predictive_strength_dp"
    const val KEY_SIDE_MARGIN_LEFT_DP = "hypertlovez_side_margin_left_dp"
    const val KEY_SIDE_MARGIN_RIGHT_DP = "hypertlovez_side_margin_right_dp"
    // 1.2.3: margins split by island-count state (none/single/multi).
    val KEY_MARGIN_LEFT_DP = arrayOf(
        "hypertlovez_margin_none_left_dp",
        "hypertlovez_margin_single_left_dp",
        "hypertlovez_margin_multi_left_dp",
    )
    val KEY_MARGIN_RIGHT_DP = arrayOf(
        "hypertlovez_margin_none_right_dp",
        "hypertlovez_margin_single_right_dp",
        "hypertlovez_margin_multi_right_dp",
    )
    const val MARGIN_STATE_NONE = 0
    const val MARGIN_STATE_SINGLE = 1
    const val MARGIN_STATE_MULTI = 2

    const val DEFAULT_ENABLED = true
    const val DEFAULT_OFFSET_Y_DP = 0
    const val OFFSET_RANGE_DP = 6

    // Entry text size as a percentage of the clock text size.
    // 80 = reference screenshot size; range lets the user shrink it
    // noticeably (55) or match the clock (100).
    const val DEFAULT_SIZE_PERCENT = 80
    const val MIN_SIZE_PERCENT = 55
    const val MAX_SIZE_PERCENT = 100

    // Tap haptic on the return entry: on by default at the lightest
    // strength档 (1 of 1..5); see Haptics for the duration/amplitude map.
    const val DEFAULT_HAPTIC_ENABLED = true
    const val DEFAULT_HAPTIC_STRENGTH = 1
    const val MIN_HAPTIC_STRENGTH = 1
    const val MAX_HAPTIC_STRENGTH = 5

    // Three-island centering (1.1.0): on by default because the user
    // explicitly requested the iOS behaviour; the settings switch can
    // turn it off instantly and the feature restores island/clock.
    const val DEFAULT_THREE_ISLAND_CENTER = true

    // Island side centering (1.2.1): independent switch, on by
    // default per user request; clock and right-side icons centre
    // in the gaps beside the island. Turning it off restores the
    // native side positions without affecting island centering.
    const val DEFAULT_ISLAND_SIDE_CENTER = true

    // Hide left-moved privacy icons while an island is showing
    // (1.2.7): user-proposed fix for the mute icon overlapping the
    // squeezed/centred clock. On by default per user request; the
    // status-bar-only sub-switch defaults on so the control centre
    // header keeps showing the icons.
    const val DEFAULT_HIDE_PRIVACY_WITH_ISLAND = true
    const val DEFAULT_PRIVACY_HIDE_STATUS_BAR_ONLY = true

    // Full app name on the return entry (1.3.6, user feedback):
    // off (default) keeps the original rule (long names show the
    // first 3 characters + "…"); on shows the complete app name,
    // with the entry widening / font shrinking to fit.
    const val DEFAULT_SHOW_FULL_LABEL = false

    // Predictive animation (1.3.3, HyperIsland author suggestion):
    // while swiping the island, clock/right icons bounce a little
    // in the swipe direction even when island width does not
    // change, then spring back on release. Strength is the maximum
    // bounce amplitude in dp (default 6dp, slider 0-12dp).
    const val DEFAULT_PREDICTIVE_ANIMATION = true
    const val DEFAULT_PREDICTIVE_STRENGTH_DP = 8
    const val MIN_PREDICTIVE_STRENGTH_DP = 0
    const val MAX_PREDICTIVE_STRENGTH_DP = 12

    // Status-bar side margins (1.2.2): how far the side-centred
    // clock / right icons pull in from the pure gap midpoint toward
    // the island, per physical side. Resident baseline: applies
    // always, even with no island / switches off (0 = native).
    // Default 12dp gathers both sides in a little; island/side
    // centering and return squeeze compose on top of it.
    const val DEFAULT_SIDE_MARGIN_DP = 12
    const val MIN_SIDE_MARGIN_DP = 0
    const val MAX_SIDE_MARGIN_DP = 32
    // 1.2.4: left (clock) margin range widened to 100dp in all three
    // states so the clock can be customised toward screen centre with
    // no island (user: 32dp could not centre it). With an island the
    // clock shift is clamped to the island-edge clearance, so a large
    // value never presses the island. Right margin stays 0-32dp: the
    // icon group is wide and a large value would collide with the
    // island; user only asked for the clock side.
    const val MAX_LEFT_MARGIN_DP = 100
    // Fresh-install defaults per state. Single island: the side gaps
    // are wider, so the double-island value over-pulls both sides
    // toward the pill (user screenshot 1.2.2: left 32/right 27 looked
    // right with two islands, strange with one); 8dp gathers gently.
    val DEFAULT_MARGIN_LEFT_DP = intArrayOf(12, 8, 12)
    val DEFAULT_MARGIN_RIGHT_DP = intArrayOf(12, 8, 12)

    /**
     * Read the six per-state margins with 1.2.2 migration: when the
     * new keys are absent, the legacy left/right values become the
     * no-island and double-island+ values (the user's tuned double-
     * island margins survive), single-island starts at its default.
     */
    fun readMargins(prefs: SharedPreferences): Pair<IntArray, IntArray> {
        fun legacy(key: String, max: Int): Int = runCatching {
            prefs.getInt(key, DEFAULT_SIDE_MARGIN_DP)
        }.getOrDefault(DEFAULT_SIDE_MARGIN_DP)
            .coerceIn(MIN_SIDE_MARGIN_DP, max)
        val legacyLeft = legacy(KEY_SIDE_MARGIN_LEFT_DP, MAX_LEFT_MARGIN_DP)
        val legacyRight = legacy(KEY_SIDE_MARGIN_RIGHT_DP, MAX_SIDE_MARGIN_DP)
        fun side(
            keys: Array<String>, defaults: IntArray, legacyValue: Int, max: Int,
        ): IntArray =
            IntArray(3) { state ->
                val fallback = when (state) {
                    MARGIN_STATE_SINGLE -> defaults[state]
                    else -> if (prefs.contains(KEY_SIDE_MARGIN_LEFT_DP) ||
                        prefs.contains(KEY_SIDE_MARGIN_RIGHT_DP)
                    ) legacyValue else defaults[state]
                }
                runCatching { prefs.getInt(keys[state], fallback) }
                    .getOrDefault(fallback)
                    .coerceIn(MIN_SIDE_MARGIN_DP, max)
            }
        return side(
            KEY_MARGIN_LEFT_DP, DEFAULT_MARGIN_LEFT_DP, legacyLeft,
            MAX_LEFT_MARGIN_DP,
        ) to side(
            KEY_MARGIN_RIGHT_DP, DEFAULT_MARGIN_RIGHT_DP, legacyRight,
            MAX_SIDE_MARGIN_DP,
        )
    }

    @Volatile
    var enabled: Boolean = DEFAULT_ENABLED
        private set

    @Volatile
    var offsetYDp: Int = DEFAULT_OFFSET_Y_DP
        private set

    @Volatile
    var sizePercent: Int = DEFAULT_SIZE_PERCENT
        private set

    val sizeRatio: Float
        get() = sizePercent / 100f

    @Volatile
    var hapticEnabled: Boolean = DEFAULT_HAPTIC_ENABLED
        private set

    @Volatile
    var hapticStrength: Int = DEFAULT_HAPTIC_STRENGTH
        private set

    @Volatile
    var threeIslandCenter: Boolean = DEFAULT_THREE_ISLAND_CENTER
        private set

    @Volatile
    var islandSideCenter: Boolean = DEFAULT_ISLAND_SIDE_CENTER
        private set

    @Volatile
    var hidePrivacyWithIsland: Boolean = DEFAULT_HIDE_PRIVACY_WITH_ISLAND
        private set

    @Volatile
    var privacyHideStatusBarOnly: Boolean = DEFAULT_PRIVACY_HIDE_STATUS_BAR_ONLY
        private set

    @Volatile
    var showFullLabel: Boolean = DEFAULT_SHOW_FULL_LABEL
        private set

    @Volatile
    var predictiveAnimation: Boolean = DEFAULT_PREDICTIVE_ANIMATION
        private set

    @Volatile
    var predictiveStrengthDp: Int = DEFAULT_PREDICTIVE_STRENGTH_DP
        private set

    @Volatile
    var marginLeftDp: IntArray = DEFAULT_MARGIN_LEFT_DP.copyOf()
        private set

    @Volatile
    var marginRightDp: IntArray = DEFAULT_MARGIN_RIGHT_DP.copyOf()
        private set

    fun marginLeftFor(state: Int): Int =
        marginLeftDp[state.coerceIn(MARGIN_STATE_NONE, MARGIN_STATE_MULTI)]

    fun marginRightFor(state: Int): Int =
        marginRightDp[state.coerceIn(MARGIN_STATE_NONE, MARGIN_STATE_MULTI)]

    /** Invoked (on the thread that delivered the change) after a reload. */
    @Volatile
    var onChanged: (() -> Unit)? = null

    // Additional feature listeners (1.1.0). The legacy single callback
    // stays owned by StatusBarReturn; new features register here so
    // installing one feature can never overwrite another feature's
    // settings notification.
    private val changedListeners = mutableListOf<() -> Unit>()

    fun addOnChangedListener(listener: () -> Unit) {
        synchronized(changedListeners) {
            if (listener !in changedListeners) changedListeners.add(listener)
        }
    }

    private var source: SharedPreferences? = null

    // SharedPreferences keeps listeners in a WeakHashMap; hold a strong ref.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
        reload(prefs)
    }

    fun attach(prefs: SharedPreferences) {
        runCatching {
            source?.unregisterOnSharedPreferenceChangeListener(listener)
            source = prefs
            prefs.registerOnSharedPreferenceChangeListener(listener)
            reload(prefs, notify = false)
        }.onFailure { Log.w(TAG, "remote prefs attach failed", it) }
    }

    private fun reload(prefs: SharedPreferences, notify: Boolean = true) {
        val newEnabled = runCatching { prefs.getBoolean(KEY_ENABLED, DEFAULT_ENABLED) }
            .getOrDefault(DEFAULT_ENABLED)
        val newOffset = runCatching { prefs.getInt(KEY_OFFSET_Y_DP, DEFAULT_OFFSET_Y_DP) }
            .getOrDefault(DEFAULT_OFFSET_Y_DP)
            .coerceIn(-OFFSET_RANGE_DP, OFFSET_RANGE_DP)
        val newSize = runCatching { prefs.getInt(KEY_SIZE_PERCENT, DEFAULT_SIZE_PERCENT) }
            .getOrDefault(DEFAULT_SIZE_PERCENT)
            .coerceIn(MIN_SIZE_PERCENT, MAX_SIZE_PERCENT)
        val newHapticEnabled = runCatching {
            prefs.getBoolean(KEY_HAPTIC_ENABLED, DEFAULT_HAPTIC_ENABLED)
        }.getOrDefault(DEFAULT_HAPTIC_ENABLED)
        val newHapticStrength = runCatching {
            prefs.getInt(KEY_HAPTIC_STRENGTH, DEFAULT_HAPTIC_STRENGTH)
        }.getOrDefault(DEFAULT_HAPTIC_STRENGTH)
            .coerceIn(MIN_HAPTIC_STRENGTH, MAX_HAPTIC_STRENGTH)
        val newThreeIslandCenter = runCatching {
            prefs.getBoolean(KEY_THREE_ISLAND_CENTER, DEFAULT_THREE_ISLAND_CENTER)
        }.getOrDefault(DEFAULT_THREE_ISLAND_CENTER)
        val newIslandSideCenter = runCatching {
            prefs.getBoolean(KEY_ISLAND_SIDE_CENTER, DEFAULT_ISLAND_SIDE_CENTER)
        }.getOrDefault(DEFAULT_ISLAND_SIDE_CENTER)
        val newHidePrivacy = runCatching {
            prefs.getBoolean(
                KEY_HIDE_PRIVACY_WITH_ISLAND, DEFAULT_HIDE_PRIVACY_WITH_ISLAND,
            )
        }.getOrDefault(DEFAULT_HIDE_PRIVACY_WITH_ISLAND)
        val newPrivacyStatusBarOnly = runCatching {
            prefs.getBoolean(
                KEY_PRIVACY_HIDE_STATUS_BAR_ONLY,
                DEFAULT_PRIVACY_HIDE_STATUS_BAR_ONLY,
            )
        }.getOrDefault(DEFAULT_PRIVACY_HIDE_STATUS_BAR_ONLY)
        val newShowFullLabel = runCatching {
            prefs.getBoolean(KEY_SHOW_FULL_LABEL, DEFAULT_SHOW_FULL_LABEL)
        }.getOrDefault(DEFAULT_SHOW_FULL_LABEL)
        val newPredictiveAnimation = runCatching {
            prefs.getBoolean(KEY_PREDICTIVE_ANIMATION, DEFAULT_PREDICTIVE_ANIMATION)
        }.getOrDefault(DEFAULT_PREDICTIVE_ANIMATION)
        val newPredictiveStrength = runCatching {
            prefs.getInt(KEY_PREDICTIVE_STRENGTH_DP, DEFAULT_PREDICTIVE_STRENGTH_DP)
        }.getOrDefault(DEFAULT_PREDICTIVE_STRENGTH_DP)
            .coerceIn(MIN_PREDICTIVE_STRENGTH_DP, MAX_PREDICTIVE_STRENGTH_DP)
        val (newMarginLeft, newMarginRight) = readMargins(prefs)
        val changed = newEnabled != enabled || newOffset != offsetYDp ||
            newSize != sizePercent || newHapticEnabled != hapticEnabled ||
            newHapticStrength != hapticStrength ||
            newThreeIslandCenter != threeIslandCenter ||
            newIslandSideCenter != islandSideCenter ||
            newHidePrivacy != hidePrivacyWithIsland ||
            newPrivacyStatusBarOnly != privacyHideStatusBarOnly ||
            newShowFullLabel != showFullLabel ||
            newPredictiveAnimation != predictiveAnimation ||
            newPredictiveStrength != predictiveStrengthDp ||
            !newMarginLeft.contentEquals(marginLeftDp) ||
            !newMarginRight.contentEquals(marginRightDp)
        enabled = newEnabled
        offsetYDp = newOffset
        sizePercent = newSize
        hapticEnabled = newHapticEnabled
        hapticStrength = newHapticStrength
        threeIslandCenter = newThreeIslandCenter
        islandSideCenter = newIslandSideCenter
        hidePrivacyWithIsland = newHidePrivacy
        privacyHideStatusBarOnly = newPrivacyStatusBarOnly
        showFullLabel = newShowFullLabel
        predictiveAnimation = newPredictiveAnimation
        predictiveStrengthDp = newPredictiveStrength
        marginLeftDp = newMarginLeft
        marginRightDp = newMarginRight
        if (notify && changed) {
            Log.i(
                TAG,
                "settings changed enabled=$enabled offsetYDp=$offsetYDp " +
                    "sizePercent=$sizePercent hapticEnabled=$hapticEnabled " +
                    "hapticStrength=$hapticStrength " +
                    "threeIslandCenter=$threeIslandCenter " +
                    "islandSideCenter=$islandSideCenter " +
                    "hidePrivacyWithIsland=$hidePrivacyWithIsland " +
                    "privacyHideStatusBarOnly=$privacyHideStatusBarOnly " +
                    "showFullLabel=$showFullLabel " +
                    "predictiveAnimation=$predictiveAnimation " +
                    "predictiveStrengthDp=$predictiveStrengthDp " +
                    "marginLeftDp=${marginLeftDp.joinToString("/")} " +
                    "marginRightDp=${marginRightDp.joinToString("/")}",
            )
            runCatching { onChanged?.invoke() }
            val listeners = synchronized(changedListeners) { changedListeners.toList() }
            for (listener in listeners) runCatching { listener() }
        }
    }

    const val TAG = "HyperTlovez"
}
