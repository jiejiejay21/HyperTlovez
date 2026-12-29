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
    const val KEY_PRIVACY_LEFT_MOVE = "hypertlovez_privacy_left_move"
    const val KEY_PRIVACY_LEFT_MARGIN_DP = "hypertlovez_privacy_left_margin_dp"
    // 1.4.8 whole icon-left block adapted from HyperTweak
    // (TakeKazeX/HyperTweak, GPL-3.0): enable scope + per-icon
    // toggles. Mode migrates from the 1.4.5-1.4.7 boolean.
    const val KEY_PRIVACY_LEFT_MODE = "hypertlovez_privacy_left_mode"
    // 1.5.1 lockscreen hide: independent of the left-move scope.
    // On (default): selected privacy slots never show on the
    // lockscreen -- no left clones, right originals blocked via
    // the keyguard manager block list. Off: lockscreen follows
    // the scope exactly as before (HOME_LOCK renders clones).
    const val KEY_PRIVACY_LOCK_HIDE = "hypertlovez_privacy_lock_hide"
    // 1.5.24 iOS location arrow: location starts -> blue disc
    // + white arrow ~2.5s -> plain arrow stays, replacing the
    // system location icon until location ends. Default ON
    // (explicit user request); inert unless a left-moved
    // location icon exists (own left-move or HyperTweak's).
    const val KEY_IOS_LOCATION_ARROW = "hypertlovez_ios_location_arrow"
    const val KEY_IOS_LOCATION_ARROW_SIZE_SP = "hypertlovez_ios_location_arrow_size_sp"
    const val KEY_IOS_LOCATION_ARROW_DURATION_SEC = "hypertlovez_ios_location_arrow_duration_sec"
    const val KEY_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP = "hypertlovez_ios_location_arrow_offset_y_tenth_dp"
    // 1.5.32 location suppresses mode icons: while location is
    // active, zen/volume/mute left-moved icons hide so only the
    // location icon squeezes the clock; they fade back smoothly
    // when location ends. Default ON (explicit user request);
    // independent switch isolates it from the arrow feature.
    const val KEY_LOCATION_SUPPRESS_MODE =
        "hypertlovez_location_suppress_mode"
    const val LEFT_MODE_OFF = 0
    const val LEFT_MODE_HOME = 1
    const val LEFT_MODE_HOME_LOCK = 2

    data class LeftIconOption(
        val id: String,
        val label: String,
        val slots: List<String>,
        val defaultOn: Boolean,
    ) {
        val key: String get() = "hypertlovez_left_icon_$id"
    }

    // Same options/order/defaults as the user's HyperTweak
    // screenshot: zen/volume/location on, the rest (incl.
    // alarm_clock) off -- an off icon is never cloned, so a
    // system-hidden alarm can never reappear beside the clock.
    val LEFT_ICON_OPTIONS = listOf(
        LeftIconOption("zen", "勿扰", listOf("zen"), true),
        LeftIconOption("volume", "静音 / 振动", listOf("volume", "mute"), true),
        LeftIconOption("hotspot", "热点", listOf("hotspot"), false),
        LeftIconOption("alarm_clock", "闹钟", listOf("alarm_clock"), false),
        LeftIconOption("location", "定位", listOf("location", "gps"), true),
        LeftIconOption("bluetooth", "蓝牙", listOf("bluetooth"), false),
        LeftIconOption("nfc", "NFC", listOf("nfc"), false),
        LeftIconOption("vpn", "VPN", listOf("vpn"), false),
        LeftIconOption("airplane", "飞行模式", listOf("airplane"), false),
        LeftIconOption(
            "headset", "耳机", listOf("headset", "wireless_headset"), false,
        ),
        LeftIconOption(
            "rotation_lock", "旋转锁定",
            listOf("hypertweak_rotation_lock"), false,
        ),
    )

    fun defaultLeftIcons(): BooleanArray =
        BooleanArray(LEFT_ICON_OPTIONS.size) { LEFT_ICON_OPTIONS[it].defaultOn }

    /** Mode (migrating the legacy boolean) + per-icon toggles. */
    fun readLeftSettings(prefs: SharedPreferences): Pair<Int, BooleanArray> {
        val mode = if (prefs.contains(KEY_PRIVACY_LEFT_MODE)) {
            runCatching { prefs.getInt(KEY_PRIVACY_LEFT_MODE, LEFT_MODE_OFF) }
                .getOrDefault(LEFT_MODE_OFF)
                .coerceIn(LEFT_MODE_OFF, LEFT_MODE_HOME_LOCK)
        } else if (runCatching {
                prefs.getBoolean(KEY_PRIVACY_LEFT_MOVE, DEFAULT_PRIVACY_LEFT_MOVE)
            }.getOrDefault(DEFAULT_PRIVACY_LEFT_MOVE)
        ) {
            LEFT_MODE_HOME
        } else {
            LEFT_MODE_OFF
        }
        val icons = BooleanArray(LEFT_ICON_OPTIONS.size) { i ->
            val option = LEFT_ICON_OPTIONS[i]
            runCatching { prefs.getBoolean(option.key, option.defaultOn) }
                .getOrDefault(option.defaultOn)
        }
        return mode to icons
    }
    const val KEY_SHOW_FULL_LABEL = "hypertlovez_show_full_label"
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

    // Privacy icon left-move (1.4.5, user feedback): our own
    // implementation moving zen/alarm/mute/... system icons to
    // the right of the clock, following the clock's translationX
    // component so squeeze/margins never
    // misalign them. Default OFF: users who already left-move
    // with HyperTweak/米客 must turn that off first, otherwise
    // two modules fight over the same icons. Margin is the gap
    // between clock and the icon container (-8..24dp, 0 native).
    const val DEFAULT_PRIVACY_LEFT_MOVE = false
    const val DEFAULT_PRIVACY_LOCK_HIDE = true
    const val DEFAULT_IOS_LOCATION_ARROW = true
    const val DEFAULT_IOS_LOCATION_ARROW_SIZE_SP = 15
    const val MIN_IOS_LOCATION_ARROW_SIZE_SP = 10
    const val MAX_IOS_LOCATION_ARROW_SIZE_SP = 24
    const val DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC = 2
    const val MIN_IOS_LOCATION_ARROW_DURATION_SEC = 1
    const val MAX_IOS_LOCATION_ARROW_DURATION_SEC = 10
    // 1.5.41: vertical fine-tune, tenths of dp, 0 = aligned default.
    const val DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP = 0
    const val MIN_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP = -60
    const val MAX_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP = 60
    const val DEFAULT_LOCATION_SUPPRESS_MODE = true
    const val DEFAULT_PRIVACY_LEFT_MARGIN_DP = 0
    const val MIN_PRIVACY_LEFT_MARGIN_DP = -8
    const val MAX_PRIVACY_LEFT_MARGIN_DP = 24

    // Full app name on the return entry (1.3.6, user feedback):
    // off (default) keeps the original rule (long names show the
    // first 3 characters + "…"); on shows the complete app name,
    // with the entry widening / font shrinking to fit.
    const val DEFAULT_SHOW_FULL_LABEL = false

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
    var privacyLeftMove: Boolean = DEFAULT_PRIVACY_LEFT_MOVE
        private set

    @Volatile
    var privacyLeftMarginDp: Int = DEFAULT_PRIVACY_LEFT_MARGIN_DP
        private set

    @Volatile
    var privacyLeftMode: Int = LEFT_MODE_OFF
        private set

    @Volatile
    var privacyLeftIcons: BooleanArray = defaultLeftIcons()
        private set

    @Volatile
    var privacyLockHide: Boolean = DEFAULT_PRIVACY_LOCK_HIDE
        private set

    @Volatile
    var iosLocationArrow: Boolean = DEFAULT_IOS_LOCATION_ARROW
        private set

    @Volatile
    var iosLocationArrowSizeSp: Int = DEFAULT_IOS_LOCATION_ARROW_SIZE_SP
        private set

    @Volatile
    var iosLocationArrowDurationSec: Int = DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC
        private set

    @Volatile
    var iosLocationArrowOffsetYTenthDp: Int =
        DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP
        private set

    @Volatile
    var locationSuppressMode: Boolean = DEFAULT_LOCATION_SUPPRESS_MODE
        private set

    /** Slots selected by the per-icon toggles, in option order. */
    fun selectedLeftSlots(): List<String> =
        LEFT_ICON_OPTIONS.flatMapIndexed { i, option ->
            if (privacyLeftIcons.getOrElse(i) { option.defaultOn }) {
                option.slots
            } else {
                emptyList()
            }
        }

    @Volatile
    var showFullLabel: Boolean = DEFAULT_SHOW_FULL_LABEL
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
        val (newPrivacyLeftMode, newPrivacyLeftIcons) = readLeftSettings(prefs)
        val newPrivacyLeftMove = newPrivacyLeftMode != LEFT_MODE_OFF
        val newPrivacyLockHide = runCatching {
            prefs.getBoolean(KEY_PRIVACY_LOCK_HIDE, DEFAULT_PRIVACY_LOCK_HIDE)
        }.getOrDefault(DEFAULT_PRIVACY_LOCK_HIDE)
        val newIosLocationArrow = runCatching {
            prefs.getBoolean(KEY_IOS_LOCATION_ARROW, DEFAULT_IOS_LOCATION_ARROW)
        }.getOrDefault(DEFAULT_IOS_LOCATION_ARROW)
        val newIosLocationArrowSizeSp = runCatching {
            prefs.getInt(KEY_IOS_LOCATION_ARROW_SIZE_SP, DEFAULT_IOS_LOCATION_ARROW_SIZE_SP)
        }.getOrDefault(DEFAULT_IOS_LOCATION_ARROW_SIZE_SP)
            .coerceIn(MIN_IOS_LOCATION_ARROW_SIZE_SP, MAX_IOS_LOCATION_ARROW_SIZE_SP)
        val newIosLocationArrowDurationSec = runCatching {
            prefs.getInt(KEY_IOS_LOCATION_ARROW_DURATION_SEC, DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC)
        }.getOrDefault(DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC)
            .coerceIn(MIN_IOS_LOCATION_ARROW_DURATION_SEC, MAX_IOS_LOCATION_ARROW_DURATION_SEC)
        val newIosLocationArrowOffsetYTenthDp = runCatching {
            prefs.getInt(
                KEY_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
                DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
            )
        }.getOrDefault(DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP)
            .coerceIn(
                MIN_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
                MAX_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
            )
        val newLocationSuppressMode = runCatching {
            prefs.getBoolean(
                KEY_LOCATION_SUPPRESS_MODE, DEFAULT_LOCATION_SUPPRESS_MODE,
            )
        }.getOrDefault(DEFAULT_LOCATION_SUPPRESS_MODE)
        val newPrivacyLeftMargin = runCatching {
            prefs.getInt(
                KEY_PRIVACY_LEFT_MARGIN_DP, DEFAULT_PRIVACY_LEFT_MARGIN_DP,
            )
        }.getOrDefault(DEFAULT_PRIVACY_LEFT_MARGIN_DP)
            .coerceIn(MIN_PRIVACY_LEFT_MARGIN_DP, MAX_PRIVACY_LEFT_MARGIN_DP)
        val newShowFullLabel = runCatching {
            prefs.getBoolean(KEY_SHOW_FULL_LABEL, DEFAULT_SHOW_FULL_LABEL)
        }.getOrDefault(DEFAULT_SHOW_FULL_LABEL)
        val (newMarginLeft, newMarginRight) = readMargins(prefs)
        val changed = newEnabled != enabled || newOffset != offsetYDp ||
            newSize != sizePercent || newHapticEnabled != hapticEnabled ||
            newHapticStrength != hapticStrength ||
            newThreeIslandCenter != threeIslandCenter ||
            newIslandSideCenter != islandSideCenter ||
            newHidePrivacy != hidePrivacyWithIsland ||
            newPrivacyStatusBarOnly != privacyHideStatusBarOnly ||
            newPrivacyLeftMove != privacyLeftMove ||
            newPrivacyLeftMode != privacyLeftMode ||
            !newPrivacyLeftIcons.contentEquals(privacyLeftIcons) ||
            newPrivacyLeftMargin != privacyLeftMarginDp ||
            newPrivacyLockHide != privacyLockHide ||
            newIosLocationArrow != iosLocationArrow ||
            newIosLocationArrowSizeSp != iosLocationArrowSizeSp ||
            newIosLocationArrowDurationSec != iosLocationArrowDurationSec ||
            newIosLocationArrowOffsetYTenthDp != iosLocationArrowOffsetYTenthDp ||
            newLocationSuppressMode != locationSuppressMode ||
            newShowFullLabel != showFullLabel ||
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
        privacyLeftMove = newPrivacyLeftMove
        privacyLeftMode = newPrivacyLeftMode
        privacyLeftIcons = newPrivacyLeftIcons
        privacyLeftMarginDp = newPrivacyLeftMargin
        privacyLockHide = newPrivacyLockHide
        iosLocationArrow = newIosLocationArrow
        iosLocationArrowSizeSp = newIosLocationArrowSizeSp
        iosLocationArrowDurationSec = newIosLocationArrowDurationSec
        iosLocationArrowOffsetYTenthDp = newIosLocationArrowOffsetYTenthDp
        locationSuppressMode = newLocationSuppressMode
        showFullLabel = newShowFullLabel
        marginLeftDp = newMarginLeft
        marginRightDp = newMarginRight
        if (notify && changed) {
            // 1.5.5: no per-tick settings log (slider drags
            // flooded SystemUI log + string building).
            runCatching { onChanged?.invoke() }
            val listeners = synchronized(changedListeners) { changedListeners.toList() }
            for (listener in listeners) runCatching { listener() }
        }
    }

    const val TAG = "HyperTlovez"
}
