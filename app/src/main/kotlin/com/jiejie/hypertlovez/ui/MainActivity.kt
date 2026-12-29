package com.jiejie.hypertlovez.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.SharedPreferences
import android.net.Uri
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.PopupWindow
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.jiejie.hypertlovez.R
import com.jiejie.hypertlovez.hook.Haptics
import com.jiejie.hypertlovez.hook.Prefs
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Settings UI: iOS-style grouped cards with a live status-bar preview
 * (home tab, unchanged since 1.0.4/1.0.5) plus an about tab behind a
 * floating capsule bottom bar (1.0.6). UI layer only — preference keys,
 * the remote-prefs write path and all hook logic are unchanged. Values
 * are written to LSPosed remote preferences (read live by the hook in
 * SystemUI); before the service binds they are kept locally and pushed
 * on bind.
 */
class MainActivity : Activity() {

    private var remotePrefs: SharedPreferences? = null
    private lateinit var localPrefs: SharedPreferences

    private lateinit var statusDot: View
    private lateinit var statusView: TextView
    private lateinit var enabledSwitch: IosSwitch
    private lateinit var offsetSlider: IosSlider
    private lateinit var offsetValue: TextView
    private lateinit var sizeSlider: IosSlider
    private lateinit var sizeValue: TextView
    private lateinit var preview: PreviewView
    private lateinit var slidersBlock: LinearLayout
    private lateinit var fullLabelSwitch: IosSwitch
    private lateinit var hapticSwitch: IosSwitch
    private lateinit var hapticSlider: IosSlider
    private lateinit var hapticValue: TextView
    private lateinit var hapticBlock: LinearLayout
    private lateinit var threeIslandSwitch: IosSwitch
    private lateinit var sideCenterSwitch: IosSwitch
    private lateinit var privacyHideSwitch: IosSwitch
    private lateinit var privacyStatusBarOnlySwitch: IosSwitch
    private lateinit var privacyStatusBarOnlyRow: LinearLayout
    private lateinit var privacyLeftMoveBlock: LinearLayout
    private lateinit var privacyLeftModeValue: TextView
    private lateinit var privacyLockHideSwitch: IosSwitch
    private lateinit var iosLocationArrowSwitch: IosSwitch
    private lateinit var iosLocationArrowSizeSlider: IosSlider
    private lateinit var iosLocationArrowSizeValue: TextView
    private lateinit var iosLocationArrowDurationSlider: IosSlider
    private lateinit var iosLocationArrowDurationValue: TextView
    private lateinit var iosLocationArrowOffsetYSlider: IosSlider
    private lateinit var iosLocationArrowOffsetYValue: TextView
    private lateinit var locationSuppressModeSwitch: IosSwitch
    private var privacyLeftIconSwitches: List<IosSwitch> = emptyList()
    private lateinit var privacyLeftMarginSlider: IosSlider
    private lateinit var privacyLeftMarginValue: TextView
    private lateinit var sideMarginBlock: LinearLayout
    private lateinit var marginLeftSlider: IosSlider
    private lateinit var marginLeftValue: TextView
    private lateinit var marginRightSlider: IosSlider
    private lateinit var marginRightValue: TextView
    private lateinit var marginLeftTitle: TextView
    private lateinit var marginRightTitle: TextView
    private lateinit var marginLeftSubtitle: TextView
    private lateinit var marginRightSubtitle: TextView
    private var marginSegmentViews: List<TextView> = emptyList()
    private lateinit var liquidGlassSwitch: IosSwitch
    private lateinit var hideLauncherSwitch: IosSwitch
    private lateinit var darkModeValue: TextView
    private lateinit var themeStyleValue: TextView

    private var applyingRemote = false
    private var hasAppliedOnce = false

    // Current values, kept so a uiMode change can rebuild the layout.
    private var curEnabled = Prefs.DEFAULT_ENABLED
    private var curOffset = Prefs.DEFAULT_OFFSET_Y_DP
    private var curSize = Prefs.DEFAULT_SIZE_PERCENT
    private var curShowFullLabel = Prefs.DEFAULT_SHOW_FULL_LABEL
    private var curHapticEnabled = Prefs.DEFAULT_HAPTIC_ENABLED
    private var curHapticStrength = Prefs.DEFAULT_HAPTIC_STRENGTH
    private var curThreeIslandCenter = Prefs.DEFAULT_THREE_ISLAND_CENTER
    private var curIslandSideCenter = Prefs.DEFAULT_ISLAND_SIDE_CENTER
    private var curHidePrivacy = Prefs.DEFAULT_HIDE_PRIVACY_WITH_ISLAND
    private var curPrivacyStatusBarOnly = Prefs.DEFAULT_PRIVACY_HIDE_STATUS_BAR_ONLY
    private var curPrivacyLeftMove = Prefs.DEFAULT_PRIVACY_LEFT_MOVE
    private var curPrivacyLeftMode = Prefs.LEFT_MODE_OFF
    private var curPrivacyLeftIcons = Prefs.defaultLeftIcons()
    private var curPrivacyLeftMargin = Prefs.DEFAULT_PRIVACY_LEFT_MARGIN_DP
    private var curPrivacyLockHide = Prefs.DEFAULT_PRIVACY_LOCK_HIDE
    private var curIosLocationArrow = Prefs.DEFAULT_IOS_LOCATION_ARROW
    private var curIosLocationArrowSizeSp = Prefs.DEFAULT_IOS_LOCATION_ARROW_SIZE_SP
    private var curIosLocationArrowDurationSec = Prefs.DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC
    private var curIosLocationArrowOffsetYTenthDp = Prefs.DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP
    private var curLocationSuppressMode = Prefs.DEFAULT_LOCATION_SUPPRESS_MODE
    // 1.2.3: per island-count state (none/single/multi) margins.
    private var curMarginLeft = Prefs.DEFAULT_MARGIN_LEFT_DP.copyOf()
    private var curMarginRight = Prefs.DEFAULT_MARGIN_RIGHT_DP.copyOf()
    private var curMarginState = Prefs.MARGIN_STATE_MULTI
    // 1.4.0 appearance (settings-page only, stored locally — the hook
    // in SystemUI never reads these): 0 follow system / 1 light /
    // 2 dark; theme style 0 default / 1 HyperOS 3 / 2 HyperOS 4 /
    // 3 ColorOS 17.
    private var curDarkMode = DARK_MODE_SYSTEM
    private var curLiquidGlass = true
    private var curThemeStyle = THEME_DEFAULT
    private var curHideLauncherIcon = false
    private var statusText = "正在连接 LSPosed 服务…"
    private var statusLevel = LEVEL_CONNECTING
    private var previewDark = true

    // Bottom navigation (1.0.6): 0 = home, 1 = about. Kept across the
    // uiMode rebuild so a light/dark flip stays on the same tab.
    private var curTab = 0
    // 1.3.7 category sub-pages inside the home tab: -1 = category
    // home, 0..4 = return / island / margins / privacy / appearance
    // (1.4.0). Kept across
    // the uiMode rebuild like curTab.
    private var curSubPage = -1
    private var homeScroll: ScrollView? = null
    private var subScrolls: List<ScrollView> = emptyList()
    private var previewSlots: List<FrameLayout> = emptyList()
    private var categorySummaries: List<TextView> = emptyList()
    private lateinit var homePage: View
    private lateinit var aboutPage: View
    private lateinit var bottomBar: BottomBarView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        localPrefs = getSharedPreferences(LOCAL_NAME, MODE_PRIVATE)
        curDarkMode = localPrefs.getInt(KEY_UI_DARK_MODE, DARK_MODE_SYSTEM)
            .coerceIn(DARK_MODE_SYSTEM, DARK_MODE_DARK)
        curLiquidGlass = localPrefs.getBoolean(KEY_UI_LIQUID_GLASS, true)
        curThemeStyle = localPrefs.getInt(KEY_UI_THEME_STYLE, THEME_DEFAULT)
            .coerceIn(THEME_DEFAULT, THEME_COLOROS17)
        curHideLauncherIcon = isLauncherIconHidden()
        setContentView(buildLayout())
        registerBackCallback()
        applyValues(
            enabled = localPrefs.getBoolean(Prefs.KEY_ENABLED, Prefs.DEFAULT_ENABLED),
            offset = localPrefs.getInt(Prefs.KEY_OFFSET_Y_DP, Prefs.DEFAULT_OFFSET_Y_DP),
            sizePercent = localPrefs.getInt(
                Prefs.KEY_SIZE_PERCENT, Prefs.DEFAULT_SIZE_PERCENT,
            ),
            showFullLabel = localPrefs.getBoolean(
                Prefs.KEY_SHOW_FULL_LABEL, Prefs.DEFAULT_SHOW_FULL_LABEL,
            ),
            hapticEnabled = localPrefs.getBoolean(
                Prefs.KEY_HAPTIC_ENABLED, Prefs.DEFAULT_HAPTIC_ENABLED,
            ),
            hapticStrength = localPrefs.getInt(
                Prefs.KEY_HAPTIC_STRENGTH, Prefs.DEFAULT_HAPTIC_STRENGTH,
            ),
            threeIslandCenter = localPrefs.getBoolean(
                Prefs.KEY_THREE_ISLAND_CENTER, Prefs.DEFAULT_THREE_ISLAND_CENTER,
            ),
            islandSideCenter = localPrefs.getBoolean(
                Prefs.KEY_ISLAND_SIDE_CENTER, Prefs.DEFAULT_ISLAND_SIDE_CENTER,
            ),
            hidePrivacy = localPrefs.getBoolean(
                Prefs.KEY_HIDE_PRIVACY_WITH_ISLAND,
                Prefs.DEFAULT_HIDE_PRIVACY_WITH_ISLAND,
            ),
            privacyStatusBarOnly = localPrefs.getBoolean(
                Prefs.KEY_PRIVACY_HIDE_STATUS_BAR_ONLY,
                Prefs.DEFAULT_PRIVACY_HIDE_STATUS_BAR_ONLY,
            ),
            privacyLeftMode = Prefs.readLeftSettings(localPrefs).first,
            privacyLeftIcons = Prefs.readLeftSettings(localPrefs).second,
            privacyLeftMargin = localPrefs.getInt(
                Prefs.KEY_PRIVACY_LEFT_MARGIN_DP,
                Prefs.DEFAULT_PRIVACY_LEFT_MARGIN_DP,
            ),
            privacyLockHide = localPrefs.getBoolean(
                Prefs.KEY_PRIVACY_LOCK_HIDE, Prefs.DEFAULT_PRIVACY_LOCK_HIDE,
            ),
            iosLocationArrow = localPrefs.getBoolean(
                Prefs.KEY_IOS_LOCATION_ARROW,
                Prefs.DEFAULT_IOS_LOCATION_ARROW,
            ),
            iosLocationArrowSizeSp = localPrefs.getInt(
                Prefs.KEY_IOS_LOCATION_ARROW_SIZE_SP,
                Prefs.DEFAULT_IOS_LOCATION_ARROW_SIZE_SP,
            ),
            iosLocationArrowDurationSec = localPrefs.getInt(
                Prefs.KEY_IOS_LOCATION_ARROW_DURATION_SEC,
                Prefs.DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC,
            ),
            iosLocationArrowOffsetYTenthDp = localPrefs.getInt(
                Prefs.KEY_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
                Prefs.DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
            ),
            locationSuppressMode = localPrefs.getBoolean(
                Prefs.KEY_LOCATION_SUPPRESS_MODE,
                Prefs.DEFAULT_LOCATION_SUPPRESS_MODE,
            ),
            marginLeft = Prefs.readMargins(localPrefs).first,
            marginRight = Prefs.readMargins(localPrefs).second,
            animatePreview = false,
        )
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                runOnUiThread { onServiceBound(service) }
            }

            override fun onServiceDied(service: XposedService) {
                runOnUiThread {
                    remotePrefs = null
                    setStatus("LSPosed 服务已断开，修改将暂存本地", LEVEL_WARN)
                }
            }
        })
    }

    @Deprecated("Deprecated in Java")
    /**
     * 1.4.5 back fix: with targetSdk 37 the predictive-back
     * gesture (edge swipe) no longer routes through
     * [onBackPressed], so swiping back from a category sub-page
     * finished the activity straight to the desktop. Register an
     * OnBackInvokedCallback (API 33+) that shares the exact same
     * routing: sub-page -> category home, about tab -> home tab,
     * only the home tab itself exits. onBackPressed stays as the
     * pre-33 / button fallback with identical behaviour.
     */
    private fun registerBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
        ) {
            if (!handleBack()) finish()
        }
    }

    /** True when back was consumed inside the settings UI. */
    private fun handleBack(): Boolean = when {
        curTab == 1 -> {
            switchTab(0)
            true
        }
        curSubPage >= 0 -> {
            showSubPage(-1)
            true
        }
        else -> false
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!handleBack()) super.onBackPressed()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // uiMode is in configChanges: rebuild so light/dark palettes
        // swap (only matters in follow-system mode; a forced light/
        // dark choice keeps its palette). Page + scroll are kept.
        rebuildUiPreservingPage()
    }

    /**
     * Rebuild the whole settings UI after an appearance change,
     * staying on the same tab / category sub-page and restoring the
     * scroll position of the page that was showing.
     */
    private fun rebuildUiPreservingPage() {
        val scrollY = when {
            curTab == 1 -> (aboutPage as? ScrollView)?.scrollY ?: 0
            curSubPage >= 0 -> subScrolls.getOrNull(curSubPage)?.scrollY ?: 0
            else -> homeScroll?.scrollY ?: 0
        }
        setContentView(buildLayout())
        applyValues(
            curEnabled, curOffset, curSize, curShowFullLabel,
            curHapticEnabled, curHapticStrength, curThreeIslandCenter,
            curIslandSideCenter, curHidePrivacy, curPrivacyStatusBarOnly,
            curPrivacyLeftMode, curPrivacyLeftIcons, curPrivacyLeftMargin,
            curPrivacyLockHide, curIosLocationArrow, curIosLocationArrowSizeSp, curIosLocationArrowDurationSec, curIosLocationArrowOffsetYTenthDp, curLocationSuppressMode,
            curMarginLeft, curMarginRight,
            animatePreview = false,
        )
        setStatus(statusText, statusLevel)
        val target = when {
            curTab == 1 -> aboutPage as? ScrollView
            curSubPage >= 0 -> subScrolls.getOrNull(curSubPage)
            else -> homeScroll
        }
        target?.post { target.scrollTo(0, scrollY) }
    }

    private fun saveAppearance() {
        localPrefs.edit()
            .putInt(KEY_UI_DARK_MODE, curDarkMode)
            .putBoolean(KEY_UI_LIQUID_GLASS, curLiquidGlass)
            .putInt(KEY_UI_THEME_STYLE, curThemeStyle)
            .apply()
        refreshCategorySummaries()
    }

    private fun darkModeName(mode: Int): String = when (mode) {
        DARK_MODE_LIGHT -> "浅色"
        DARK_MODE_DARK -> "深色"
        else -> "跟随系统"
    }

    private fun themeStyleName(style: Int): String = when (style) {
        THEME_HYPEROS3 -> "HyperOS 3"
        THEME_HYPEROS4 -> "HyperOS 4"
        THEME_COLOROS17 -> "ColorOS 17"
        else -> "默认"
    }

    private fun onServiceBound(service: XposedService) {
        val prefs = runCatching { service.getRemotePreferences(Prefs.REMOTE_NAME) }.getOrNull()
        remotePrefs = prefs
        val scope = runCatching { service.scope }.getOrDefault(emptyList())
        when {
            prefs == null ->
                setStatus("已连接 LSPosed，但远程偏好不可用", LEVEL_WARN)
            "com.android.systemui" in scope -> setStatus(
                "已在 LSPosed 启用（作用域：系统界面）。首次启用后请重启 SystemUI 或重启手机。",
                LEVEL_OK,
            )
            else -> setStatus(
                "已连接 LSPosed，但还没勾选「系统界面」作用域，请在 LSPosed 里启用本模块" +
                    "并勾选系统界面，然后重启 SystemUI。",
                LEVEL_WARN,
            )
        }
        if (prefs != null) {
            if (localPrefs.getBoolean(KEY_LOCAL_DIRTY, false)) {
                // User changed values before the service bound: push them.
                prefs.edit()
                    .putBoolean(
                        Prefs.KEY_ENABLED,
                        localPrefs.getBoolean(Prefs.KEY_ENABLED, Prefs.DEFAULT_ENABLED),
                    )
                    .putInt(
                        Prefs.KEY_OFFSET_Y_DP,
                        localPrefs.getInt(Prefs.KEY_OFFSET_Y_DP, Prefs.DEFAULT_OFFSET_Y_DP),
                    )
                    .putInt(
                        Prefs.KEY_SIZE_PERCENT,
                        localPrefs.getInt(
                            Prefs.KEY_SIZE_PERCENT, Prefs.DEFAULT_SIZE_PERCENT,
                        ),
                    )
                    .putBoolean(
                        Prefs.KEY_SHOW_FULL_LABEL,
                        localPrefs.getBoolean(
                            Prefs.KEY_SHOW_FULL_LABEL,
                            Prefs.DEFAULT_SHOW_FULL_LABEL,
                        ),
                    )
                    .putBoolean(
                        Prefs.KEY_HAPTIC_ENABLED,
                        localPrefs.getBoolean(
                            Prefs.KEY_HAPTIC_ENABLED, Prefs.DEFAULT_HAPTIC_ENABLED,
                        ),
                    )
                    .putInt(
                        Prefs.KEY_HAPTIC_STRENGTH,
                        localPrefs.getInt(
                            Prefs.KEY_HAPTIC_STRENGTH, Prefs.DEFAULT_HAPTIC_STRENGTH,
                        ),
                    )
                    .putBoolean(
                        Prefs.KEY_THREE_ISLAND_CENTER,
                        localPrefs.getBoolean(
                            Prefs.KEY_THREE_ISLAND_CENTER,
                            Prefs.DEFAULT_THREE_ISLAND_CENTER,
                        ),
                    )
                    .putBoolean(
                        Prefs.KEY_ISLAND_SIDE_CENTER,
                        localPrefs.getBoolean(
                            Prefs.KEY_ISLAND_SIDE_CENTER,
                            Prefs.DEFAULT_ISLAND_SIDE_CENTER,
                        ),
                    )
                    .putBoolean(
                        Prefs.KEY_HIDE_PRIVACY_WITH_ISLAND,
                        localPrefs.getBoolean(
                            Prefs.KEY_HIDE_PRIVACY_WITH_ISLAND,
                            Prefs.DEFAULT_HIDE_PRIVACY_WITH_ISLAND,
                        ),
                    )
                    .putBoolean(
                        Prefs.KEY_PRIVACY_HIDE_STATUS_BAR_ONLY,
                        localPrefs.getBoolean(
                            Prefs.KEY_PRIVACY_HIDE_STATUS_BAR_ONLY,
                            Prefs.DEFAULT_PRIVACY_HIDE_STATUS_BAR_ONLY,
                        ),
                    )
                    .putBoolean(
                        Prefs.KEY_PRIVACY_LEFT_MOVE,
                        localPrefs.getBoolean(
                            Prefs.KEY_PRIVACY_LEFT_MOVE,
                            Prefs.DEFAULT_PRIVACY_LEFT_MOVE,
                        ),
                    )
                    .putInt(
                        Prefs.KEY_PRIVACY_LEFT_MARGIN_DP,
                        localPrefs.getInt(
                            Prefs.KEY_PRIVACY_LEFT_MARGIN_DP,
                            Prefs.DEFAULT_PRIVACY_LEFT_MARGIN_DP,
                        ),
                    )
                    .also { editor ->
                        val (left, right) = Prefs.readMargins(localPrefs)
                        for (state in 0..2) {
                            editor.putInt(Prefs.KEY_MARGIN_LEFT_DP[state], left[state])
                            editor.putInt(Prefs.KEY_MARGIN_RIGHT_DP[state], right[state])
                        }
                        editor.putInt(Prefs.KEY_SIDE_MARGIN_LEFT_DP, left[2])
                        editor.putInt(Prefs.KEY_SIDE_MARGIN_RIGHT_DP, right[2])
                    }
                    .apply()
                localPrefs.edit().putBoolean(KEY_LOCAL_DIRTY, false).apply()
            } else {
                applyValues(
                    enabled = prefs.getBoolean(Prefs.KEY_ENABLED, Prefs.DEFAULT_ENABLED),
                    offset = prefs.getInt(Prefs.KEY_OFFSET_Y_DP, Prefs.DEFAULT_OFFSET_Y_DP),
                    sizePercent = prefs.getInt(
                        Prefs.KEY_SIZE_PERCENT, Prefs.DEFAULT_SIZE_PERCENT,
                    ),
                    showFullLabel = prefs.getBoolean(
                        Prefs.KEY_SHOW_FULL_LABEL, Prefs.DEFAULT_SHOW_FULL_LABEL,
                    ),
                    hapticEnabled = prefs.getBoolean(
                        Prefs.KEY_HAPTIC_ENABLED, Prefs.DEFAULT_HAPTIC_ENABLED,
                    ),
                    hapticStrength = prefs.getInt(
                        Prefs.KEY_HAPTIC_STRENGTH, Prefs.DEFAULT_HAPTIC_STRENGTH,
                    ),
                    threeIslandCenter = prefs.getBoolean(
                        Prefs.KEY_THREE_ISLAND_CENTER,
                        Prefs.DEFAULT_THREE_ISLAND_CENTER,
                    ),
                    islandSideCenter = prefs.getBoolean(
                        Prefs.KEY_ISLAND_SIDE_CENTER,
                        Prefs.DEFAULT_ISLAND_SIDE_CENTER,
                    ),
                    hidePrivacy = prefs.getBoolean(
                        Prefs.KEY_HIDE_PRIVACY_WITH_ISLAND,
                        Prefs.DEFAULT_HIDE_PRIVACY_WITH_ISLAND,
                    ),
                    privacyStatusBarOnly = prefs.getBoolean(
                        Prefs.KEY_PRIVACY_HIDE_STATUS_BAR_ONLY,
                        Prefs.DEFAULT_PRIVACY_HIDE_STATUS_BAR_ONLY,
                    ),
                    privacyLeftMode = Prefs.readLeftSettings(prefs).first,
                    privacyLeftIcons = Prefs.readLeftSettings(prefs).second,
                    privacyLeftMargin = prefs.getInt(
                        Prefs.KEY_PRIVACY_LEFT_MARGIN_DP,
                        Prefs.DEFAULT_PRIVACY_LEFT_MARGIN_DP,
                    ),
                    privacyLockHide = prefs.getBoolean(
                        Prefs.KEY_PRIVACY_LOCK_HIDE,
                        Prefs.DEFAULT_PRIVACY_LOCK_HIDE,
                    ),
                    iosLocationArrow = prefs.getBoolean(
                        Prefs.KEY_IOS_LOCATION_ARROW,
                        Prefs.DEFAULT_IOS_LOCATION_ARROW,
                    ),
                    iosLocationArrowSizeSp = prefs.getInt(
                        Prefs.KEY_IOS_LOCATION_ARROW_SIZE_SP,
                        Prefs.DEFAULT_IOS_LOCATION_ARROW_SIZE_SP,
                    ),
                    iosLocationArrowDurationSec = prefs.getInt(
                        Prefs.KEY_IOS_LOCATION_ARROW_DURATION_SEC,
                        Prefs.DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC,
                    ),
                    iosLocationArrowOffsetYTenthDp = prefs.getInt(
                        Prefs.KEY_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
                        Prefs.DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
                    ),
                    locationSuppressMode = prefs.getBoolean(
                        Prefs.KEY_LOCATION_SUPPRESS_MODE,
                        Prefs.DEFAULT_LOCATION_SUPPRESS_MODE,
                    ),
                    marginLeft = Prefs.readMargins(prefs).first,
                    marginRight = Prefs.readMargins(prefs).second,
                )
            }
        }
    }

    private fun setStatus(text: String, level: Int) {
        statusText = text
        statusLevel = level
        if (::statusView.isInitialized) {
            statusView.text = text
            val palette = palette()
            statusDot.background = circleDrawable(
                when (level) {
                    LEVEL_OK -> palette.green
                    LEVEL_WARN -> palette.orange
                    else -> palette.secondary
                },
            )
        }
    }

    private fun applyValues(
        enabled: Boolean,
        offset: Int,
        sizePercent: Int,
        showFullLabel: Boolean = Prefs.DEFAULT_SHOW_FULL_LABEL,
        hapticEnabled: Boolean,
        hapticStrength: Int,
        threeIslandCenter: Boolean,
        islandSideCenter: Boolean,
        hidePrivacy: Boolean = Prefs.DEFAULT_HIDE_PRIVACY_WITH_ISLAND,
        privacyStatusBarOnly: Boolean = Prefs.DEFAULT_PRIVACY_HIDE_STATUS_BAR_ONLY,
        privacyLeftMode: Int = Prefs.LEFT_MODE_OFF,
        privacyLeftIcons: BooleanArray = Prefs.defaultLeftIcons(),
        privacyLeftMargin: Int = Prefs.DEFAULT_PRIVACY_LEFT_MARGIN_DP,
        privacyLockHide: Boolean = Prefs.DEFAULT_PRIVACY_LOCK_HIDE,
        iosLocationArrow: Boolean = Prefs.DEFAULT_IOS_LOCATION_ARROW,
        iosLocationArrowSizeSp: Int = Prefs.DEFAULT_IOS_LOCATION_ARROW_SIZE_SP,
        iosLocationArrowDurationSec: Int = Prefs.DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC,
        iosLocationArrowOffsetYTenthDp: Int = Prefs.DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
        locationSuppressMode: Boolean = Prefs.DEFAULT_LOCATION_SUPPRESS_MODE,
        marginLeft: IntArray = Prefs.DEFAULT_MARGIN_LEFT_DP,
        marginRight: IntArray = Prefs.DEFAULT_MARGIN_RIGHT_DP,
        animatePreview: Boolean = true,
    ) {
        applyingRemote = true
        curEnabled = enabled
        curOffset = offset.coerceIn(-Prefs.OFFSET_RANGE_DP, Prefs.OFFSET_RANGE_DP)
        curSize = sizePercent.coerceIn(Prefs.MIN_SIZE_PERCENT, Prefs.MAX_SIZE_PERCENT)
        curShowFullLabel = showFullLabel
        curHapticEnabled = hapticEnabled
        curHapticStrength = hapticStrength.coerceIn(
            Prefs.MIN_HAPTIC_STRENGTH, Prefs.MAX_HAPTIC_STRENGTH,
        )
        curThreeIslandCenter = threeIslandCenter
        curIslandSideCenter = islandSideCenter
        curHidePrivacy = hidePrivacy
        curPrivacyStatusBarOnly = privacyStatusBarOnly
        curPrivacyLeftMode = privacyLeftMode.coerceIn(
            Prefs.LEFT_MODE_OFF, Prefs.LEFT_MODE_HOME_LOCK,
        )
        curPrivacyLeftMove = curPrivacyLeftMode != Prefs.LEFT_MODE_OFF
        curPrivacyLeftIcons = BooleanArray(Prefs.LEFT_ICON_OPTIONS.size) { i ->
            privacyLeftIcons.getOrElse(i) {
                Prefs.LEFT_ICON_OPTIONS[i].defaultOn
            }
        }
        curPrivacyLeftMargin = privacyLeftMargin.coerceIn(
            Prefs.MIN_PRIVACY_LEFT_MARGIN_DP,
            Prefs.MAX_PRIVACY_LEFT_MARGIN_DP,
        )
        curPrivacyLockHide = privacyLockHide
        curIosLocationArrow = iosLocationArrow
        curIosLocationArrowSizeSp = iosLocationArrowSizeSp.coerceIn(
            Prefs.MIN_IOS_LOCATION_ARROW_SIZE_SP,
            Prefs.MAX_IOS_LOCATION_ARROW_SIZE_SP,
        )
        curIosLocationArrowDurationSec = iosLocationArrowDurationSec.coerceIn(
            Prefs.MIN_IOS_LOCATION_ARROW_DURATION_SEC,
            Prefs.MAX_IOS_LOCATION_ARROW_DURATION_SEC,
        )
        curIosLocationArrowOffsetYTenthDp =
            iosLocationArrowOffsetYTenthDp.coerceIn(
                Prefs.MIN_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
                Prefs.MAX_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
            )
        curLocationSuppressMode = locationSuppressMode
        curMarginLeft = IntArray(3) { state ->
            marginLeft.getOrElse(state) { Prefs.DEFAULT_MARGIN_LEFT_DP[state] }
                .coerceIn(Prefs.MIN_SIDE_MARGIN_DP, Prefs.MAX_LEFT_MARGIN_DP)
        }
        curMarginRight = IntArray(3) { state ->
            marginRight.getOrElse(state) { Prefs.DEFAULT_MARGIN_RIGHT_DP[state] }
                .coerceIn(Prefs.MIN_SIDE_MARGIN_DP, Prefs.MAX_SIDE_MARGIN_DP)
        }
        enabledSwitch.setChecked(enabled, animate = hasAppliedOnce)
        offsetSlider.setValue(curOffset)
        offsetValue.text = offsetText(curOffset)
        sizeSlider.setValue(curSize)
        sizeValue.text = sizeText(curSize)
        fullLabelSwitch.setChecked(curShowFullLabel, animate = hasAppliedOnce)
        preview.showFullLabel = curShowFullLabel
        hapticSwitch.setChecked(curHapticEnabled, animate = hasAppliedOnce)
        hapticSlider.setValue(curHapticStrength)
        hapticValue.text = hapticText(curHapticStrength)
        threeIslandSwitch.setChecked(curThreeIslandCenter, animate = hasAppliedOnce)
        sideCenterSwitch.setChecked(curIslandSideCenter, animate = hasAppliedOnce)
        privacyHideSwitch.setChecked(curHidePrivacy, animate = hasAppliedOnce)
        privacyStatusBarOnlySwitch.setChecked(
            curPrivacyStatusBarOnly, animate = hasAppliedOnce,
        )
        privacyStatusBarOnlyRow.alpha = if (curHidePrivacy) 1f else 0.35f
        privacyStatusBarOnlySwitch.isEnabled = curHidePrivacy
        refreshPrivacyLeftModeValue()
        privacyLockHideSwitch.setChecked(
            curPrivacyLockHide, animate = hasAppliedOnce,
        )
        iosLocationArrowSwitch.setChecked(
            curIosLocationArrow, animate = hasAppliedOnce,
        )
        iosLocationArrowSizeSlider.setValue(curIosLocationArrowSizeSp)
        iosLocationArrowSizeValue.text = "${curIosLocationArrowSizeSp} sp"
        iosLocationArrowSizeSlider.isEnabled = curIosLocationArrow
        iosLocationArrowDurationSlider.setValue(curIosLocationArrowDurationSec)
        iosLocationArrowDurationValue.text = "${curIosLocationArrowDurationSec} 秒"
        iosLocationArrowDurationSlider.isEnabled = curIosLocationArrow
        iosLocationArrowOffsetYSlider.setValue(curIosLocationArrowOffsetYTenthDp)
        iosLocationArrowOffsetYValue.text =
            arrowOffsetYText(curIosLocationArrowOffsetYTenthDp)
        iosLocationArrowOffsetYSlider.isEnabled = curIosLocationArrow
        preview.iosLocationArrowOffsetYTenthDp = curIosLocationArrowOffsetYTenthDp
        preview.iosLocationArrowSizeSp = curIosLocationArrowSizeSp
        preview.iosLocationArrowShown = curIosLocationArrow
        locationSuppressModeSwitch.setChecked(
            curLocationSuppressMode, animate = hasAppliedOnce,
        )
        privacyLeftIconSwitches.forEachIndexed { i, sw ->
            sw.setChecked(curPrivacyLeftIcons[i], animate = hasAppliedOnce)
            // Per-icon selection also drives lock-hide, so it
            // stays editable with left-move scope off.
            sw.isEnabled = curPrivacyLeftMove || curPrivacyLockHide
        }
        privacyLeftMarginSlider.setValue(curPrivacyLeftMargin)
        privacyLeftMarginValue.text = privacyLeftMarginText(curPrivacyLeftMargin)
        privacyLeftMoveBlock.alpha = 1f
        privacyLeftMarginSlider.isEnabled = curPrivacyLeftMove
        preview.setPrivacyLeftMove(
            curPrivacyLeftMove, curPrivacyLeftMargin,
            animate = animatePreview && hasAppliedOnce,
        )
        preview.setHidePrivacy(curHidePrivacy, animate = animatePreview && hasAppliedOnce)
        refreshMarginControls()
        // Margins are a resident baseline: always adjustable.
        sideMarginBlock.alpha = 1f
        marginLeftSlider.isEnabled = true
        marginRightSlider.isEnabled = true
        preview.sizePercent = curSize
        preview.offsetDp = curOffset
        preview.setShown(enabled, animate = animatePreview && hasAppliedOnce)
        preview.setThreeIsland(curThreeIslandCenter, animate = animatePreview && hasAppliedOnce)
        preview.setSideCenter(curIslandSideCenter, animate = animatePreview && hasAppliedOnce)
        preview.sideMarginLeftDp = curMarginLeft[curMarginState]
        preview.sideMarginRightDp = curMarginRight[curMarginState]
        preview.setMarginState(curMarginState, animate = animatePreview && hasAppliedOnce)
        slidersBlock.alpha = if (enabled) 1f else 0.35f
        sizeSlider.isEnabled = enabled
        offsetSlider.isEnabled = enabled
        fullLabelSwitch.isEnabled = enabled
        hapticSwitch.isEnabled = enabled
        hapticBlock.alpha = if (curHapticEnabled) 1f else 0.35f
        hapticSlider.isEnabled = enabled && curHapticEnabled
        refreshCategorySummaries()
        if (::bottomBar.isInitialized) bottomBar.invalidateBackdrop()
        applyingRemote = false
        hasAppliedOnce = true
    }

    private fun save(
        enabled: Boolean,
        offset: Int,
        sizePercent: Int,
        showFullLabel: Boolean,
        hapticEnabled: Boolean,
        hapticStrength: Int,
        threeIslandCenter: Boolean,
        islandSideCenter: Boolean,
        hidePrivacy: Boolean,
        privacyStatusBarOnly: Boolean,
        privacyLeftMode: Int,
        privacyLeftIcons: BooleanArray,
        privacyLeftMargin: Int,
        privacyLockHide: Boolean,
        iosLocationArrow: Boolean,
        iosLocationArrowSizeSp: Int = Prefs.DEFAULT_IOS_LOCATION_ARROW_SIZE_SP,
        iosLocationArrowDurationSec: Int = Prefs.DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC,
        iosLocationArrowOffsetYTenthDp: Int = Prefs.DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
        locationSuppressMode: Boolean,
        marginLeft: IntArray,
        marginRight: IntArray,
    ) {
        localPrefs.edit()
            .putBoolean(Prefs.KEY_ENABLED, enabled)
            .putInt(Prefs.KEY_OFFSET_Y_DP, offset)
            .putInt(Prefs.KEY_SIZE_PERCENT, sizePercent)
            .putBoolean(Prefs.KEY_SHOW_FULL_LABEL, showFullLabel)
            .putBoolean(Prefs.KEY_HAPTIC_ENABLED, hapticEnabled)
            .putInt(Prefs.KEY_HAPTIC_STRENGTH, hapticStrength)
            .putBoolean(Prefs.KEY_THREE_ISLAND_CENTER, threeIslandCenter)
            .putBoolean(Prefs.KEY_ISLAND_SIDE_CENTER, islandSideCenter)
            .putBoolean(Prefs.KEY_HIDE_PRIVACY_WITH_ISLAND, hidePrivacy)
            .putBoolean(
                Prefs.KEY_PRIVACY_HIDE_STATUS_BAR_ONLY, privacyStatusBarOnly,
            )
            .putBoolean(
                Prefs.KEY_PRIVACY_LEFT_MOVE,
                privacyLeftMode != Prefs.LEFT_MODE_OFF,
            )
            .putInt(Prefs.KEY_PRIVACY_LEFT_MODE, privacyLeftMode)
            .also { editor ->
                Prefs.LEFT_ICON_OPTIONS.forEachIndexed { i, option ->
                    editor.putBoolean(option.key, privacyLeftIcons[i])
                }
            }
            .putInt(Prefs.KEY_PRIVACY_LEFT_MARGIN_DP, privacyLeftMargin)
            .putBoolean(Prefs.KEY_PRIVACY_LOCK_HIDE, privacyLockHide)
            .putBoolean(Prefs.KEY_IOS_LOCATION_ARROW, iosLocationArrow)
            .putInt(Prefs.KEY_IOS_LOCATION_ARROW_SIZE_SP, iosLocationArrowSizeSp)
            .putInt(Prefs.KEY_IOS_LOCATION_ARROW_DURATION_SEC, iosLocationArrowDurationSec)
            .putInt(Prefs.KEY_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP, iosLocationArrowOffsetYTenthDp)
            .putBoolean(Prefs.KEY_LOCATION_SUPPRESS_MODE, locationSuppressMode)
            .also { editor ->
                for (state in 0..2) {
                    editor.putInt(Prefs.KEY_MARGIN_LEFT_DP[state], marginLeft[state])
                    editor.putInt(Prefs.KEY_MARGIN_RIGHT_DP[state], marginRight[state])
                }
                // Legacy keys mirror double-island+ for downgrade compat.
                editor.putInt(Prefs.KEY_SIDE_MARGIN_LEFT_DP, marginLeft[2])
                editor.putInt(Prefs.KEY_SIDE_MARGIN_RIGHT_DP, marginRight[2])
            }
            .putBoolean(KEY_LOCAL_DIRTY, remotePrefs == null)
            .apply()
        refreshCategorySummaries()
        remotePrefs?.edit()
            ?.putBoolean(Prefs.KEY_ENABLED, enabled)
            ?.putInt(Prefs.KEY_OFFSET_Y_DP, offset)
            ?.putInt(Prefs.KEY_SIZE_PERCENT, sizePercent)
            ?.putBoolean(Prefs.KEY_SHOW_FULL_LABEL, showFullLabel)
            ?.putBoolean(Prefs.KEY_HAPTIC_ENABLED, hapticEnabled)
            ?.putInt(Prefs.KEY_HAPTIC_STRENGTH, hapticStrength)
            ?.putBoolean(Prefs.KEY_THREE_ISLAND_CENTER, threeIslandCenter)
            ?.putBoolean(Prefs.KEY_ISLAND_SIDE_CENTER, islandSideCenter)
            ?.putBoolean(Prefs.KEY_HIDE_PRIVACY_WITH_ISLAND, hidePrivacy)
            ?.putBoolean(
                Prefs.KEY_PRIVACY_HIDE_STATUS_BAR_ONLY, privacyStatusBarOnly,
            )
            ?.putBoolean(
                Prefs.KEY_PRIVACY_LEFT_MOVE,
                privacyLeftMode != Prefs.LEFT_MODE_OFF,
            )
            ?.putInt(Prefs.KEY_PRIVACY_LEFT_MODE, privacyLeftMode)
            ?.also { editor ->
                Prefs.LEFT_ICON_OPTIONS.forEachIndexed { i, option ->
                    editor.putBoolean(option.key, privacyLeftIcons[i])
                }
            }
            ?.putInt(Prefs.KEY_PRIVACY_LEFT_MARGIN_DP, privacyLeftMargin)
            ?.putBoolean(Prefs.KEY_PRIVACY_LOCK_HIDE, privacyLockHide)
            ?.putBoolean(Prefs.KEY_IOS_LOCATION_ARROW, iosLocationArrow)
            ?.putInt(Prefs.KEY_IOS_LOCATION_ARROW_SIZE_SP, iosLocationArrowSizeSp)
            ?.putInt(Prefs.KEY_IOS_LOCATION_ARROW_DURATION_SEC, iosLocationArrowDurationSec)
            ?.putInt(Prefs.KEY_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP, iosLocationArrowOffsetYTenthDp)
            ?.putBoolean(Prefs.KEY_LOCATION_SUPPRESS_MODE, locationSuppressMode)
            ?.also { editor ->
                for (state in 0..2) {
                    editor.putInt(Prefs.KEY_MARGIN_LEFT_DP[state], marginLeft[state])
                    editor.putInt(Prefs.KEY_MARGIN_RIGHT_DP[state], marginRight[state])
                }
                editor.putInt(Prefs.KEY_SIDE_MARGIN_LEFT_DP, marginLeft[2])
                editor.putInt(Prefs.KEY_SIDE_MARGIN_RIGHT_DP, marginRight[2])
            }
            ?.apply()
    }

    private fun saveCurrent() =
        save(
            curEnabled, curOffset, curSize, curShowFullLabel,
            curHapticEnabled, curHapticStrength,
            curThreeIslandCenter, curIslandSideCenter,
            curHidePrivacy, curPrivacyStatusBarOnly,
            curPrivacyLeftMode, curPrivacyLeftIcons, curPrivacyLeftMargin,
            curPrivacyLockHide, curIosLocationArrow, curIosLocationArrowSizeSp, curIosLocationArrowDurationSec, curIosLocationArrowOffsetYTenthDp, curLocationSuppressMode,
            curMarginLeft, curMarginRight,
        )

    // 1.5.10: slider ticks used to run the full 71-put save
    // (local + remote apply + summary refresh) every tick.
    // Coalesce to at most one save per 100ms (leading +
    // trailing); preview/value text stay instant, switches
    // still save immediately via saveCurrent().
    private val saveHandler = Handler(Looper.getMainLooper())
    private var lastSaveMs = 0L
    private var pendingSave = false
    private val pendingSaveRunnable = Runnable {
        pendingSave = false
        lastSaveMs = SystemClock.uptimeMillis()
        saveCurrent()
    }

    private fun saveCurrentThrottled() {
        val now = SystemClock.uptimeMillis()
        if (now - lastSaveMs >= 100L) {
            saveHandler.removeCallbacks(pendingSaveRunnable)
            pendingSave = false
            lastSaveMs = now
            saveCurrent()
        } else if (!pendingSave) {
            pendingSave = true
            saveHandler.postDelayed(
                pendingSaveRunnable, 100L - (now - lastSaveMs),
            )
        }
    }

    override fun onPause() {
        super.onPause()
        if (pendingSave) {
            saveHandler.removeCallbacks(pendingSaveRunnable)
            pendingSave = false
            saveCurrent()
        }
    }

    private fun arrowOffsetYText(tenthDp: Int): String =
        if (tenthDp == 0) "0.0 dp（对齐）"
        else "%+.1f dp".format(tenthDp / 10f)

    private fun offsetText(offset: Int): String = when {
        offset == 0 -> "0 dp · 默认"
        offset > 0 -> "+$offset dp"
        else -> "$offset dp"
    }

    private fun privacyLeftMarginText(margin: Int): String =
        if (margin == Prefs.DEFAULT_PRIVACY_LEFT_MARGIN_DP) {
            "$margin dp · 默认"
        } else {
            "$margin dp"
        }

    private fun marginText(margin: Int, state: Int): String =
        if (margin == Prefs.DEFAULT_MARGIN_LEFT_DP[state]) {
            "$margin dp · 默认"
        } else {
            "$margin dp"
        }

    private fun marginStateName(state: Int): String = when (state) {
        Prefs.MARGIN_STATE_NONE -> "无岛"
        Prefs.MARGIN_STATE_SINGLE -> "单岛"
        else -> "双岛+"
    }

    /** Show the selected state's margins on sliders/titles/preview. */
    private fun refreshMarginControls() {
        val state = curMarginState
        marginLeftSlider.setValue(curMarginLeft[state])
        marginLeftValue.text = marginText(curMarginLeft[state], state)
        marginRightSlider.setValue(curMarginRight[state])
        marginRightValue.text = marginText(curMarginRight[state], state)
        marginLeftTitle.text = "状态栏左边距 · ${marginStateName(state)}"
        marginRightTitle.text = "状态栏右边距 · ${marginStateName(state)}"
        marginLeftSubtitle.text = when (state) {
            Prefs.MARGIN_STATE_NONE -> "没岛时时钟常驻向内收拢的边距（0–100dp，可调到居中），0 为原生位置"
            Prefs.MARGIN_STATE_SINGLE -> "只有一个岛时时钟向内收拢的边距（0–100dp），过大自动钳制不压岛，0 为原生位置"
            else -> "双岛/三岛时时钟向内收拢的边距（0–100dp），过大自动钳制不压岛，0 为原生位置"
        }
        marginRightSubtitle.text = when (state) {
            Prefs.MARGIN_STATE_NONE -> "没岛时信号/5G/电量常驻向内收拢的边距，0 为原生位置"
            Prefs.MARGIN_STATE_SINGLE -> "只有一个岛时信号/5G/电量向内收拢的边距，0 为原生位置"
            else -> "双岛/三岛时信号/5G/电量向内收拢的边距，0 为原生位置"
        }
        val palette = palette()
        marginSegmentViews.forEachIndexed { index, view ->
            val selected = index == state
            view.background = roundedDrawable(
                if (selected) palette.accent else Color.TRANSPARENT, dp(9),
            )
            view.setTextColor(if (selected) Color.WHITE else palette.text)
        }
        if (::preview.isInitialized) {
            preview.sideMarginLeftDp = curMarginLeft[state]
            preview.sideMarginRightDp = curMarginRight[state]
        }
    }

    private fun hapticText(strength: Int): String =
        if (strength == Prefs.DEFAULT_HAPTIC_STRENGTH) {
            "$strength 档 · 默认"
        } else {
            "$strength 档"
        }

    private fun sizeText(sizePercent: Int): String =
        if (sizePercent == Prefs.DEFAULT_SIZE_PERCENT) {
            "$sizePercent% · 默认"
        } else {
            "$sizePercent%"
        }

    private fun isDark(): Boolean = when (curDarkMode) {
        DARK_MODE_LIGHT -> false
        DARK_MODE_DARK -> true
        else -> (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun palette(): Palette = Palette.of(isDark(), curThemeStyle)

    // ------------------------------------------------------------------
    // Layout
    // ------------------------------------------------------------------

    private fun buildLayout(): View {
        val palette = palette()
        applyWindowTheme(palette)

        homePage = buildHomePage(palette)
        aboutPage = buildAboutPage(palette)
        homePage.visibility = if (curTab == 0) View.VISIBLE else View.GONE
        aboutPage.visibility = if (curTab == 1) View.VISIBLE else View.GONE

        // Pages live in their own container so the bottom bar can capture
        // exactly what scrolls beneath it for its frosted-glass backdrop.
        val content = FrameLayout(this).apply {
            addView(
                homePage,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            addView(
                aboutPage,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        bottomBar = BottomBarView(this, palette).apply {
            liquidGlass = curLiquidGlass
            layoutParams = FrameLayout.LayoutParams(dp(248), dp(62)).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(22)
            }
            backdropSource = content
            setSelected(curTab, animate = false)
            onTabSelected = { index -> switchTab(index) }
        }
        homeScroll?.setOnScrollChangeListener { _, _, _, _, _ ->
            bottomBar.invalidateBackdrop()
        }
        subScrolls.forEach { scroll ->
            scroll.setOnScrollChangeListener { _, _, _, _, _ ->
                bottomBar.invalidateBackdrop()
            }
        }
        (aboutPage as ScrollView).setOnScrollChangeListener { _, _, _, _, _ ->
            bottomBar.invalidateBackdrop()
        }

        return FrameLayout(this).apply {
            setBackgroundColor(palette.pageBg)
            // Let the bar's capsule-shaped elevation shadow fall outside
            // its bounds without being clipped into a rectangle.
            clipChildren = false
            clipToPadding = false
            addView(
                content,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            addView(bottomBar)
        }
    }

    private fun switchTab(index: Int) {
        if (index == curTab) {
            // Re-tapping 首页 from a category sub-page returns to the
            // category home (preview moves back with it).
            if (index == 0 && curSubPage >= 0) showSubPage(-1)
            return
        }
        val incoming = if (index == 0) homePage else aboutPage
        val outgoing = if (index == 0) aboutPage else homePage
        curTab = index
        bottomBar.setSelected(index, animate = true)
        val direction = if (index == 1) 1f else -1f
        incoming.visibility = View.VISIBLE
        incoming.alpha = 0f
        incoming.translationX = dp(28) * direction
        incoming.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(300)
            .setInterpolator(PathInterpolator(0.32f, 0.72f, 0f, 1f))
            .setUpdateListener { bottomBar.invalidateBackdrop() }
            .start()
        outgoing.animate()
            .alpha(0f)
            .translationX(dp(28) * -direction)
            .setDuration(220)
            .setInterpolator(PathInterpolator(0.32f, 0.72f, 0f, 1f))
            .withEndAction {
                outgoing.visibility = View.GONE
                outgoing.alpha = 1f
                outgoing.translationX = 0f
            }
            .start()
    }

    private fun buildHomePage(palette: Palette): View {

        // 1.3.7: category home + four sub-pages. `root` is reassigned
        // per section below so every existing control block keeps its
        // exact construction/wiring; only the parent changes.
        val homeRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(52), dp(20), dp(116))
        }
        val returnRoot = subPageRoot(
            palette, "状态栏返回", "跨应用跳转后的返回入口：开关、完整包名、大小、位移与震动",
        )
        val islandRoot = subPageRoot(
            palette, "超级岛", "双岛/三岛居中、岛两侧内容居中",
        )
        val marginRoot = subPageRoot(
            palette, "边距布局", "无岛 / 单岛 / 双岛+ 三套左右边距，独立保存、自动切换",
        )
        val privacyRoot = subPageRoot(
            palette, "隐私图标", "图标左置：启用范围、逐图标选择、边距，有岛时自动隐藏",
        )
        val appearanceRoot = subPageRoot(
            palette, "外观 / 主题", "深浅色模式、液态玻璃底栏与主题样式，只影响本设置页外观",
        )
        var root = homeRoot

        // Header
        root.addView(label("HyperTlovez", 34f, palette.text, weight = 700))
        root.addView(
            label("状态栏返回 · 仿 iOS 体验", 15f, palette.secondary).apply {
                setPadding(0, dp(2), 0, 0)
            },
        )

        // Live preview
        root.addView(sectionLabel("实时预览", palette))
        preview = PreviewView(this, previewDark).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(112),
            )
            onThemeChanged = { dark -> previewDark = dark }
            onEntryTap = {
                if (curEnabled && curHapticEnabled) {
                    Haptics.tap(this@MainActivity, curHapticStrength)
                }
            }
            contentDescription = "状态栏返回效果预览，点按切换深浅底色，点入口试震"
        }
        val homePreviewSlot = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(112),
            )
            addView(preview)
        }
        root.addView(homePreviewSlot)
        // Sub-page preview slots: the same live PreviewView is moved
        // into the open sub-page so adjustments preview in place, and
        // moved back home on return (state already synced).
        val subPreviewSlots = listOf(returnRoot, islandRoot, marginRoot, privacyRoot, appearanceRoot)
            .map { subRoot ->
                FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(112),
                    ).apply { topMargin = dp(18) }
                }.also { subRoot.addView(it) }
            }
        previewSlots = listOf(homePreviewSlot) + subPreviewSlots
        root.addView(
            label("点预览卡切换深 / 浅底色，点左上角入口试震", 12.5f, palette.secondary)
                .apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(8), 0, 0)
                },
        )

        // Category entries (1.3.7): icon tile + title + live summary
        // + chevron; tapping opens the matching sub-page.
        root.addView(sectionLabel("功能分类", palette))
        val categoryCard = card(palette)
        root.addView(categoryCard)
        val summaries = mutableListOf<TextView>()
        val categories = listOf(
            Triple(CategoryIconView.KIND_RETURN, "状态栏返回", palette.accent),
            Triple(CategoryIconView.KIND_ISLAND, "超级岛", Color.rgb(0x5E, 0x5C, 0xE6)),
            Triple(CategoryIconView.KIND_MARGINS, "边距布局", Color.rgb(0xFF, 0x95, 0x00)),
            Triple(CategoryIconView.KIND_PRIVACY, "隐私图标", palette.green),
            Triple(
                CategoryIconView.KIND_APPEARANCE, "外观 / 主题",
                Color.rgb(0xBF, 0x5A, 0xF2),
            ),
        )
        categories.forEachIndexed { index, (kind, title, color) ->
            if (index > 0) categoryCard.addView(divider(palette, insetDp = 66))
            val summary = label("", 13f, palette.secondary).apply {
                setPadding(0, dp(2), dp(10), 0)
                maxLines = 2
            }
            summaries += summary
            categoryCard.addView(
                categoryRow(palette, kind, color, title, summary) {
                    showSubPage(index)
                },
            )
        }
        categorySummaries = summaries

        // Controls group -> 状态栏返回 sub-page
        root = returnRoot
        val controls = card(palette)
        root.addView(controls)

        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val switchTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        switchTexts.addView(label("状态栏返回", 17f, palette.text, weight = 600))
        switchTexts.addView(
            label(
                "在 A 应用点 B 的消息弹窗进入 B 后，左上角持续出现返回 A 的入口；" +
                    "回桌面或点入口后消失，时钟复原",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        enabledSwitch = IosSwitch(this, palette)
        switchRow.addView(switchTexts)
        switchRow.addView(enabledSwitch)
        controls.addView(switchRow)

        slidersBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        controls.addView(slidersBlock)

        slidersBlock.addView(divider(palette))
        sizeValue = label(sizeText(Prefs.DEFAULT_SIZE_PERCENT), 15f, palette.accent, weight = 600)
        sizeSlider = IosSlider(
            this, palette,
            min = Prefs.MIN_SIZE_PERCENT,
            max = Prefs.MAX_SIZE_PERCENT,
            defaultValue = Prefs.DEFAULT_SIZE_PERCENT,
        )
        slidersBlock.addView(
            sliderRow(
                palette,
                title = "入口大小",
                subtitle = "相对状态栏时钟字号的比例，80% 为参考图大小",
                valueView = sizeValue,
                slider = sizeSlider,
                minLabel = "${Prefs.MIN_SIZE_PERCENT}%",
                maxLabel = "${Prefs.MAX_SIZE_PERCENT}%",
            ),
        )

        slidersBlock.addView(divider(palette))
        offsetValue = label(offsetText(0), 15f, palette.accent, weight = 600)
        offsetSlider = IosSlider(
            this, palette,
            min = -Prefs.OFFSET_RANGE_DP,
            max = Prefs.OFFSET_RANGE_DP,
            defaultValue = Prefs.DEFAULT_OFFSET_Y_DP,
        )
        slidersBlock.addView(
            sliderRow(
                palette,
                title = "上下位移",
                subtitle = "入口相对默认位置上下微调，正数下移、负数上移",
                valueView = offsetValue,
                slider = offsetSlider,
                minLabel = "-${Prefs.OFFSET_RANGE_DP} dp",
                maxLabel = "+${Prefs.OFFSET_RANGE_DP} dp",
            ),
        )

        // Full app name (1.3.6, user feedback): switch inside
        // slidersBlock so it dims/disables with the feature.
        slidersBlock.addView(divider(palette))
        val fullLabelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val fullLabelTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        fullLabelTexts.addView(label("显示完整包名", 17f, palette.text, weight = 600))
        fullLabelTexts.addView(
            label(
                "开启后返回入口显示完整软件名、不截断（过长时字号自动微缩）；" +
                    "关闭保持原有逻辑，长名只显示前 3 个字 +「…」",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        fullLabelSwitch = IosSwitch(this, palette).apply {
            contentDescription = "显示完整包名开关"
        }
        fullLabelRow.addView(fullLabelTexts)
        fullLabelRow.addView(fullLabelSwitch)
        slidersBlock.addView(fullLabelRow)

        // Tap haptic (1.0.8): switch + strength, inside slidersBlock so
        // the whole group dims/disables together with the feature.
        slidersBlock.addView(divider(palette))
        val hapticRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val hapticTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        hapticTexts.addView(label("点击震动", 17f, palette.text, weight = 600))
        hapticTexts.addView(
            label(
                "点返回入口时轻震一下确认点中；不受系统触感开关与静音模式影响，只由这里控制，拖滑杆或点预览入口可试震",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        hapticSwitch = IosSwitch(this, palette).apply {
            contentDescription = "点击震动开关"
        }
        hapticRow.addView(hapticTexts)
        hapticRow.addView(hapticSwitch)
        slidersBlock.addView(hapticRow)

        hapticBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        slidersBlock.addView(hapticBlock)
        hapticBlock.addView(divider(palette))
        hapticValue = label(
            hapticText(Prefs.DEFAULT_HAPTIC_STRENGTH), 15f, palette.accent, weight = 600,
        )
        hapticSlider = IosSlider(
            this, palette,
            min = Prefs.MIN_HAPTIC_STRENGTH,
            max = Prefs.MAX_HAPTIC_STRENGTH,
            defaultValue = Prefs.DEFAULT_HAPTIC_STRENGTH,
        )
        hapticBlock.addView(
            sliderRow(
                palette,
                title = "震动强度",
                subtitle = "1 档最轻，默认即最轻档",
                valueView = hapticValue,
                slider = hapticSlider,
                minLabel = "轻",
                maxLabel = "强",
            ),
        )

        // Three-island centering (1.1.0): independent of status-bar
        // return; the entry anchor never follows the squeezed clock.
        root = islandRoot
        val islandCard = card(palette)
        root.addView(islandCard)
        val islandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val islandTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        islandTexts.addView(label("双岛/三岛居中", 17f, palette.text, weight = 600))
        islandTexts.addView(
            label(
                "检测到双岛或三岛共存时，岛组整体居中，时钟按岛组长度往左挤；" +
                    "返回入口锚点独立、不被挤掉。岛减少后岛组与时钟平滑恢复",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        threeIslandSwitch = IosSwitch(this, palette).apply {
            contentDescription = "双岛三岛居中开关"
        }
        islandRow.addView(islandTexts)
        islandRow.addView(threeIslandSwitch)
        islandCard.addView(islandRow)
        islandCard.addView(divider(palette))
        // Island side centering (1.2.1): independent switch; notes
        // spell out coexistence and the off behaviour.
        val sideRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val sideTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        sideTexts.addView(label("岛两侧内容居中", 17f, palette.text, weight = 600))
        sideTexts.addView(
            label(
                "有岛时，时钟与信号/电量分别居于屏幕边缘与岛的中间，" +
                    "单岛也生效。与状态栏返回、双岛/三岛居中共存：岛组先居中，" +
                    "两侧再按岛缘居中，返回入口锚点独立、不被挤掉。" +
                    "关掉后两侧平滑回到下方自定义边距位置，不影响岛居中；" +
                    "边距按岛数量分三套独立保存：无岛、单岛、双岛+，" +
                    "在下方分段里分别调，岛数量变化时自动切换并平滑过渡。" +
                    "边距是常驻基准：没岛、岛展开或关掉居中时，时钟与" +
                    "信号/电量停在「无岛」边距位置，居中与返回上挤在其上叠加，" +
                    "边距调 0 即原生位置。状态栏其余功能不受影响；" +
                    "若其他模块也改状态栏两侧位置，可能互相影响",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        sideCenterSwitch = IosSwitch(this, palette).apply {
            contentDescription = "岛两侧内容居中开关"
        }
        sideRow.addView(sideTexts)
        sideRow.addView(sideCenterSwitch)
        islandCard.addView(sideRow)
        // Privacy icons with island (1.2.7): fade the left-moved
        // mute/zen/... icons while any island shows, so they never
        // overlap the squeezed clock; no island -> they show again.
        val privacyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val privacyTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        privacyTexts.addView(label("有岛时隐藏隐私图标", 17f, palette.text, weight = 600))
        privacyTexts.addView(
            label(
                "单岛、双岛/三岛时，淡出时钟旁左移的静音、勿扰等隐私图标，" +
                    "避免与挤压后的时钟重叠；没岛时自动显示。只认左移图标容器，" +
                    "不碰时钟、返回入口、通知与信号电量；没找到容器则不隐藏。" +
                    "图标位置保留、布局不跳动，与边距和居中共存",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        privacyHideSwitch = IosSwitch(this, palette).apply {
            contentDescription = "有岛时隐藏隐私图标开关"
        }
        privacyRow.addView(privacyTexts)
        privacyRow.addView(privacyHideSwitch)
        // Privacy icon left-move (1.4.5, user feedback): our own
        // implementation; icons sit right of the clock and follow
        // its displacement exactly. Default off -- other modules'
        // left-move must be disabled first.
        val leftMoveRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val leftMoveTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        leftMoveTexts.addView(label("图标左置", 17f, palette.text, weight = 600))
        leftMoveTexts.addView(
            label(
                "将选中的图标移到时钟右侧，并跟随时钟挤压与边距" +
                    "一起位移，不再错位；有岛时配合下方隐藏" +
                    "自动淡出。开启前请先关掉 HyperTweak、米客等其他" +
                    "模块的同类图标左移，避免两个模块抢同一批图标。" +
                    "找不到图标容器时不移动、不影响其他功能",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        leftMoveRow.addView(leftMoveTexts)
        privacyLeftMoveBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        privacyLeftMarginValue = label(
            privacyLeftMarginText(Prefs.DEFAULT_PRIVACY_LEFT_MARGIN_DP),
            15f, palette.accent, weight = 600,
        )
        privacyLeftMarginSlider = IosSlider(
            this, palette,
            min = Prefs.MIN_PRIVACY_LEFT_MARGIN_DP,
            max = Prefs.MAX_PRIVACY_LEFT_MARGIN_DP,
            defaultValue = Prefs.DEFAULT_PRIVACY_LEFT_MARGIN_DP,
        )
        // 1.5.0 enable scope as a dropdown row (reference layout):
        // title + subtitle left, current value + chevron right,
        // floating check menu -- same component as theme choices.
        privacyLeftModeValue = label(
            privacyLeftModeName(curPrivacyLeftMode), 15f, palette.secondary,
        )
        privacyLeftMoveBlock.addView(
            choiceRow(
                palette, "启用范围", privacyLeftModeValue,
                subtitle = "将选中的图标移到时钟右侧",
            ) { anchor ->
                showChoiceMenu(
                    palette, anchor,
                    listOf("关闭", "主屏状态栏", "主屏和锁屏"),
                    curPrivacyLeftMode,
                ) { chosen ->
                    if (chosen != curPrivacyLeftMode) {
                        curPrivacyLeftMode = chosen
                        curPrivacyLeftMove = chosen != Prefs.LEFT_MODE_OFF
                        refreshPrivacyLeftModeValue()
                        privacyLeftMarginSlider.isEnabled = curPrivacyLeftMove
                        privacyLeftIconSwitches.forEach {
                            it.isEnabled =
                                curPrivacyLeftMove || curPrivacyLockHide
                        }
                        preview.setPrivacyLeftMove(
                            curPrivacyLeftMove, curPrivacyLeftMargin,
                            animate = true,
                        )
                        if (!applyingRemote) saveCurrent()
                    }
                }
            },
        )
        privacyLeftMoveBlock.addView(
            label(
                "移走的图标会从右侧隐藏，显示在时钟右边的容器里，" +
                    "跟随时钟挤压与边距一起位移；" +
                    "选「主屏状态栏」时锁屏不左移，" +
                    "选「主屏和锁屏」时两边都左移" +
                    "（锁屏隐藏开启时锁屏一律不显示）",
                13f, palette.secondary,
            ).apply { setPadding(dp(16), dp(2), dp(16), dp(4)) },
        )
        // 1.5.1 lockscreen hide (default on, independent of the
        // left-move scope): selected icons never show on the
        // lockscreen -- no left clones, right originals hidden.
        val lockHideRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val lockHideTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            )
        }
        lockHideTexts.addView(
            label("锁屏隐藏隐私图标", 17f, palette.text, weight = 600),
        )
        lockHideTexts.addView(
            label(
                "开启后锁屏不显示下方选中的隐私图标：左侧不克隆、" +
                    "右侧原图标也隐藏，与启用范围无关（范围关闭也生效）。" +
                    "关闭后锁屏按启用范围显示：选「主屏和锁屏」时锁屏左移，" +
                    "其余档位锁屏显示右侧原图标",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        privacyLockHideSwitch = IosSwitch(this, palette).apply {
            contentDescription = "锁屏隐藏隐私图标开关"
            onCheckedChange = { checked ->
                curPrivacyLockHide = checked
                privacyLeftIconSwitches.forEach {
                    it.isEnabled = curPrivacyLeftMove || checked
                }
                if (!applyingRemote) saveCurrent()
            }
        }
        lockHideRow.addView(lockHideTexts)
        lockHideRow.addView(privacyLockHideSwitch)
        privacyLeftMoveBlock.addView(divider(palette))
        privacyLeftMoveBlock.addView(lockHideRow)
        privacyLeftMoveBlock.addView(divider(palette))
        // 1.5.25 iOS location arrow (default on): location use
        // starts -> plain arrow ~2s -> arrow disappears and the
        // system location icon shows. Needs a left-moved
        // location icon (ours or HyperTweak's).
        val locArrowRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val locArrowTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            )
        }
        locArrowTexts.addView(
            label("iOS 定位箭头", 17f, palette.text, weight = 600),
        )
        locArrowTexts.addView(
            label(
                "调用位置信息时，时钟旁先出现约 2 秒 iOS 定位箭头" +
                    "（跟随状态栏反色，时钟同步挤压让位），随后箭头消失、" +
                    "显示系统自带的位置隐私图标；定位结束重置，下次定位再播。" +
                    "需要定位图标已左置（本模块图标左置或 HyperTweak 左移均可），" +
                    "没左置时不生效、不影响其他功能",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        iosLocationArrowSwitch = IosSwitch(this, palette).apply {
            contentDescription = "iOS 定位箭头开关"
            onCheckedChange = { checked ->
                curIosLocationArrow = checked
                if (::iosLocationArrowSizeSlider.isInitialized) {
                    iosLocationArrowSizeSlider.isEnabled = checked
                }
                if (::iosLocationArrowDurationSlider.isInitialized) {
                    iosLocationArrowDurationSlider.isEnabled = checked
                }
                if (::iosLocationArrowOffsetYSlider.isInitialized) {
                    iosLocationArrowOffsetYSlider.isEnabled = checked
                }
                if (::preview.isInitialized) preview.iosLocationArrowShown = checked
                if (!applyingRemote) saveCurrent()
            }
        }
        locArrowRow.addView(locArrowTexts)
        locArrowRow.addView(iosLocationArrowSwitch)
        privacyLeftMoveBlock.addView(locArrowRow)
        privacyLeftMoveBlock.addView(divider(palette))
        iosLocationArrowSizeValue = label(
            "${Prefs.DEFAULT_IOS_LOCATION_ARROW_SIZE_SP} sp", 15f, palette.accent, weight = 600,
        )
        iosLocationArrowSizeSlider = IosSlider(
            this, palette,
            min = Prefs.MIN_IOS_LOCATION_ARROW_SIZE_SP,
            max = Prefs.MAX_IOS_LOCATION_ARROW_SIZE_SP,
            defaultValue = Prefs.DEFAULT_IOS_LOCATION_ARROW_SIZE_SP,
        )
        privacyLeftMoveBlock.addView(
            sliderRow(
                palette,
                title = "定位箭头大小",
                subtitle = "单独调节蓝色定位箭头大小，不影响其他隐私图标；上方预览实时显示，默认 15 sp",
                valueView = iosLocationArrowSizeValue,
                slider = iosLocationArrowSizeSlider,
                minLabel = "${Prefs.MIN_IOS_LOCATION_ARROW_SIZE_SP} sp",
                maxLabel = "${Prefs.MAX_IOS_LOCATION_ARROW_SIZE_SP} sp",
            ),
        )
        iosLocationArrowDurationValue = label(
            "${Prefs.DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC} 秒", 15f, palette.accent, weight = 600,
        )
        iosLocationArrowDurationSlider = IosSlider(
            this, palette,
            min = Prefs.MIN_IOS_LOCATION_ARROW_DURATION_SEC,
            max = Prefs.MAX_IOS_LOCATION_ARROW_DURATION_SEC,
            defaultValue = Prefs.DEFAULT_IOS_LOCATION_ARROW_DURATION_SEC,
        )
        privacyLeftMoveBlock.addView(
            sliderRow(
                palette,
                title = "定位箭头显示时长",
                subtitle = "蓝色定位箭头显示多久后消失、换系统位置图标，默认 2 秒，可调长到 5 秒等",
                valueView = iosLocationArrowDurationValue,
                slider = iosLocationArrowDurationSlider,
                minLabel = "${Prefs.MIN_IOS_LOCATION_ARROW_DURATION_SEC} 秒",
                maxLabel = "${Prefs.MAX_IOS_LOCATION_ARROW_DURATION_SEC} 秒",
            ),
        )
        iosLocationArrowOffsetYValue = label(
            arrowOffsetYText(Prefs.DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP),
            15f, palette.accent, weight = 600,
        )
        iosLocationArrowOffsetYSlider = IosSlider(
            this, palette,
            min = Prefs.MIN_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
            max = Prefs.MAX_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
            defaultValue = Prefs.DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP,
        )
        privacyLeftMoveBlock.addView(
            sliderRow(
                palette,
                title = "定位箭头上下位置",
                subtitle = "默认与时间对齐；负值上移、正值下移，上方预览实时显示",
                valueView = iosLocationArrowOffsetYValue,
                slider = iosLocationArrowOffsetYSlider,
                minLabel = "-6.0 dp",
                maxLabel = "+6.0 dp",
            ),
        )
        privacyLeftMoveBlock.addView(divider(palette))
        // 1.5.32: location suppresses mode icons (default on).
        val suppressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val suppressTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            )
        }
        suppressTexts.addView(
            label("定位时隐藏模式图标", 17f, palette.text, weight = 600),
        )
        suppressTexts.addView(
            label(
                "静音、勿扰图标显示时若位置被调用，先暂时隐藏模式图标、" +
                    "只显示位置图标，避免两个图标把时钟挤太开；" +
                    "定位结束后模式图标丝滑恢复显示",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        locationSuppressModeSwitch = IosSwitch(this, palette).apply {
            contentDescription = "定位时隐藏模式图标开关"
            onCheckedChange = { checked ->
                curLocationSuppressMode = checked
                if (!applyingRemote) saveCurrent()
            }
        }
        suppressRow.addView(suppressTexts)
        suppressRow.addView(locationSuppressModeSwitch)
        privacyLeftMoveBlock.addView(suppressRow)
        privacyLeftMoveBlock.addView(divider(palette))
        privacyLeftMoveBlock.addView(
            sliderRow(
                palette,
                title = "隐私图标边距",
                subtitle = "调节左移的静音、勿扰等图标与时钟的间距（-8–24dp），0 为原生间距，实时生效，预览同步",
                valueView = privacyLeftMarginValue,
                slider = privacyLeftMarginSlider,
                minLabel = "${Prefs.MIN_PRIVACY_LEFT_MARGIN_DP} dp",
                maxLabel = "${Prefs.MAX_PRIVACY_LEFT_MARGIN_DP} dp",
            ),
        )
        // Per-icon toggles (defaults: zen/volume/location on).
        privacyLeftMoveBlock.addView(
            label(
                "选择要左置的图标，关掉的图标留在右侧、系统隐藏照常生效",
                12.5f, palette.secondary,
            ).apply { setPadding(dp(16), dp(6), dp(16), dp(2)) },
        )
        privacyLeftIconSwitches = Prefs.LEFT_ICON_OPTIONS.mapIndexed { i, option ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
            }
            row.addView(
                label(
                    option.label.take(1), 13f, palette.accent, weight = 600,
                ).apply {
                    gravity = Gravity.CENTER
                    background = roundedDrawable(palette.switchOff, dp(14))
                    layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                        .apply { marginEnd = dp(12) }
                },
            )
            row.addView(
                label(option.label, 16f, palette.text).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                    )
                },
            )
            val sw = IosSwitch(this, palette).apply {
                contentDescription = "图标左置：${option.label}"
                onCheckedChange = { checked ->
                    curPrivacyLeftIcons[i] = checked
                    if (!applyingRemote) saveCurrent()
                }
            }
            row.addView(sw)
            privacyLeftMoveBlock.addView(divider(palette))
            privacyLeftMoveBlock.addView(row)
            sw
        }
        val privacyCard = card(palette)
        privacyRoot.addView(privacyCard)
        privacyCard.addView(leftMoveRow)
        privacyCard.addView(privacyLeftMoveBlock)
        privacyCard.addView(divider(palette))
        privacyCard.addView(privacyRow)
        privacyCard.addView(divider(palette))
        privacyStatusBarOnlyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val privacyOnlyTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        privacyOnlyTexts.addView(
            label("只隐藏状态栏，不隐藏控制中心", 17f, palette.text, weight = 600),
        )
        privacyOnlyTexts.addView(
            label(
                "开：只隐藏状态栏的隐私图标，下拉控制中心顶部依然显示；" +
                    "关：控制中心顶部的同类图标也一起隐藏。没岛时两边都显示",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        privacyStatusBarOnlySwitch = IosSwitch(this, palette).apply {
            contentDescription = "只隐藏状态栏不隐藏控制中心开关"
        }
        privacyStatusBarOnlyRow.addView(privacyOnlyTexts)
        privacyStatusBarOnlyRow.addView(privacyStatusBarOnlySwitch)
        privacyCard.addView(privacyStatusBarOnlyRow)

        // Status-bar side margins (1.2.2; 1.2.3 per island-count
        // state): segmented selector switches which state's pair the
        // two sliders edit; preview follows the selected state.
        sideMarginBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val marginCard = card(palette)
        marginRoot.addView(marginCard)
        marginCard.addView(sideMarginBlock)
        val segmentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedDrawable(palette.switchOff, dp(11))
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(dp(16), dp(14), dp(16), dp(2)) }
        }
        marginSegmentViews = listOf("无岛", "单岛", "双岛+").mapIndexed { index, name ->
            label(name, 14f, palette.text, weight = 600).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(7), 0, dp(7))
                isClickable = true
                contentDescription = "边距状态：$name"
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                )
                setOnClickListener {
                    curMarginState = index
                    refreshMarginControls()
                    preview.setMarginState(index, animate = true)
                }
            }.also { segmentRow.addView(it) }
        }
        sideMarginBlock.addView(segmentRow)
        sideMarginBlock.addView(
            label(
                "三套边距独立保存，岛数量变化时自动切换；当前编辑的是所选状态",
                12.5f, palette.secondary,
            ).apply { setPadding(dp(16), dp(6), dp(16), 0) },
        )
        marginLeftValue = label(
            marginText(
                Prefs.DEFAULT_MARGIN_LEFT_DP[Prefs.MARGIN_STATE_MULTI],
                Prefs.MARGIN_STATE_MULTI,
            ),
            15f, palette.accent, weight = 600,
        )
        marginLeftSlider = IosSlider(
            this, palette,
            min = Prefs.MIN_SIDE_MARGIN_DP,
            max = Prefs.MAX_LEFT_MARGIN_DP,
            defaultValue = Prefs.DEFAULT_SIDE_MARGIN_DP,
        )
        sideMarginBlock.addView(
            sliderRow(
                palette,
                title = "状态栏左边距 · 双岛+",
                subtitle = "双岛/三岛时时钟向内收拢的边距（0–100dp），过大自动钳制不压岛，0 为原生位置",
                valueView = marginLeftValue,
                slider = marginLeftSlider,
                minLabel = "${Prefs.MIN_SIDE_MARGIN_DP} dp",
                maxLabel = "${Prefs.MAX_LEFT_MARGIN_DP} dp",
                onTitle = { marginLeftTitle = it },
                onSubtitle = { marginLeftSubtitle = it },
            ),
        )
        sideMarginBlock.addView(divider(palette))
        marginRightValue = label(
            marginText(
                Prefs.DEFAULT_MARGIN_RIGHT_DP[Prefs.MARGIN_STATE_MULTI],
                Prefs.MARGIN_STATE_MULTI,
            ),
            15f, palette.accent, weight = 600,
        )
        marginRightSlider = IosSlider(
            this, palette,
            min = Prefs.MIN_SIDE_MARGIN_DP,
            max = Prefs.MAX_SIDE_MARGIN_DP,
            defaultValue = Prefs.DEFAULT_SIDE_MARGIN_DP,
        )
        sideMarginBlock.addView(
            sliderRow(
                palette,
                title = "状态栏右边距 · 双岛+",
                subtitle = "双岛/三岛时信号/5G/电量向内收拢的边距，0 为原生位置",
                valueView = marginRightValue,
                slider = marginRightSlider,
                minLabel = "${Prefs.MIN_SIDE_MARGIN_DP} dp",
                maxLabel = "${Prefs.MAX_SIDE_MARGIN_DP} dp",
                onTitle = { marginRightTitle = it },
                onSubtitle = { marginRightSubtitle = it },
            ),
        )


        // Appearance / theme (1.4.0): dark mode + liquid-glass bar +
        // theme style, modelled on the reference settings pages
        // (dropdown rows with a floating check menu). Local only.
        root = appearanceRoot
        root.addView(sectionLabel("深浅色模式", palette))
        val appearanceCard = card(palette)
        root.addView(appearanceCard)
        darkModeValue = label(darkModeName(curDarkMode), 15f, palette.secondary)
        appearanceCard.addView(
            choiceRow(palette, "深浅色模式", darkModeValue) { anchor ->
                showChoiceMenu(
                    palette, anchor,
                    listOf("跟随系统", "浅色", "深色"), curDarkMode,
                ) { chosen ->
                    if (chosen != curDarkMode) {
                        curDarkMode = chosen
                        saveAppearance()
                        rebuildUiPreservingPage()
                    }
                }
            },
        )
        appearanceCard.addView(divider(palette))
        val liquidRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val liquidTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        liquidTexts.addView(label("液态玻璃底栏", 17f, palette.text, weight = 600))
        liquidTexts.addView(
            label(
                "在任何主题样式上额外开启真正的液态玻璃：背景在底栏边缘" +
                    "折射扭曲、带色散与边缘高光，选中药丸可拖动并形变回弹；" +
                    "关掉则为普通不透明底栏",
                13f, palette.secondary,
            ).apply { setPadding(0, dp(3), dp(12), 0) },
        )
        liquidGlassSwitch = IosSwitch(this, palette).apply {
            contentDescription = "液态玻璃底栏开关"
        }
        liquidRow.addView(liquidTexts)
        liquidRow.addView(liquidGlassSwitch)
        appearanceCard.addView(liquidRow)

        root.addView(sectionLabel("外观", palette))
        val themeCard = card(palette)
        root.addView(themeCard)
        themeStyleValue = label(themeStyleName(curThemeStyle), 15f, palette.secondary)
        themeCard.addView(
            choiceRow(palette, "主题样式", themeStyleValue) { anchor ->
                showChoiceMenu(
                    palette, anchor,
                    listOf("默认", "HyperOS 3", "HyperOS 4", "ColorOS 17"),
                    curThemeStyle,
                ) { chosen ->
                    if (chosen != curThemeStyle) {
                        curThemeStyle = chosen
                        saveAppearance()
                        rebuildUiPreservingPage()
                    }
                }
            },
        )
        root.addView(
            label(
                "材质效果要有内容从底栏后方滚过才看得出来；开启液态玻璃会" +
                    "一并使用背景模糊。主题只改变本设置页外观，不影响状态栏功能。",
                12.5f, palette.secondary,
            ).apply {
                setPadding(dp(4), dp(14), dp(4), 0)
                setLineSpacing(0f, 1.35f)
            },
        )

        // Status group (category home)
        root = homeRoot
        root.addView(sectionLabel("模块状态", palette))
        val statusCard = card(palette)
        root.addView(statusCard)
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                topMargin = dp(5)
                marginEnd = dp(10)
            }
            background = circleDrawable(palette.secondary)
        }
        statusView = label(statusText, 14.5f, palette.text).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setLineSpacing(0f, 1.25f)
        }
        statusRow.addView(statusDot)
        statusRow.addView(statusView)
        statusCard.addView(statusRow)

        // Warning card
        val warnCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedDrawable(palette.warnBg, dp(16))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
        }
        val warnIcon = label("!", 14f, Color.WHITE, weight = 700).apply {
            gravity = Gravity.CENTER
            background = circleDrawable(palette.orange)
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                topMargin = dp(1)
                marginEnd = dp(12)
            }
        }
        val warnTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        warnTexts.addView(label("避免双入口", 15.5f, palette.text, weight = 600))
        warnTexts.addView(
            label(
                "请不要与其他具有相同效果的模块重叠使用。若同时开启" +
                    "其他模块的同类功能，状态栏会出现两个返回入口；" +
                    "请关掉其他模块的同类功能，只保留 HyperTlovez 的这一处。",
                13.5f, palette.secondary,
            ).apply {
                setPadding(0, dp(3), 0, 0)
                setLineSpacing(0f, 1.25f)
            },
        )
        warnCard.addView(warnIcon)
        warnCard.addView(warnTexts)
        root.addView(warnCard)

        // Tools: restart SystemUI only (root). Scope is strictly the
        // com.android.systemui process — never a device reboot.
        root.addView(sectionLabel("工具", palette))
        val toolCard = card(palette)
        root.addView(toolCard)
        val restartRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { confirmRestartSystemUi() }
        }
        val restartTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        restartTexts.addView(label("重启系统界面", 15.5f, palette.text, weight = 600))
        restartTexts.addView(
            label(
                "只重启状态栏/系统界面，不重启手机；需要 root 授权，" +
                    "重启时界面会短暂黑屏，几秒后自动恢复",
                13.5f, palette.secondary,
            ).apply {
                setPadding(0, dp(3), 0, 0)
                setLineSpacing(0f, 1.25f)
            },
        )
        restartRow.addView(restartTexts)
        restartRow.addView(label("›", 22f, palette.secondary))
        toolCard.addView(restartRow)
        toolCard.addView(divider(palette))
        // Hide desktop icon (1.4.5): disables the launcher alias
        // only; settings stay reachable from the LSPosed module
        // list and the dialer secret code, so hiding can never
        // lock the user out. Default off (icon shown).
        val hideIconRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val hideIconTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        hideIconTexts.addView(label("隐藏桌面图标", 15.5f, palette.text, weight = 600))
        hideIconTexts.addView(
            label(
                "隐藏后桌面不再显示 HyperTlovez 图标；仍可从 LSPosed " +
                    "模块列表打开本设置，也可在拨号盘输入 *#*#HYPERTLOVEZ#*#* " +
                    "打开（部分拨号盘可能不支持暗号，此时用 LSPosed 入口）。" +
                    "默认不隐藏",
                13.5f, palette.secondary,
            ).apply {
                setPadding(0, dp(3), dp(12), 0)
                setLineSpacing(0f, 1.25f)
            },
        )
        hideLauncherSwitch = IosSwitch(this, palette).apply {
            contentDescription = "隐藏桌面图标开关"
        }
        hideIconRow.addView(hideIconTexts)
        hideIconRow.addView(hideLauncherSwitch)
        toolCard.addView(hideIconRow)

        // Footer
        root.addView(
            label(
                "开关与滑杆修改后即时生效，无需重启\n" +
                    "点分类进入子页调整，预览会跟着一起过去",
                12.5f, palette.secondary,
            ).apply {
                gravity = Gravity.CENTER
                setLineSpacing(0f, 1.35f)
                setPadding(0, dp(26), 0, 0)
            },
        )
        root.addView(
            label("HyperTlovez ${versionName()}", 12.5f, palette.secondary, weight = 600).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
            },
        )

        wireControls()
        refreshCategorySummaries()

        fun scrollOf(content: LinearLayout): ScrollView = ScrollView(this).apply {
            setBackgroundColor(palette.pageBg)
            isFillViewport = true
            addView(content)
        }
        val home = scrollOf(homeRoot)
        val subs = listOf(returnRoot, islandRoot, marginRoot, privacyRoot, appearanceRoot)
            .map { scrollOf(it) }
        homeScroll = home
        subScrolls = subs
        // Restore the open sub-page across uiMode rebuilds; the live
        // preview moves into whichever page is showing.
        home.visibility = if (curSubPage < 0) View.VISIBLE else View.GONE
        subs.forEachIndexed { index, scroll ->
            scroll.visibility = if (index == curSubPage) View.VISIBLE else View.GONE
        }
        movePreviewTo(curSubPage)
        return FrameLayout(this).apply {
            setBackgroundColor(palette.pageBg)
            addView(
                home,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            subs.forEach { scroll ->
                addView(
                    scroll,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        }
    }

    /** Sub-page scaffold: back row + big title + subtitle. */
    private fun subPageRoot(
        palette: Palette,
        title: String,
        subtitle: String,
    ): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(52), dp(20), dp(116))
        }
        root.addView(
            label("‹  首页", 16f, palette.accent, weight = 600).apply {
                setPadding(0, dp(2), dp(16), dp(10))
                isClickable = true
                contentDescription = "返回首页"
                setOnClickListener { showSubPage(-1) }
            },
        )
        root.addView(label(title, 30f, palette.text, weight = 700))
        root.addView(
            label(subtitle, 13.5f, palette.secondary).apply {
                setPadding(0, dp(4), 0, 0)
                setLineSpacing(0f, 1.3f)
            },
        )
        return root
    }

    private fun categoryRow(
        palette: Palette,
        kind: Int,
        color: Int,
        title: String,
        summary: TextView,
        onClick: () -> Unit,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(14), dp(13))
            isClickable = true
            contentDescription = "打开${title}设置"
            setOnClickListener { onClick() }
        }
        row.addView(
            CategoryIconView(this, kind, color).apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                    marginEnd = dp(14)
                }
            },
        )
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            )
        }
        texts.addView(label(title, 16.5f, palette.text, weight = 600))
        texts.addView(summary)
        row.addView(texts)
        row.addView(label("›", 22f, palette.secondary).apply {
            setPadding(dp(4), 0, 0, dp(2))
        })
        return row
    }

    /** Move the single live preview into the showing page's slot. */
    private fun movePreviewTo(subPage: Int) {
        if (!::preview.isInitialized || previewSlots.isEmpty()) return
        val slot = previewSlots.getOrElse(subPage + 1) { previewSlots[0] }
        if (preview.parent === slot) return
        (preview.parent as? ViewGroup)?.removeView(preview)
        slot.addView(preview)
    }

    private fun showSubPage(index: Int) {
        if (index == curSubPage) return
        val home = homeScroll ?: return
        val outgoing = if (curSubPage < 0) home else subScrolls.getOrNull(curSubPage)
        val incoming = if (index < 0) home else subScrolls.getOrNull(index)
        if (incoming == null) return
        val forward = index >= 0
        curSubPage = index
        movePreviewTo(index)
        refreshCategorySummaries()
        incoming.visibility = View.VISIBLE
        incoming.alpha = 0f
        incoming.translationX = dp(if (forward) 32 else -32).toFloat()
        incoming.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(280)
            .setInterpolator(PathInterpolator(0.32f, 0.72f, 0f, 1f))
            .setUpdateListener {
                if (::bottomBar.isInitialized) bottomBar.invalidateBackdrop()
            }
            .start()
        outgoing?.animate()
            ?.alpha(0f)
            ?.translationX(dp(if (forward) -24 else 24).toFloat())
            ?.setDuration(200)
            ?.setInterpolator(PathInterpolator(0.32f, 0.72f, 0f, 1f))
            ?.withEndAction {
                outgoing.visibility = View.GONE
                outgoing.alpha = 1f
                outgoing.translationX = 0f
            }
            ?.start()
    }

    private fun privacyLeftModeName(mode: Int): String = when (mode) {
        Prefs.LEFT_MODE_HOME -> "主屏状态栏"
        Prefs.LEFT_MODE_HOME_LOCK -> "主屏和锁屏"
        else -> "关闭"
    }

    private fun refreshPrivacyLeftModeValue() {
        if (::privacyLeftModeValue.isInitialized) {
            privacyLeftModeValue.text = privacyLeftModeName(curPrivacyLeftMode)
        }
    }

    /** Live one-line state under each category entry. */
    private fun refreshCategorySummaries() {
        if (categorySummaries.size != 5) return
        categorySummaries[0].text = if (!curEnabled) {
            "已关闭"
        } else {
            "已开启 · 入口 ${curSize}% · " +
                if (curShowFullLabel) "完整包名" else "长名省略"
        }
        val islandParts = mutableListOf<String>()
        islandParts += if (curThreeIslandCenter) "居中开" else "居中关"
        islandParts += if (curIslandSideCenter) "两侧居中开" else "两侧居中关"
        categorySummaries[1].text = islandParts.joinToString(" · ")
        categorySummaries[2].text =
            "无岛 ${curMarginLeft[0]}/${curMarginRight[0]} · " +
                "单岛 ${curMarginLeft[1]}/${curMarginRight[1]} · " +
                "双岛+ ${curMarginLeft[2]}/${curMarginRight[2]}"
        categorySummaries[4].text =
            "${darkModeName(curDarkMode)} · ${themeStyleName(curThemeStyle)} · " +
                if (curLiquidGlass) "液态玻璃开" else "液态玻璃关"
        val privacyParts = mutableListOf<String>()
        privacyParts += when (curPrivacyLeftMode) {
            Prefs.LEFT_MODE_HOME -> "左移 · 主屏"
            Prefs.LEFT_MODE_HOME_LOCK -> "左移 · 主屏+锁屏"
            else -> "左移关"
        }
        if (curPrivacyLeftMove) {
            val onCount = curPrivacyLeftIcons.count { it }
            privacyParts += "$onCount 个图标 · 边距 ${curPrivacyLeftMargin}dp"
        }
        privacyParts += when {
            !curHidePrivacy -> "有岛隐藏关"
            curPrivacyStatusBarOnly -> "有岛隐藏 · 仅状态栏"
            else -> "有岛隐藏 · 状态栏+控制中心"
        }
        categorySummaries[3].text = privacyParts.joinToString(" · ")
    }

    // ------------------------------------------------------------------
    // About page (1.0.6)
    // ------------------------------------------------------------------

    private fun buildAboutPage(palette: Palette): ScrollView {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(52), dp(20), dp(116))
        }

        // Logo + name + slogan + version
        root.addView(
            LogoView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(92), dp(92)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(14)
                }
                contentDescription = "HyperTlovez 标志"
            },
        )
        root.addView(
            label("HyperTlovez", 28f, palette.text, weight = 700).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(16), 0, 0)
            },
        )
        root.addView(
            label("让返回，回到状态栏", 15f, palette.secondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(5), 0, 0)
            },
        )
        root.addView(
            label("版本 ${versionName()}", 12.5f, palette.secondary, weight = 600).apply {
                gravity = Gravity.CENTER
                background = roundedDrawable(palette.cardBg, dp(20))
                setPadding(dp(14), dp(6), dp(14), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(14)
                }
            },
        )

        // Developers
        root.addView(sectionLabel("开发者", palette))
        val devCard = card(palette)
        root.addView(devCard)
        devCard.addView(
            developerRow(
                palette,
                avatar = AvatarView(this, AvatarView.KIND_JAY),
                name = "杰Jay",
                subtitle = "模块作者 · 功能与体验设计",
                badge = "主开发者",
                badgeAccent = true,
            ),
        )
        devCard.addView(divider(palette))
        devCard.addView(
            developerRow(
                palette,
                avatar = AvatarView(this, AvatarView.KIND_XIAOBA),
                name = "小八",
                subtitle = "开发伙伴 · 与杰Jay 一起打造",
                badge = "共同作者",
                badgeAccent = false,
            ),
        )

        // Author links (1.3.8): right under the developers, prominent
        // and hardcoded (see AuthorLinks) — not editable in settings.
        devCard.addView(divider(palette))
        devCard.addView(
            linkRow(
                palette,
                iconText = "酷",
                iconColor = Color.rgb(0x0B, 0xB3, 0x6E),
                title = "酷安主页",
                subtitle = AuthorLinks.coolapkLabel,
                url = AuthorLinks.coolapkUrl,
            ),
        )
        devCard.addView(divider(palette))
        devCard.addView(
            linkRow(
                palette,
                iconText = "GH",
                iconColor = if (palette.dark) Color.rgb(0xF0, 0xF6, 0xFC)
                    else Color.rgb(0x24, 0x29, 0x2F),
                iconTextColor = if (palette.dark) Color.rgb(0x24, 0x29, 0x2F) else Color.WHITE,
                title = "GitHub 项目",
                subtitle = AuthorLinks.githubLabel,
                url = AuthorLinks.githubUrl,
            ),
        )

        // Sponsor entry (1.5.8): voluntary tip jar. The module stays
        // free and GPL-3.0 open source for everyone; sponsoring is
        // never required and unlocks nothing.
        root.addView(sectionLabel("赞助支持", palette))
        val sponsorCard = card(palette)
        root.addView(sponsorCard)
        sponsorCard.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(13), dp(14), dp(13))
                isClickable = true
                contentDescription = "打开赞助支持"
                setOnClickListener { showSponsorDialog(palette) }
                addView(
                    label("♥", 18f, Color.WHITE, weight = 700).apply {
                        gravity = Gravity.CENTER
                        background = roundedDrawable(Color.rgb(0xFF, 0x69, 0x87), dp(11))
                        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                            marginEnd = dp(12)
                        }
                    },
                )
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                    )
                }
                texts.addView(label("请我们喝杯奶茶", 16.5f, palette.text, weight = 700))
                texts.addView(
                    label(
                        "模块免费开源，喜欢的话可以自愿赞助一下",
                        13.5f, palette.secondary,
                    ).apply { setPadding(0, dp(2), dp(10), 0) },
                )
                addView(texts)
                addView(label("›", 22f, palette.secondary, weight = 600))
            },
        )

        // System info (read live, graceful fallback)
        root.addView(sectionLabel("当前系统信息", palette))
        val sysCard = card(palette)
        root.addView(sysCard)
        sysCard.addView(infoRow(palette, "机型", deviceModel()))
        sysCard.addView(divider(palette))
        sysCard.addView(infoRow(palette, "系统版本", systemVersion()))

        // Features
        root.addView(sectionLabel("功能", palette))
        val featureCard = card(palette)
        root.addView(featureCard)
        featureCard.addView(
            featureRow(
                palette,
                title = "状态栏返回",
                subtitle = "点消息弹窗跨应用后，左上角持续显示返回入口，可显示完整软件名",
                badge = "已上线",
            ),
        )
        featureCard.addView(divider(palette))
        featureCard.addView(
            featureRow(
                palette,
                title = "双岛/三岛居中",
                subtitle = "双岛/三岛共存时岛组居中、时钟左挤，返回入口保持独立",
                badge = "已上线",
            ),
        )
        featureCard.addView(divider(palette))
        featureCard.addView(
            featureRow(
                palette,
                title = "岛两侧内容居中",
                subtitle = "有岛时时钟与信号/电量居于边缘与岛的中间，边距按岛数量独立可调",
                badge = "已上线",
            ),
        )
        featureCard.addView(divider(palette))
        featureCard.addView(
            featureRow(
                palette,
                title = "隐私图标左移",
                subtitle = "勿扰/闹钟/静音等图标移到时钟右侧并跟随时钟位移，边距可调",
                badge = "已上线",
            ),
        )
        featureCard.addView(divider(palette))
        featureCard.addView(
            featureRow(
                palette,
                title = "有岛时隐藏隐私图标",
                subtitle = "有岛时淡出左移的静音/勿扰等图标，没岛自动显示，可只隐藏状态栏",
                badge = "已上线",
            ),
        )
        featureCard.addView(divider(palette))
        featureCard.addView(
            featureRow(
                palette,
                title = "隐藏桌面图标",
                subtitle = "隐藏桌面图标，仍可从 LSPosed 列表或拨号盘暗号 *#*#HYPERTLOVEZ#*#* 打开",
                badge = "已上线",
            ),
        )
        featureCard.addView(divider(palette))
        featureCard.addView(
            featureRow(
                palette,
                title = "更多功能",
                subtitle = "持续添加中，敬请期待",
                badge = null,
            ),
        )

        // About the module
        root.addView(sectionLabel("关于模块", palette))
        val aboutCard = card(palette)
        root.addView(aboutCard)
        aboutCard.addView(
            label(
                "HyperTlovez 是杰Jay 与小八一起打造的 LSPosed 模块，" +
                    "走仿 iOS 路线，只做真正用得上的系统界面小功能。\n\n" +
                    "首个功能「状态栏返回」：在 A 应用点开 B 应用的消息弹窗" +
                    "进入 B 后，状态栏左上角会持续出现返回 A 的入口，时钟被" +
                    "轻轻挤到上方；回桌面或点入口回到 A 后，入口消失、时钟" +
                    "复原。入口大小与上下位移可调，颜色跟随状态栏反色，" +
                    "出现与消失都带丝滑动画。\n\n" +
                    "「双岛/三岛居中」：双岛或三岛共存时岛组整体居中，时钟按" +
                    "岛组长度往左挤；与返回入口共存时入口锚点独立、始终" +
                    "可见可点，岛减少后全部平滑恢复。\n\n" +
                    "「岛两侧内容居中」：有岛时时钟与信号/电量分别居于" +
                    "屏幕边缘与岛的中间，单岛也生效；边距按无岛/单岛/双岛+ " +
                    "三套独立保存、自动切换，没岛时两侧停在无岛边距位置。" +
                    "与上面两个功能共存。\n\n" +
                    "「隐私图标左移」：把勿扰、闹钟、静音等系统图标移到" +
                    "时钟右侧，跟随时钟挤压与边距一起位移、" +
                    "不錯位，边距 -8–24dp 可调；默认关闭，开启前请关掉" +
                    "其他模块的同类左移。\n\n" +
                    "「有岛时隐藏隐私图标」：单岛、双岛/三岛时淡出时钟旁" +
                    "左移的静音、勿扰等隐私图标，避免与时钟重叠，没岛时" +
                    "自动显示；可选择只隐藏状态栏、控制中心顶部依然显示。\n\n" +
                    "后续功能会持续添加，敬请期待。\n\n" +
                    "致谢：「隐私图标左移」的克隆机制适配自开源项目 " +
                    "HyperTweak（TakeKazeX/HyperTweak，GPL-3.0）；" +
                    "本模块同样以 GPL-3.0 开源。",
                14.5f, palette.text,
            ).apply {
                setPadding(dp(16), dp(14), dp(16), dp(14))
                setLineSpacing(0f, 1.45f)
            },
        )

        root.addView(
            label("HyperTlovez ${versionName()} · 杰Jay 与小八", 12.5f, palette.secondary)
                .apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(26), 0, 0)
                },
        )

        return ScrollView(this).apply {
            setBackgroundColor(palette.pageBg)
            isFillViewport = true
            addView(root)
        }
    }

    private fun developerRow(
        palette: Palette,
        avatar: View,
        name: String,
        subtitle: String,
        badge: String,
        badgeAccent: Boolean,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        avatar.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
            marginEnd = dp(12)
        }
        row.addView(avatar)
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(label(name, 17f, palette.text, weight = 600))
        texts.addView(
            label(subtitle, 13f, palette.secondary).apply { setPadding(0, dp(2), 0, 0) },
        )
        row.addView(texts)
        row.addView(badgeView(palette, badge, badgeAccent))
        return row
    }

    private fun featureRow(
        palette: Palette,
        title: String,
        subtitle: String,
        badge: String?,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(label(title, 16f, palette.text, weight = 600))
        texts.addView(
            label(subtitle, 13f, palette.secondary).apply {
                setPadding(0, dp(2), dp(12), 0)
                setLineSpacing(0f, 1.25f)
            },
        )
        row.addView(texts)
        if (badge != null) row.addView(badgeView(palette, badge, accent = false, green = true))
        return row
    }

    private fun linkRow(
        palette: Palette,
        iconText: String,
        iconColor: Int,
        title: String,
        subtitle: String,
        url: String?,
        iconTextColor: Int = Color.WHITE,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(14), dp(13))
            isClickable = true
            contentDescription = "打开$title"
            setOnClickListener {
                // url is null only if the hardcoded link failed its
                // checksum (tampered build) — then refuse to open.
                if (url != null) {
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                }
            }
        }
        row.addView(
            label(iconText, 15f, iconTextColor, weight = 700).apply {
                gravity = Gravity.CENTER
                background = roundedDrawable(iconColor, dp(11))
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                    marginEnd = dp(12)
                }
            },
        )
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            )
        }
        texts.addView(label(title, 16.5f, palette.text, weight = 700))
        texts.addView(
            label(subtitle, 13.5f, palette.accent, weight = 600).apply {
                setPadding(0, dp(2), dp(10), 0)
            },
        )
        row.addView(texts)
        row.addView(label("↗", 18f, palette.accent, weight = 700))
        return row
    }

    /**
     * Sponsor dialog (1.5.8). Shows the WeChat appreciation code
     * from res/drawable-nodpi/sponsor_qr.jpg in full (FIT_CENTER,
     * never cropped); long-press or the button saves it to the
     * gallery for scanning. Voluntary only: the module is free and
     * GPL-3.0 open source, sponsoring unlocks nothing.
     */
    private fun showSponsorDialog(palette: Palette) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(8), dp(24), dp(4))
        }
        content.addView(
            label(
                "HyperTlovez 是杰Jay 和小八一起做的免费开源模块，" +
                    "所有功能对所有人一视同仁。\n\n" +
                    "如果它让你的状态栏顺眼了一点，欢迎自愿请我们" +
                    "喝杯奶茶；不赞助也完全没关系，提建议、点个 Star " +
                    "同样是支持。谢谢你用它 ♥",
                14.5f, palette.text,
            ).apply { setLineSpacing(0f, 1.45f) },
        )
        content.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.sponsor_qr)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "微信赞赏码，长按保存到相册"
                background = roundedDrawable(Color.WHITE, dp(16))
                setPadding(dp(6), dp(6), dp(6), dp(6))
                isLongClickable = true
                setOnLongClickListener {
                    saveSponsorQr()
                    true
                }
                layoutParams = LinearLayout.LayoutParams(dp(272), dp(272)).apply {
                    topMargin = dp(16)
                }
            },
        )
        content.addView(
            label(
                "微信赞赏码 · 长按图片保存到相册，再用微信扫一扫",
                12.5f, palette.secondary,
            ).apply { setPadding(0, dp(12), 0, 0) },
        )
        AlertDialog.Builder(this)
            .setTitle("赞助支持")
            .setView(content)
            .setNegativeButton("关闭", null)
            .setPositiveButton("保存收款码") { _, _ -> saveSponsorQr() }
            .show()
    }

    /** Save the sponsor QR into Pictures/HyperTlovez via MediaStore
     *  (no storage permission needed on minSdk 34). */
    private fun saveSponsorQr() {
        val saved = runCatching {
            val bitmap = BitmapFactory.decodeResource(resources, R.drawable.sponsor_qr)
                ?: return@runCatching false
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "HyperTlovez-赞助码.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/HyperTlovez",
                )
            }
            val uri = contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values,
            ) ?: return@runCatching false
            contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: return@runCatching false
            true
        }.getOrDefault(false)
        Toast.makeText(
            this,
            if (saved) "已保存到相册 Pictures/HyperTlovez" else "保存失败，请截图保存",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun badgeView(
        palette: Palette,
        text: String,
        accent: Boolean,
        green: Boolean = false,
    ): TextView = label(
        text, 11.5f,
        when {
            accent -> Color.WHITE
            green -> palette.green
            else -> palette.secondary
        },
        weight = 600,
    ).apply {
        gravity = Gravity.CENTER
        background = roundedDrawable(
            when {
                accent -> palette.accent
                green -> if (palette.dark) Color.rgb(0x12, 0x2E, 0x1A)
                    else Color.rgb(0xE2, 0xF6, 0xE8)
                else -> if (palette.dark) Color.rgb(0x2C, 0x2C, 0x2E)
                    else Color.rgb(0xED, 0xED, 0xF2)
            },
            dp(20),
        )
        setPadding(dp(10), dp(4), dp(10), dp(4))
    }

    private fun infoRow(palette: Palette, name: String, value: String): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
        }
        row.addView(
            label(name, 15f, palette.text).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                )
            },
        )
        row.addView(label(value, 15f, palette.secondary))
        return row
    }

    /**
     * Restart SystemUI only. Scope is strictly the com.android.systemui
     * process: resolve its pid with pidof and kill exactly that pid, so
     * SystemUI respawns itself. No reboot / power commands anywhere —
     * the phone itself is never restarted.
     */
    private fun confirmRestartSystemUi() {
        AlertDialog.Builder(this)
            .setTitle("重启系统界面？")
            .setMessage(
                "只重启状态栏/系统界面，不会重启手机。\n" +
                    "需要 root 授权；重启时界面会短暂黑屏，几秒后自动恢复，" +
                    "正在进行的操作不受影响。",
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("重启系统界面") { _, _ -> restartSystemUi() }
            .show()
    }

    private fun restartSystemUi() {
        Toast.makeText(this, "正在重启系统界面…", Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching {
                val process = ProcessBuilder(
                    "su", "-c",
                    "pid=\$(pidof com.android.systemui); " +
                        "[ -n \"\$pid\" ] && kill \$pid",
                ).redirectErrorStream(true).start()
                val finished = process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)
                if (!finished) {
                    process.destroy()
                    -1
                } else {
                    process.exitValue()
                }
            }.getOrElse { -2 }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (result) {
                    0 -> Toast.makeText(
                        this, "系统界面重启中，稍等几秒恢复", Toast.LENGTH_SHORT,
                    ).show()
                    -1 -> Toast.makeText(
                        this, "等待 root 授权超时，未执行", Toast.LENGTH_LONG,
                    ).show()
                    else -> Toast.makeText(
                        this,
                        "重启失败：请确认已授予 root 权限（KernelSU/LSPosed 管理器里允许本模块）",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }.start()
    }

    private fun versionName(): String = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull() ?: "1.0.7"

    private fun systemProp(key: String): String = runCatching {
        Class.forName("android.os.SystemProperties")
            .getMethod("get", String::class.java)
            .invoke(null, key) as? String
    }.getOrNull().orEmpty()

    private fun deviceModel(): String {
        val market = systemProp("ro.product.marketname")
            .ifBlank { systemProp("ro.product.odm.marketname") }
        if (market.isNotBlank()) return market
        val brand = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()
        return listOf(brand, model).filter { it.isNotBlank() }
            .joinToString(" ").ifBlank { "未知机型" }
    }

    private fun systemVersion(): String {
        val android = Build.VERSION.RELEASE.orEmpty()
        // HyperOS builds carry e.g. incremental "OS4.0.7.0.XXXX" or
        // ro.mi.os.version.name "OS4.0"; show what the device reports.
        val incremental = systemProp("ro.build.version.incremental")
        val fromIncremental = Regex("""^OS([\d.]+)""")
            .find(incremental)?.groupValues?.get(1)?.trimEnd('.')
        val osName = systemProp("ro.mi.os.version.name").removePrefix("OS")
        val hyper = fromIncremental?.takeIf { it.isNotBlank() }
            ?: osName.takeIf { it.isNotBlank() }
        return when {
            hyper != null && android.isNotBlank() -> "HyperOS $hyper (Android $android)"
            hyper != null -> "HyperOS $hyper"
            android.isNotBlank() -> "Android $android"
            else -> "未知系统"
        }
    }

    private fun launcherAliasComponent(): ComponentName =
        ComponentName(packageName, "$packageName.ui.LauncherAlias")

    private fun isLauncherIconHidden(): Boolean = runCatching {
        packageManager.getComponentEnabledSetting(launcherAliasComponent()) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }.getOrDefault(false)

    /**
     * Toggle only the launcher alias component. DONT_KILL_APP
     * keeps this settings process alive so the user can toggle
     * straight back; MainActivity itself is never disabled, so
     * LSPosed MODULE_SETTINGS and the secret code always open it.
     */
    private fun setLauncherIconHidden(hidden: Boolean): Boolean = runCatching {
        packageManager.setComponentEnabledSetting(
            launcherAliasComponent(),
            if (hidden) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            },
            PackageManager.DONT_KILL_APP,
        )
        isLauncherIconHidden() == hidden
    }.getOrDefault(false)

    private fun wireControls() {
        enabledSwitch.onCheckedChange = { checked ->
            curEnabled = checked
            preview.setShown(checked, animate = true)
            slidersBlock.animate().alpha(if (checked) 1f else 0.35f).setDuration(220).start()
            sizeSlider.isEnabled = checked
            offsetSlider.isEnabled = checked
            fullLabelSwitch.isEnabled = checked
            hapticSwitch.isEnabled = checked
            hapticSlider.isEnabled = checked && curHapticEnabled
            if (!applyingRemote) saveCurrent()
        }
        sizeSlider.onValueChange = { value, fromUser ->
            curSize = value
            sizeValue.text = sizeText(value)
            preview.sizePercent = value
            if (fromUser && !applyingRemote) saveCurrentThrottled()
        }
        offsetSlider.onValueChange = { value, fromUser ->
            curOffset = value
            offsetValue.text = offsetText(value)
            preview.offsetDp = value
            if (fromUser && !applyingRemote) saveCurrentThrottled()
        }
        fullLabelSwitch.onCheckedChange = { checked ->
            curShowFullLabel = checked
            preview.showFullLabel = checked
            if (!applyingRemote) saveCurrent()
        }
        hapticSwitch.onCheckedChange = { checked ->
            curHapticEnabled = checked
            hapticBlock.animate().alpha(if (checked) 1f else 0.35f)
                .setDuration(220).start()
            hapticSlider.isEnabled = curEnabled && checked
            // Turning it on trials one tap so the feel is immediate.
            if (checked && !applyingRemote) {
                Haptics.tap(this, curHapticStrength)
            }
            if (!applyingRemote) saveCurrent()
        }
        threeIslandSwitch.onCheckedChange = { checked ->
            curThreeIslandCenter = checked
            preview.setThreeIsland(checked, animate = true)
            if (!applyingRemote) saveCurrent()
        }
        sideCenterSwitch.onCheckedChange = { checked ->
            curIslandSideCenter = checked
            preview.setSideCenter(checked, animate = true)
            if (!applyingRemote) saveCurrent()
        }
        privacyHideSwitch.onCheckedChange = { checked ->
            curHidePrivacy = checked
            preview.setHidePrivacy(checked, animate = true)
            privacyStatusBarOnlyRow.animate()
                .alpha(if (checked) 1f else 0.35f).setDuration(220).start()
            privacyStatusBarOnlySwitch.isEnabled = checked
            if (!applyingRemote) saveCurrent()
        }
        privacyStatusBarOnlySwitch.onCheckedChange = { checked ->
            curPrivacyStatusBarOnly = checked
            if (!applyingRemote) saveCurrent()
        }
        iosLocationArrowSizeSlider.onValueChange = { value, fromUser ->
            curIosLocationArrowSizeSp = value
            iosLocationArrowSizeValue.text = "$value sp"
            preview.iosLocationArrowSizeSp = value
            if (fromUser && !applyingRemote) saveCurrentThrottled()
        }
        iosLocationArrowDurationSlider.onValueChange = { value, fromUser ->
            curIosLocationArrowDurationSec = value
            iosLocationArrowDurationValue.text = "$value 秒"
            if (fromUser && !applyingRemote) saveCurrentThrottled()
        }
        iosLocationArrowOffsetYSlider.onValueChange = { value, fromUser ->
            curIosLocationArrowOffsetYTenthDp = value
            iosLocationArrowOffsetYValue.text = arrowOffsetYText(value)
            preview.iosLocationArrowOffsetYTenthDp = value
            if (fromUser && !applyingRemote) saveCurrentThrottled()
        }
        privacyLeftMarginSlider.onValueChange = { value, fromUser ->
            curPrivacyLeftMargin = value
            privacyLeftMarginValue.text = privacyLeftMarginText(value)
            preview.setPrivacyLeftMove(curPrivacyLeftMove, value, animate = false)
            if (fromUser && !applyingRemote) saveCurrentThrottled()
        }
        marginLeftSlider.onValueChange = { value, fromUser ->
            curMarginLeft[curMarginState] = value
            marginLeftValue.text = marginText(value, curMarginState)
            preview.sideMarginLeftDp = value
            if (fromUser && !applyingRemote) saveCurrentThrottled()
        }
        marginRightSlider.onValueChange = { value, fromUser ->
            curMarginRight[curMarginState] = value
            marginRightValue.text = marginText(value, curMarginState)
            preview.sideMarginRightDp = value
            if (fromUser && !applyingRemote) saveCurrentThrottled()
        }
        hapticSlider.onValueChange = { value, fromUser ->
            curHapticStrength = value
            hapticValue.text = hapticText(value)
            // Fires only on an actual档 change; trial the new strength.
            if (fromUser && curHapticEnabled) Haptics.tap(this, value)
            if (fromUser && !applyingRemote) saveCurrentThrottled()
        }
        hideLauncherSwitch.setChecked(curHideLauncherIcon, animate = false)
        hideLauncherSwitch.onCheckedChange = { checked ->
            if (setLauncherIconHidden(checked)) {
                curHideLauncherIcon = checked
                Toast.makeText(
                    this,
                    if (checked) {
                        "桌面图标已隐藏，可从 LSPosed 模块列表或拨号盘暗号打开"
                    } else {
                        "桌面图标已恢复显示"
                    },
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                // Fail-open: revert the switch, icon state untouched.
                hideLauncherSwitch.setChecked(curHideLauncherIcon, animate = true)
                Toast.makeText(this, "隐藏图标失败，图标保持原样", Toast.LENGTH_SHORT)
                    .show()
            }
        }
        liquidGlassSwitch.setChecked(curLiquidGlass, animate = false)
        liquidGlassSwitch.onCheckedChange = { checked ->
            curLiquidGlass = checked
            saveAppearance()
            if (::bottomBar.isInitialized) {
                bottomBar.liquidGlass = checked
                bottomBar.invalidateBackdrop()
            }
        }
    }

    /** Dropdown row like the reference theme page: title left, current
     * value + up/down chevron right, whole row opens the menu. */
    private fun choiceRow(
        palette: Palette,
        title: String,
        valueView: TextView,
        subtitle: String? = null,
        onClick: (View) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            isClickable = true
            isFocusable = true
            contentDescription = "$title，点按选择"
            setOnClickListener { onClick(this) }
        }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            )
        }
        titles.addView(label(title, 17f, palette.text, weight = 600))
        if (subtitle != null) {
            titles.addView(
                label(subtitle, 13f, palette.secondary)
                    .apply { setPadding(0, dp(3), dp(12), 0) },
            )
        }
        row.addView(titles)
        row.addView(valueView)
        row.addView(
            label("⌃⌄", 13f, palette.secondary).apply {
                setPadding(dp(6), 0, 0, 0)
            },
        )
        return row
    }

    /**
     * Floating check menu (reference style): rounded card anchored to
     * the row's right edge, selected item in accent with a check.
     * Original implementation with PopupWindow; no library code.
     */
    private fun showChoiceMenu(
        palette: Palette,
        anchor: View,
        options: List<String>,
        selected: Int,
        onChosen: (Int) -> Unit,
    ) {
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(palette.cardBg, dp(20))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            elevation = dp(12).toFloat()
        }
        val popup = PopupWindow(
            menu, dp(230), ViewGroup.LayoutParams.WRAP_CONTENT, true,
        ).apply {
            elevation = dp(12).toFloat()
            setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT),
            )
            isOutsideTouchable = true
        }
        options.forEachIndexed { index, option ->
            val isSelected = index == selected
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(12), dp(12))
                isClickable = true
                contentDescription = option
                if (isSelected) {
                    background = roundedDrawable(
                        Color.argb(
                            26, Color.red(palette.accent),
                            Color.green(palette.accent), Color.blue(palette.accent),
                        ),
                        dp(14),
                    )
                }
                setOnClickListener {
                    popup.dismiss()
                    onChosen(index)
                }
            }
            row.addView(
                label(
                    option, 16f,
                    if (isSelected) palette.accent else palette.text,
                    weight = if (isSelected) 600 else 500,
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                    )
                },
            )
            if (isSelected) {
                row.addView(label("✓", 16f, palette.accent, weight = 700))
            }
            menu.addView(row)
        }
        // Anchor to the right edge of the row, opening downward; flip
        // upward when there is not enough room below.
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val menuHeight = dp(12) + options.size * dp(48)
        val screenH = resources.displayMetrics.heightPixels
        val y = if (loc[1] + anchor.height + menuHeight > screenH - dp(90)) {
            -menuHeight
        } else {
            0
        }
        popup.showAsDropDown(anchor, anchor.width - dp(230), y)
    }

    private fun sliderRow(
        palette: Palette,
        title: String,
        subtitle: String,
        valueView: TextView,
        slider: IosSlider,
        minLabel: String,
        maxLabel: String,
        onTitle: ((TextView) -> Unit)? = null,
        onSubtitle: ((TextView) -> Unit)? = null,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            label(title, 17f, palette.text, weight = 600).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                )
                onTitle?.invoke(this)
            },
        )
        titleRow.addView(valueView)
        row.addView(titleRow)
        row.addView(
            label(subtitle, 13f, palette.secondary).apply {
                setPadding(0, dp(3), 0, 0)
                onSubtitle?.invoke(this)
            },
        )
        slider.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(40),
        ).apply { topMargin = dp(4) }
        row.addView(slider)
        val rangeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), 0, dp(2), 0)
        }
        rangeRow.addView(
            label(minLabel, 11.5f, palette.secondary).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                )
            },
        )
        rangeRow.addView(label(maxLabel, 11.5f, palette.secondary))
        row.addView(rangeRow)
        return row
    }

    private fun card(palette: Palette): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(palette.cardBg, dp(palette.cardRadiusDp))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    private fun divider(palette: Palette, insetDp: Int = 16): View =
        View(this).apply {
            setBackgroundColor(palette.separator)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1,
            ).apply { marginStart = dp(insetDp) }
        }

    private fun sectionLabel(text: String, palette: Palette): TextView =
        label(text, 13f, palette.sectionLabel, weight = 600).apply {
            setPadding(dp(4), dp(28), 0, dp(8))
        }

    private fun label(
        text: String,
        sizeSp: Float,
        color: Int,
        weight: Int = 400,
    ): TextView = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = Typeface.create(Typeface.SANS_SERIF, weight, false)
        includeFontPadding = false
    }

    private fun roundedDrawable(color: Int, radiusPx: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx.toFloat()
        }

    private fun circleDrawable(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

    private fun applyWindowTheme(palette: Palette) {
        window.statusBarColor = palette.pageBg
        window.navigationBarColor = palette.pageBg
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            if (palette.dark) 0
            else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics,
        ).toInt()

    companion object {
        const val LOCAL_NAME = "hypertlovez_local"
        const val KEY_LOCAL_DIRTY = "local_dirty"
        // 1.4.0 appearance keys (local only).
        const val KEY_UI_DARK_MODE = "ui_dark_mode"
        const val KEY_UI_LIQUID_GLASS = "ui_liquid_glass"
        const val KEY_UI_THEME_STYLE = "ui_theme_style"
        const val DARK_MODE_SYSTEM = 0
        const val DARK_MODE_LIGHT = 1
        const val DARK_MODE_DARK = 2
        const val THEME_DEFAULT = 0
        const val THEME_HYPEROS3 = 1
        const val THEME_HYPEROS4 = 2
        const val THEME_COLOROS17 = 3
        private const val LEVEL_CONNECTING = 0
        private const val LEVEL_OK = 1
        private const val LEVEL_WARN = 2
    }
}

// ----------------------------------------------------------------------
// Author links (1.3.8): hardcoded constants, deliberately NOT read
// from preferences or any remote config, so they cannot be changed
// from settings. The URL is assembled from parts and verified
// against a checksum before opening; a casual edit of any part
// breaks the checksum and the link refuses to open. (Someone with
// the source can of course still rebuild — but that build carries
// a different signing certificate and cannot overlay-install over
// the official package.)
// ----------------------------------------------------------------------

internal object AuthorLinks {
    private val coolapkParts = arrayOf("https://www.", "coolapk", ".com/u/", "4237", "9352")
    private val githubParts = arrayOf("https://", "github", ".com/", "jiejie", "jay21", "/Hyper", "Tlovez")

    private fun assemble(parts: Array<String>, checksum: Int): String? {
        val url = parts.joinToString("")
        return if (url.hashCode() == checksum) url else null
    }

    val coolapkUrl: String? get() = assemble(coolapkParts, -844220766)
    val githubUrl: String? get() = assemble(githubParts, 1706888776)
    val coolapkLabel: String get() = coolapkUrl?.removePrefix("https://www.") ?: "coolapk.com"
    val githubLabel: String get() = githubUrl?.removePrefix("https://") ?: "github.com"
}

// ----------------------------------------------------------------------
// Palette (iOS system colors)
// ----------------------------------------------------------------------

internal class Palette private constructor(val dark: Boolean, val style: Int) {
    // 1.4.0 theme styles, visual language borrowed from the miuix /
    // COUI settings pages the user referenced (big titles, grouped
    // cards, blue-grey section labels, glass bottom bar, dropdown
    // menus) — parameters are our own, no library code or assets.
    // 0 default (current iOS look) / 1 HyperOS 3 / 2 HyperOS 4 /
    // 3 ColorOS 17. Differences are deliberately visible: page and
    // card tones, card corner radius, accent, switch-on colour,
    // section-label tint and the bottom-bar indicator.
    val pageBg: Int
    val cardBg: Int
    val text: Int
    val secondary: Int
    val separator: Int
    val accent: Int
    val green: Int
    val orange: Int
    val warnBg: Int
    val switchOff: Int
    val switchOn: Int
    val sectionLabel: Int
    val cardRadiusDp: Int
    val bottomIndicator: Int
    val bottomSelectedText: Int

    init {
        when (style) {
            1 -> { // HyperOS 3: flatter cards, MIUI blue switch.
                pageBg = if (dark) Color.rgb(0x12, 0x12, 0x14) else Color.rgb(0xF7, 0xF7, 0xF7)
                cardBg = if (dark) Color.rgb(0x1E, 0x1E, 0x20) else Color.WHITE
                accent = if (dark) Color.rgb(0x4D, 0x96, 0xFF) else Color.rgb(0x34, 0x82, 0xFF)
                switchOn = accent
                sectionLabel = if (dark) Color.rgb(0x8E, 0x95, 0xAD) else Color.rgb(0x7D, 0x86, 0xA3)
                cardRadiusDp = 16
                bottomIndicator = accent
                bottomSelectedText = Color.WHITE
            }
            2 -> { // HyperOS 4: big-radius cards, blue switch, pale
                // grey indicator pill with blue selected text (as in
                // the reference screenshots).
                pageBg = if (dark) Color.rgb(0x0B, 0x0B, 0x0F) else Color.rgb(0xF2, 0xF3, 0xF7)
                cardBg = if (dark) Color.rgb(0x1B, 0x1B, 0x21) else Color.WHITE
                accent = if (dark) Color.rgb(0x5B, 0x9B, 0xFF) else Color.rgb(0x2F, 0x7C, 0xFF)
                switchOn = accent
                sectionLabel = if (dark) Color.rgb(0x8E, 0x95, 0xAD) else Color.rgb(0x7C, 0x86, 0xA3)
                cardRadiusDp = 24
                bottomIndicator = if (dark) Color.rgb(0x3A, 0x3A, 0x42) else Color.rgb(0xE3, 0xE6, 0xEC)
                bottomSelectedText = accent
            }
            3 -> { // ColorOS 17: teal-green accent/switch, soft cards.
                pageBg = if (dark) Color.rgb(0x0E, 0x12, 0x10) else Color.rgb(0xF6, 0xF7, 0xF9)
                cardBg = if (dark) Color.rgb(0x1C, 0x22, 0x1F) else Color.WHITE
                accent = if (dark) Color.rgb(0x2E, 0xD3, 0x9B) else Color.rgb(0x00, 0xB5, 0x78)
                switchOn = accent
                sectionLabel = if (dark) Color.rgb(0x93, 0xA8, 0x9E) else Color.rgb(0x7E, 0x8F, 0x87)
                cardRadiusDp = 20
                bottomIndicator = if (dark) Color.rgb(0x14, 0x3D, 0x2E) else Color.rgb(0xDC, 0xF5, 0xEA)
                bottomSelectedText = accent
            }
            else -> { // Default: the pre-1.4.0 iOS look, unchanged.
                pageBg = if (dark) Color.BLACK else Color.rgb(0xF2, 0xF2, 0xF7)
                cardBg = if (dark) Color.rgb(0x1C, 0x1C, 0x1E) else Color.WHITE
                accent = if (dark) Color.rgb(0x0A, 0x84, 0xFF) else Color.rgb(0x00, 0x7A, 0xFF)
                switchOn = if (dark) Color.rgb(0x30, 0xD1, 0x58) else Color.rgb(0x34, 0xC7, 0x59)
                sectionLabel = if (dark) {
                    Color.argb(153, 0xEB, 0xEB, 0xF5)
                } else {
                    Color.argb(153, 0x3C, 0x3C, 0x43)
                }
                cardRadiusDp = 18
                bottomIndicator = accent
                bottomSelectedText = Color.WHITE
            }
        }
        text = if (dark) Color.WHITE else Color.BLACK
        secondary =
            if (dark) Color.argb(153, 0xEB, 0xEB, 0xF5) else Color.argb(153, 0x3C, 0x3C, 0x43)
        separator =
            if (dark) Color.argb(153, 0x54, 0x54, 0x58) else Color.argb(31, 0x3C, 0x3C, 0x43)
        green = if (dark) Color.rgb(0x30, 0xD1, 0x58) else Color.rgb(0x34, 0xC7, 0x59)
        orange = if (dark) Color.rgb(0xFF, 0x9F, 0x0A) else Color.rgb(0xFF, 0x95, 0x00)
        warnBg = if (dark) Color.rgb(0x2C, 0x21, 0x10) else Color.rgb(0xFF, 0xF4, 0xE0)
        switchOff = if (dark) Color.rgb(0x39, 0x39, 0x3D) else Color.rgb(0xE9, 0xE9, 0xEB)
    }

    val sliderTrack: Int get() = switchOff

    companion object {
        fun of(dark: Boolean, style: Int = 0) = Palette(dark, style)
    }
}

internal fun View.dpF(value: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

internal fun lerpColor(a: Int, b: Int, f: Float): Int {
    val t = f.coerceIn(0f, 1f)
    return Color.argb(
        (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t).roundToInt(),
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).roundToInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).roundToInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).roundToInt(),
    )
}

// ----------------------------------------------------------------------
// iOS-style switch (51x31, green when on)
// ----------------------------------------------------------------------

internal class IosSwitch(context: android.content.Context, private val palette: Palette) :
    View(context) {

    var onCheckedChange: ((Boolean) -> Unit)? = null
    var isChecked: Boolean = false
        private set

    private var thumbFrac = 0f
    private var animator: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        isFocusable = true
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        contentDescription = "状态栏返回开关"
    }

    fun setChecked(checked: Boolean, animate: Boolean) {
        isChecked = checked
        val target = if (checked) 1f else 0f
        animator?.cancel()
        if (animate) {
            animator = ValueAnimator.ofFloat(thumbFrac, target).apply {
                duration = 240
                interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
                addUpdateListener {
                    thumbFrac = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            thumbFrac = target
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(dpF(51f).roundToInt(), dpF(31f).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val track = RectF(0f, 0f, width.toFloat(), h)
        paint.style = Paint.Style.FILL
        paint.color = lerpColor(palette.switchOff, palette.switchOn, thumbFrac)
        canvas.drawRoundRect(track, h / 2, h / 2, paint)

        val thumbR = dpF(13.5f)
        val cx = dpF(15.5f) + (width - dpF(31f)) * thumbFrac
        val cy = h / 2
        paint.color = Color.WHITE
        paint.setShadowLayer(dpF(3f), 0f, dpF(1.5f), Color.argb(60, 0, 0, 0))
        canvas.drawCircle(cx, cy, thumbR, paint)
        paint.clearShadowLayer()
    }

    override fun performClick(): Boolean {
        super.performClick()
        setChecked(!isChecked, animate = true)
        onCheckedChange?.invoke(isChecked)
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        if (event.action == MotionEvent.ACTION_UP) {
            performClick()
            return true
        }
        return super.onTouchEvent(event)
    }
}

// ----------------------------------------------------------------------
// iOS-style slider (accent fill, white thumb, default tick)
// ----------------------------------------------------------------------

internal class IosSlider(
    context: android.content.Context,
    private val palette: Palette,
    private val min: Int,
    private val max: Int,
    private val defaultValue: Int,
) : View(context) {

    var onValueChange: ((Int, Boolean) -> Unit)? = null
    var value: Int = defaultValue
        private set

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setValue(newValue: Int) {
        value = newValue.coerceIn(min, max)
        invalidate()
    }

    private fun thumbCenterX(frac: Float): Float {
        val pad = dpF(15f)
        return pad + (width - pad * 2) * frac
    }

    private fun fracOf(v: Int): Float = (v - min).toFloat() / (max - min)

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f - dpF(3f)
        val left = thumbCenterX(0f)
        val right = thumbCenterX(1f)
        val trackH = dpF(4f)
        val dim = if (isEnabled) 1f else 0.5f

        paint.style = Paint.Style.FILL
        paint.color = palette.sliderTrack
        paint.alpha = (255 * dim).roundToInt()
        canvas.drawRoundRect(
            RectF(left, cy - trackH / 2, right, cy + trackH / 2),
            trackH / 2, trackH / 2, paint,
        )

        val cx = thumbCenterX(fracOf(value))
        paint.color = palette.accent
        paint.alpha = (255 * dim).roundToInt()
        if (cx > left) {
            canvas.drawRoundRect(
                RectF(left, cy - trackH / 2, cx, cy + trackH / 2),
                trackH / 2, trackH / 2, paint,
            )
        }

        // Default-value tick under the track.
        val tickX = thumbCenterX(fracOf(defaultValue))
        paint.color = palette.secondary
        paint.alpha = (200 * dim).roundToInt()
        val tickW = dpF(2f)
        canvas.drawRoundRect(
            RectF(tickX - tickW / 2, cy + dpF(7f), tickX + tickW / 2, cy + dpF(12f)),
            tickW / 2, tickW / 2, paint,
        )

        // Thumb.
        paint.alpha = 255
        paint.color = Color.WHITE
        paint.setShadowLayer(dpF(4f), 0f, dpF(1.5f), Color.argb(70, 0, 0, 0))
        canvas.drawCircle(cx, cy, dpF(14f), paint)
        paint.clearShadowLayer()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dpF(0.5f)
        paint.color = Color.argb(40, 0, 0, 0)
        canvas.drawCircle(cx, cy, dpF(14f), paint)
        paint.style = Paint.Style.FILL
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val pad = dpF(15f)
                val frac = ((event.x - pad) / (width - pad * 2)).coerceIn(0f, 1f)
                val newValue = (min + frac * (max - min)).roundToInt().coerceIn(min, max)
                if (newValue != value) {
                    value = newValue
                    invalidate()
                    onValueChange?.invoke(newValue, true)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

// ----------------------------------------------------------------------
// Live status-bar preview. Tap toggles dark/light backdrop (inversion).
// ----------------------------------------------------------------------

internal class PreviewView(
    context: android.content.Context,
    startDark: Boolean,
) : View(context) {

    var onThemeChanged: ((Boolean) -> Unit)? = null
    var onEntryTap: (() -> Unit)? = null
    private var lastTapX = -1f
    private var lastTapY = -1f
    var sizePercent: Int = Prefs.DEFAULT_SIZE_PERCENT
        set(v) {
            field = v
            invalidate()
        }
    var iosLocationArrowSizeSp: Int = Prefs.DEFAULT_IOS_LOCATION_ARROW_SIZE_SP
        set(v) { field = v; invalidate() }
    var iosLocationArrowShown: Boolean = Prefs.DEFAULT_IOS_LOCATION_ARROW
        set(v) { field = v; invalidate() }
    var iosLocationArrowOffsetYTenthDp: Int =
        Prefs.DEFAULT_IOS_LOCATION_ARROW_OFFSET_Y_TENTH_DP
        set(v) { field = v; invalidate() }
    var offsetDp: Int = Prefs.DEFAULT_OFFSET_Y_DP
        set(v) {
            field = v
            invalidate()
        }
    // 1.3.6: preview entry shows 腾讯会议 in full vs 腾讯会… truncated.
    var showFullLabel: Boolean = Prefs.DEFAULT_SHOW_FULL_LABEL
        set(v) {
            field = v
            invalidate()
        }

    private var dark = startDark
    private var themeFrac = if (startDark) 1f else 0f // 0 = light, 1 = dark
    private var progress = 0f // entry shown progress, mirrors hook geometry
    private var shown = false
    private var progressAnimator: ValueAnimator? = null
    private var themeAnimator: ValueAnimator? = null
    private var islandFrac = 0f // 0 = single island, 1 = centred triple island
    private var islandAnimator: ValueAnimator? = null
    private var sideFrac = 0f // 0 = native sides, 1 = sides centred beside island
    var sideMarginLeftDp: Int = Prefs.DEFAULT_SIDE_MARGIN_DP
        set(value) { field = value; invalidate() }
    var sideMarginRightDp: Int = Prefs.DEFAULT_SIDE_MARGIN_DP
        set(value) { field = value; invalidate() }
    private var sideAnimator: ValueAnimator? = null
    private var islandShowFrac = 1f // 0 = no island in preview
    private var islandShowAnimator: ValueAnimator? = null
    private var hidePrivacyFrac = 1f // 1 = privacy icons fade with island
    private var hidePrivacyAnimator: ValueAnimator? = null
    // 1.4.5 left-move preview: mute icon lerps from the right
    // cluster to beside the clock; margin shifts its gap.
    private var leftMoveFrac = 0f
    private var leftMoveMarginDp = Prefs.DEFAULT_PRIVACY_LEFT_MARGIN_DP
    private var leftMoveAnimator: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()

    init {
        isClickable = true
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setShown(show: Boolean, animate: Boolean) {
        shown = show
        val target = if (show) 1f else 0f
        progressAnimator?.cancel()
        if (animate) {
            progressAnimator = ValueAnimator.ofFloat(progress, target).apply {
                duration = if (show) 300 else 240
                interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            progress = target
            invalidate()
        }
    }

    fun setThreeIsland(show: Boolean, animate: Boolean) {
        val target = if (show) 1f else 0f
        islandAnimator?.cancel()
        if (animate) {
            islandAnimator = ValueAnimator.ofFloat(islandFrac, target).apply {
                duration = 340
                interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
                addUpdateListener {
                    islandFrac = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            islandFrac = target
            invalidate()
        }
    }

    /** Preview follows the margin segment: none/single/double+. */
    fun setMarginState(state: Int, animate: Boolean) {
        setThreeIsland(state == Prefs.MARGIN_STATE_MULTI, animate)
        val target = if (state == Prefs.MARGIN_STATE_NONE) 0f else 1f
        islandShowAnimator?.cancel()
        if (animate) {
            islandShowAnimator = ValueAnimator.ofFloat(islandShowFrac, target).apply {
                duration = 340
                interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
                addUpdateListener {
                    islandShowFrac = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            islandShowFrac = target
            invalidate()
        }
    }

    fun setHidePrivacy(show: Boolean, animate: Boolean) {
        val target = if (show) 1f else 0f
        hidePrivacyAnimator?.cancel()
        if (animate) {
            hidePrivacyAnimator = ValueAnimator.ofFloat(hidePrivacyFrac, target).apply {
                duration = 340
                interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
                addUpdateListener {
                    hidePrivacyFrac = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            hidePrivacyFrac = target
            invalidate()
        }
    }

    fun setPrivacyLeftMove(enabled: Boolean, marginDp: Int, animate: Boolean) {
        leftMoveMarginDp = marginDp
        val target = if (enabled) 1f else 0f
        leftMoveAnimator?.cancel()
        if (animate) {
            leftMoveAnimator = ValueAnimator.ofFloat(leftMoveFrac, target).apply {
                duration = 340
                interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
                addUpdateListener {
                    leftMoveFrac = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            leftMoveFrac = target
            invalidate()
        }
    }

    fun setSideCenter(show: Boolean, animate: Boolean) {
        val target = if (show) 1f else 0f
        sideAnimator?.cancel()
        if (animate) {
            sideAnimator = ValueAnimator.ofFloat(sideFrac, target).apply {
                duration = 340
                interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
                addUpdateListener {
                    sideFrac = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            sideFrac = target
            invalidate()
        }
    }

    private fun toggleTheme() {
        dark = !dark
        onThemeChanged?.invoke(dark)
        val target = if (dark) 1f else 0f
        themeAnimator?.cancel()
        themeAnimator = ValueAnimator.ofFloat(themeFrac, target).apply {
            duration = 350
            interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
            addUpdateListener {
                themeFrac = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        // Tap on the drawn entry (top-left, entry center ~43dp) trials
        // the haptic; anywhere else toggles the backdrop theme as before.
        val onEntry = shown && progress > 0.5f &&
            lastTapX in 0f..dpF(96f) && lastTapY in dpF(26f)..dpF(60f)
        if (onEntry) onEntryTap?.invoke() else toggleTheme()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            lastTapX = event.x
            lastTapY = event.y
            performClick()
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = dpF(16f)
        clipPath.reset()
        clipPath.addRoundRect(RectF(0f, 0f, w, h), radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        // Backdrop gradient (wallpaper stand-in), lerped between themes.
        val bgTop = lerpColor(Color.rgb(0xDC, 0xE9, 0xF7), Color.rgb(0x2B, 0x3A, 0x55), themeFrac)
        val bgBottom =
            lerpColor(Color.rgb(0xF7, 0xF3, 0xEA), Color.rgb(0x10, 0x16, 0x23), themeFrac)
        paint.shader = LinearGradient(0f, 0f, w, h, bgTop, bgBottom, Shader.TileMode.CLAMP)
        paint.style = Paint.Style.FILL
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        val fg = lerpColor(Color.BLACK, Color.WHITE, themeFrac)
        val barCenterY = dpF(30f)

        // Island pill(s). With three-island centering on, the preview
        // shows a centred triple group (small + long + small, as in
        // the iOS reference) and the clock squeezed toward the left
        // edge; the return entry below keeps its own left anchor.
        val pillH = dpF(27f)
        paint.color = Color.BLACK
        if (islandFrac < 0.99f) {
            val pillW = dpF(104f)
            paint.alpha = (255 * (1f - islandFrac) * islandShowFrac).roundToInt()
            canvas.drawRoundRect(
                RectF((w - pillW) / 2, barCenterY - pillH / 2, (w + pillW) / 2, barCenterY + pillH / 2),
                pillH / 2, pillH / 2, paint,
            )
            paint.alpha = 255
            paint.color = Color.rgb(0x2C, 0x2C, 0x2E)
            paint.alpha = (255 * (1f - islandFrac) * islandShowFrac).roundToInt()
            canvas.drawCircle((w + pillW) / 2 - dpF(16f), barCenterY, dpF(4.5f), paint)
            paint.alpha = 255
        }
        if (islandFrac > 0.01f) {
            val smallW = dpF(34f)
            val longW = dpF(118f)
            val gapW = dpF(7f)
            val groupW = smallW * 2 + longW + gapW * 2
            var x = (w - groupW) / 2
            paint.color = Color.BLACK
            paint.alpha = (255 * islandFrac * islandShowFrac).roundToInt()
            for (pillW in listOf(smallW, longW, smallW)) {
                canvas.drawRoundRect(
                    RectF(x, barCenterY - pillH / 2, x + pillW, barCenterY + pillH / 2),
                    pillH / 2, pillH / 2, paint,
                )
                x += pillW + gapW
            }
            paint.alpha = 255
        }

        // Clock, squeezed up by 7dp * progress (same geometry as the hook).
        val clockSize = spF(16.5f)
        paint.color = fg
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, 600, false)
        paint.textSize = clockSize
        val clockText = SimpleDateFormat("H:mm", Locale.getDefault()).format(Date())
        val clockCenterY = barCenterY - dpF(7f) * progress
        // Island group edges for the current preview state (single
        // pill lerps to the centred triple group).
        val singleLeft = (w - dpF(104f)) / 2
        val tripleLeft = (w - dpF(200f)) / 2
        val islandLeft = singleLeft + (tripleLeft - singleLeft) * islandFrac
        val islandRight = w - islandLeft
        val clockTextW = paint.measureText(clockText)
        val nativeClockX = dpF(34f) - dpF(20f) * islandFrac -
            dpF(4f) * islandFrac * progress
        val centredClockX = islandLeft / 2 - clockTextW / 2
        var clockX = dpF(sideMarginLeftDp.toFloat()) +
            nativeClockX + (centredClockX - nativeClockX) * sideFrac * islandShowFrac
        // 1.2.4: large left margin (up to 100dp) preview clamp: never
        // draw over the island or past the card edge.
        val clockMaxX = if (islandShowFrac > 0.01f) {
            islandLeft - clockTextW - dpF(4f)
        } else {
            w - clockTextW - dpF(8f)
        }
        clockX = clockX.coerceAtMost(clockMaxX)
        canvas.drawText(clockText, clockX, baselineFor(clockCenterY, paint), paint)
        if (iosLocationArrowShown) {
            paint.color = fg
            paint.typeface = Typeface.DEFAULT
            paint.textSize = spF(iosLocationArrowSizeSp.toFloat())
            // 1.5.40: ink centre on the clock centre, same
            // absolute alignment as the status-bar arrow.
            val arrowBounds = android.graphics.Rect()
            paint.getTextBounds("\uE0F9", 0, 1, arrowBounds)
            val arrowBaseline = clockCenterY -
                (arrowBounds.top + arrowBounds.bottom) / 2f +
                dpF(iosLocationArrowOffsetYTenthDp / 10f)
            canvas.drawText(
                "\uE0F9", clockX + clockTextW + dpF(4f),
                arrowBaseline, paint,
            )
        }

        // Mute icon: native right cluster, or left-moved beside
        // the clock (1.4.5, gap follows the margin slider); while
        // left-moved it fades out with an island when the
        // privacy-hide switch is on (1.2.7).
        val muteAlpha = (255 * (1f -
            hidePrivacyFrac * islandShowFrac * leftMoveFrac)).roundToInt()
        if (muteAlpha > 0) {
            val muteRightCx = w - dpF(104f)
            val muteLeftCx = clockX + clockTextW + dpF(13f) +
                dpF(leftMoveMarginDp.toFloat())
            val muteCx = muteRightCx + (muteLeftCx - muteRightCx) * leftMoveFrac
            val muteCy = clockCenterY
            paint.color = fg
            paint.alpha = muteAlpha
            paint.style = Paint.Style.FILL
            val bell = Path().apply {
                moveTo(muteCx - dpF(5f), muteCy + dpF(4f))
                lineTo(muteCx - dpF(5f), muteCy - dpF(1f))
                quadTo(muteCx - dpF(5f), muteCy - dpF(6f), muteCx, muteCy - dpF(6f))
                quadTo(muteCx + dpF(5f), muteCy - dpF(6f), muteCx + dpF(5f), muteCy - dpF(1f))
                lineTo(muteCx + dpF(5f), muteCy + dpF(4f))
                close()
            }
            canvas.drawPath(bell, paint)
            canvas.drawCircle(muteCx, muteCy + dpF(6f), dpF(1.8f), paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dpF(1.6f)
            canvas.drawLine(
                muteCx - dpF(6f), muteCy + dpF(6f),
                muteCx + dpF(6f), muteCy - dpF(7f), paint,
            )
            paint.style = Paint.Style.FILL
            paint.alpha = 255
        }

        // Return entry: center 13dp below the original clock center,
        // plus the user's offset; fades/slides with progress.
        if (progress > 0.01f) {
            val entrySize = clockSize * sizePercent / 100f
            val entryCenterY = barCenterY + dpF(13f) * progress + dpF(offsetDp.toFloat()) +
                dpF(6f) * (1f - progress)
            val alpha = (255 * progress).roundToInt()
            val entryLeft = dpF(15f)
            val arrowH = entrySize * 0.68f
            val arrowW = arrowH * 0.62f
            paint.color = fg
            paint.alpha = alpha
            val arrow = Path().apply {
                moveTo(entryLeft + arrowW, entryCenterY - arrowH / 2)
                lineTo(entryLeft, entryCenterY)
                lineTo(entryLeft + arrowW, entryCenterY + arrowH / 2)
                close()
            }
            canvas.drawPath(arrow, paint)
            paint.textSize = entrySize
            val entryText = if (showFullLabel) "腾讯会议" else "腾讯会…"
            val entryAvail = dpF(120f) - arrowW - dpF(4f)
            val entryTextW = paint.measureText(entryText)
            if (entryTextW > entryAvail) {
                paint.textSize = entrySize * entryAvail / entryTextW
            }
            canvas.drawText(
                entryText,
                entryLeft + arrowW + dpF(4f),
                baselineFor(entryCenterY, paint),
                paint,
            )
            paint.alpha = 255
        }

        // Right side: signal bars, 5G, battery.
        // Right content native span is roughly the last 78dp; side
        // centering moves its centre to the island-right gap centre.
        val rightNativeCenter = w - dpF(57f)
        val rightCentredCenter = (islandRight + w) / 2
        val rightShift = -dpF(sideMarginRightDp.toFloat()) +
            (rightCentredCenter - rightNativeCenter) * sideFrac * islandShowFrac
        canvas.save()
        canvas.translate(rightShift, 0f)
        drawRightIcons(canvas, w, barCenterY, fg)
        canvas.restore()

        // Faint app-content skeleton under the bar.
        paint.color = fg
        paint.alpha = 26
        val lineY = dpF(78f)
        canvas.drawRoundRect(
            RectF(dpF(20f), lineY, w * 0.55f, lineY + dpF(9f)), dpF(4.5f), dpF(4.5f), paint,
        )
        canvas.drawRoundRect(
            RectF(dpF(20f), lineY + dpF(16f), w * 0.38f, lineY + dpF(25f)),
            dpF(4.5f), dpF(4.5f), paint,
        )
        paint.alpha = 255

        canvas.restore()
    }

    private fun drawRightIcons(canvas: Canvas, w: Float, centerY: Float, fg: Int) {
        paint.color = fg
        paint.style = Paint.Style.FILL

        // Battery at the far right.
        val battW = dpF(25f)
        val battH = dpF(12f)
        val battRight = w - dpF(18f)
        val battLeft = battRight - battW
        val battTop = centerY - battH / 2
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dpF(1f)
        paint.alpha = 110
        canvas.drawRoundRect(
            RectF(battLeft, battTop, battRight, battTop + battH), dpF(3.5f), dpF(3.5f), paint,
        )
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(
            RectF(battRight + dpF(1.5f), centerY - dpF(3f), battRight + dpF(3.5f), centerY + dpF(3f)),
            dpF(1f), dpF(1f), paint,
        )
        paint.alpha = 255
        val fillW = (battW - dpF(4f)) * 0.72f
        canvas.drawRoundRect(
            RectF(battLeft + dpF(2f), battTop + dpF(2f), battLeft + dpF(2f) + fillW, battTop + battH - dpF(2f)),
            dpF(2f), dpF(2f), paint,
        )

        // 5G label left of the battery.
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, 600, false)
        paint.textSize = spF(13f)
        val label = "5G"
        val labelW = paint.measureText(label)
        val labelRight = battLeft - dpF(7f)
        canvas.drawText(label, labelRight - labelW, baselineFor(centerY, paint), paint)

        // Signal bars left of the label.
        val barsRight = labelRight - labelW - dpF(6f)
        val barW = dpF(3f)
        val gap = dpF(1.6f)
        for (i in 0 until 4) {
            val barH = dpF(4f) + i * dpF(2.2f)
            val x = barsRight - (4 - i) * (barW + gap) + gap
            paint.alpha = if (i < 3) 255 else 90
            canvas.drawRoundRect(
                RectF(x, centerY + dpF(5.5f) - barH, x + barW, centerY + dpF(5.5f)),
                dpF(1f), dpF(1f), paint,
            )
        }
        paint.alpha = 255
    }

    private fun baselineFor(centerY: Float, p: Paint): Float {
        val fm = p.fontMetrics
        return centerY - (fm.ascent + fm.descent) / 2f
    }

    private fun spF(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)
}

// ----------------------------------------------------------------------
// Floating liquid-glass bottom bar: 首页 / 关于 with a sliding indicator.
//
// 1.4.1 true liquid glass (own implementation, parameters ours):
// the page beneath the bar is captured with a margin, lightly blurred,
// then run through an AGSL refraction shader — capsule/pill signed
// distance fields bend the sample coordinate inward along the edge
// gradient (strongest at the rim, flat in the middle; inward so the
// rim never pulls dark content from outside the capsule), split RGB
// dispersion at the edge, lift saturation, and light the rim from a
// fixed direction. The selected pill is a second, stronger lens over
// the same backdrop, so background content visibly bends through it
// while it slides; the pill stretches with velocity (and can be
// dragged, trailing elastically) and settles on a damped spring.
// Liquid glass off: plain opaque bar, simple slide, no sampling.
// Any shader failure falls back to the previous frosted-blur path.
// ----------------------------------------------------------------------

internal class BottomBarView(
    context: android.content.Context,
    private val palette: Palette,
) : View(context) {

    var onTabSelected: ((Int) -> Unit)? = null

    /** true = true liquid glass (refraction shader + pill lens +
     * deformation); false = plain opaque bar. */
    var liquidGlass: Boolean = true
        set(value) {
            field = value
            backdropDirty = true
            invalidate()
        }

    /** Container holding the pages; sampled for the glass backdrop. */
    var backdropSource: View? = null

    private var selected = 0
    private var indicatorFrac = 0f // 0 = home, 1 = about
    private var indicatorVelocity = 0f // frac per second
    private var springTarget = 0f
    private var animator: ValueAnimator? = null
    private var lastFrameMs = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        val matrix = ColorMatrix().apply { setSaturation(1.35f) }
        colorFilter = ColorMatrixColorFilter(matrix)
    }
    private val clipPath = Path()
    private val glassNode = RenderNode("hypertlovez-glass")
    private var backdropBitmap: Bitmap? = null
    private var backdropDirty = true

    // Drag state for the liquid indicator.
    private var downX = 0f
    private var downFrac = 0f
    private var dragging = false
    private var lastMoveX = 0f
    private var lastMoveMs = 0L

    // AGSL refraction shader, created lazily; null = unavailable and
    // the frosted-blur fallback below is used instead.
    private var liquidShader: android.graphics.RuntimeShader? = null
    private var liquidShaderFailed = false

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "底部导航：首页与关于"
        elevation = dpF(8f)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
            }
        }
        clipToOutline = true
    }

    /** Backdrop content changed (scroll / page switch): recapture. */
    fun invalidateBackdrop() {
        backdropDirty = true
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        backdropDirty = true
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    fun setSelected(index: Int, animate: Boolean) {
        selected = index
        springTarget = index.toFloat()
        if (!animate) {
            animator?.cancel()
            animator = null
            indicatorFrac = springTarget
            indicatorVelocity = 0f
            invalidate()
            return
        }
        startSpring()
    }

    /** Damped-spring settle: slight overshoot, velocity carries over
     * from a drag release so the pill keeps its liquid momentum. */
    private fun startSpring() {
        animator?.cancel()
        lastFrameMs = 0L
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            addUpdateListener {
                val now = it.currentPlayTime
                val dt = if (lastFrameMs == 0L) 0.016f
                else ((now - lastFrameMs) / 1000f).coerceIn(0.001f, 0.05f)
                lastFrameMs = now
                // Spring: stiffness/damping tuned for a soft liquid
                // settle (~0.45s, one small overshoot).
                val stiffness = 210f
                val damping = 21f
                val accel = stiffness * (springTarget - indicatorFrac) -
                    damping * indicatorVelocity
                indicatorVelocity += accel * dt
                indicatorFrac += indicatorVelocity * dt
                if (kotlin.math.abs(springTarget - indicatorFrac) < 0.0015f &&
                    kotlin.math.abs(indicatorVelocity) < 0.02f
                ) {
                    indicatorFrac = springTarget
                    indicatorVelocity = 0f
                    cancel()
                }
                invalidate()
            }
            start()
        }
    }

    private fun captureBackdrop() {
        val source = backdropSource ?: return
        if (width == 0 || height == 0) return
        // Capture beyond the capsule so edge refraction can sample
        // content outside the rim; half resolution keeps detail for
        // the bend while staying cheap (bar is small).
        val margin = dpF(CAPTURE_MARGIN_DP)
        val scale = 0.5f
        val bw = maxOf(1, ((width + margin * 2) * scale).roundToInt())
        val bh = maxOf(1, ((height + margin * 2) * scale).roundToInt())
        var bmp = backdropBitmap
        if (bmp == null || bmp.width != bw || bmp.height != bh) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            backdropBitmap = bmp
        }
        val c = Canvas(bmp)
        c.scale(scale, scale)
        // Bar and content share the root's coordinate space (content
        // fills the root), so the bar's left/top address the backdrop.
        c.translate(-left.toFloat() + margin, -top.toFloat() + margin)
        source.draw(c)
        backdropDirty = false
    }

    private fun obtainShader(): android.graphics.RuntimeShader? {
        if (liquidShaderFailed) return null
        liquidShader?.let { return it }
        return try {
            android.graphics.RuntimeShader(LIQUID_AGSL).also { liquidShader = it }
        } catch (t: Throwable) {
            liquidShaderFailed = true
            null
        }
    }

    /** Current pill geometry including velocity stretch. */
    private fun pillRect(w: Float, h: Float): RectF {
        val pad = dpF(5f)
        val baseW = (w - pad * 2) / 2f
        val stretch = if (liquidGlass) {
            (kotlin.math.abs(indicatorVelocity) * 0.16f).coerceIn(0f, 0.24f)
        } else 0f
        val pillW = baseW * (1f + stretch)
        val pillH = (h - pad * 2) * (1f - stretch * 0.42f)
        val centerX = pad + baseW * (indicatorFrac + 0.5f) +
            if (liquidGlass) (indicatorVelocity * dpF(3.2f)).coerceIn(-dpF(7f), dpF(7f)) else 0f
        val cy = h / 2f
        return RectF(centerX - pillW / 2f, cy - pillH / 2f, centerX + pillW / 2f, cy + pillH / 2f)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = h / 2f
        val capsule = RectF(0f, 0f, w, h)
        val dark = palette.dark
        val pill = pillRect(w, h)
        val pillRadius = pill.height() / 2f

        if (liquidGlass && backdropDirty) captureBackdrop()

        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(capsule, radius, radius, Path.Direction.CW)
        canvas.clipPath(clipPath)

        val bmp = if (liquidGlass) backdropBitmap else null
        val shader = if (liquidGlass && bmp != null && canvas.isHardwareAccelerated) {
            obtainShader()
        } else null
        if (!liquidGlass) {
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = palette.cardBg
            canvas.drawRect(capsule, paint)
        } else if (bmp != null && shader != null) {
            drawLiquidBackdrop(canvas, bmp, shader, w, h, pill, dark)
        } else if (bmp != null && canvas.isHardwareAccelerated) {
            // Fallback: previous frosted blur (no refraction).
            val margin = dpF(CAPTURE_MARGIN_DP)
            // Node expanded by the capture margin: a blur whose bounds
            // end at the capsule rim mixes transparent black into the
            // edge (the thick dark border); expanded bounds blur real
            // backdrop instead. Clip in onDraw keeps the capsule shape.
            glassNode.setPosition(
                -margin.toInt(), -margin.toInt(),
                width + margin.toInt(), height + margin.toInt(),
            )
            val nc = glassNode.beginRecording()
            nc.drawBitmap(
                bmp, null,
                RectF(0f, 0f, w + margin * 2, h + margin * 2), bitmapPaint,
            )
            glassNode.endRecording()
            val blur = dpF(16f)
            glassNode.setRenderEffect(
                RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP),
            )
            canvas.drawRenderNode(glassNode)
            drawGlassTint(canvas, capsule, h, dark)
        } else if (bmp != null) {
            val margin = dpF(CAPTURE_MARGIN_DP)
            canvas.drawBitmap(
                bmp, null,
                RectF(-margin, -margin, w + margin, h + margin), bitmapPaint,
            )
            drawGlassTint(canvas, capsule, h, dark)
        } else {
            paint.style = Paint.Style.FILL
            paint.color = palette.cardBg
            canvas.drawRect(capsule, paint)
        }
        canvas.restore()

        // Indicator pill. In liquid mode the shader already drew it as
        // a refracting lens tinted with the indicator colour; here we
        // only add its sheen and rim. Plain mode: opaque fill as before.
        if (!liquidGlass || shader == null) {
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                0f, pill.top, 0f, pill.bottom,
                withAlpha(
                    lerpColor(palette.bottomIndicator, Color.WHITE, 0.38f),
                    if (liquidGlass) 242 else 255,
                ),
                withAlpha(palette.bottomIndicator, if (liquidGlass) 242 else 255),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(pill, pillRadius, pillRadius, paint)
        }
        paint.shader = LinearGradient(
            0f, pill.top, 0f, pill.top + pill.height() * 0.55f,
            Color.argb(if (liquidGlass) 52 else 64, 255, 255, 255), Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(pill, pillRadius, pillRadius, Path.Direction.CW)
        canvas.clipPath(clipPath)
        canvas.drawRect(pill, paint)
        canvas.restore()
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dpF(0.8f)
        paint.color = Color.argb(if (liquidGlass) 150 else 96, 255, 255, 255)
        canvas.drawRoundRect(pill, pillRadius, pillRadius, paint)

        // Capsule rim: bright along the top, fading downward.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dpF(1f)
        paint.shader = if (liquidGlass) {
            LinearGradient(
                0f, 0f, 0f, h,
                Color.argb(if (dark) 150 else 230, 255, 255, 255),
                if (dark) Color.argb(28, 255, 255, 255) else Color.argb(44, 110, 120, 145),
                Shader.TileMode.CLAMP,
            )
        } else {
            null
        }
        if (!liquidGlass) paint.color = palette.separator
        val rimInset = dpF(0.5f)
        canvas.drawRoundRect(
            RectF(rimInset, rimInset, w - rimInset, h - rimInset),
            radius - rimInset, radius - rimInset, paint,
        )
        paint.shader = null
        paint.style = Paint.Style.FILL

        val pad = dpF(5f)
        val baseW = (w - pad * 2) / 2f
        drawTab(canvas, centerX = pad + baseW * 0.5f, home = true, frac = 1f - indicatorFrac)
        drawTab(canvas, centerX = pad + baseW * 1.5f, home = false, frac = indicatorFrac)
    }

    /** Backdrop through blur -> AGSL refraction/dispersion/rim light. */
    private fun drawLiquidBackdrop(
        canvas: Canvas,
        bmp: Bitmap,
        shader: android.graphics.RuntimeShader,
        w: Float,
        h: Float,
        pill: RectF,
        dark: Boolean,
    ) {
        val margin = dpF(CAPTURE_MARGIN_DP)
        shader.setFloatUniform("in_size", w, h)
        shader.setFloatUniform(
            "in_pill",
            pill.centerX(), pill.centerY(), pill.width() / 2f, pill.height() / 2f,
        )
        // x: rim refraction band, y: max bend, z: dispersion,
        // w: pill lens magnification.
        shader.setFloatUniform(
            "in_params", dpF(14f), dpF(9f), dpF(1.4f), 0.085f,
        )
        val tint = if (dark) Color.argb(70, 36, 36, 44) else Color.argb(66, 255, 255, 255)
        shader.setFloatUniform(
            "in_tint",
            Color.red(tint) / 255f, Color.green(tint) / 255f,
            Color.blue(tint) / 255f, Color.alpha(tint) / 255f,
        )
        // Pill lens tint: translucent so bent backdrop shows through;
        // pale indicator themes need more body than saturated ones.
        val ind = palette.bottomIndicator
        val luma = (0.2126f * Color.red(ind) + 0.7152f * Color.green(ind) +
            0.0722f * Color.blue(ind)) / 255f
        val pillAlpha = if (dark) 0.58f else if (luma > 0.75f) 0.78f else 0.62f
        shader.setFloatUniform(
            "in_pillTint",
            Color.red(ind) / 255f, Color.green(ind) / 255f,
            Color.blue(ind) / 255f, pillAlpha,
        )
        shader.setFloatUniform("in_dark", if (dark) 1f else 0f)
        shader.setFloatUniform("in_origin", margin, margin)

        // Expanded node bounds (see fallback): blur + shader sample
        // real backdrop past the rim instead of transparent black.
        glassNode.setPosition(
            -margin.toInt(), -margin.toInt(),
            width + margin.toInt(), height + margin.toInt(),
        )
        val nc = glassNode.beginRecording()
        nc.drawBitmap(bmp, null, RectF(0f, 0f, w + margin * 2, h + margin * 2), null)
        glassNode.endRecording()
        // Light blur first (detail survives for the bend), then the
        // refraction shader displaces the blurred content.
        val blur = dpF(5.5f)
        glassNode.setRenderEffect(
            RenderEffect.createChainEffect(
                RenderEffect.createRuntimeShaderEffect(shader, "content"),
                RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP),
            ),
        )
        canvas.drawRenderNode(glassNode)
    }

    private fun drawGlassTint(canvas: Canvas, capsule: RectF, h: Float, dark: Boolean) {
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f, 0f, 0f, h,
            if (dark) Color.argb(96, 44, 44, 52) else Color.argb(104, 255, 255, 255),
            if (dark) Color.argb(118, 16, 16, 20) else Color.argb(66, 255, 255, 255),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(capsule, paint)
        paint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.6f,
            Color.argb(if (dark) 44 else 72, 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, capsule.right, h * 0.6f, paint)
        paint.shader = null
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private fun drawTab(canvas: Canvas, centerX: Float, home: Boolean, frac: Float) {
        val cy = height / 2f
        // Selected content deforms with the liquid pill while moving.
        val deform = if (liquidGlass) {
            (kotlin.math.abs(indicatorVelocity) * 0.10f).coerceIn(0f, 0.15f) *
                frac.coerceIn(0f, 1f)
        } else 0f
        canvas.save()
        if (deform > 0.001f) {
            canvas.scale(1f + deform, 1f - deform * 0.4f, centerX, cy)
        }
        val unselected =
            if (palette.dark) Color.argb(205, 255, 255, 255) else Color.argb(190, 22, 22, 28)
        val color = lerpColor(unselected, palette.bottomSelectedText, frac)
        val text = if (home) "首页" else "关于"
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, 600, false)
        paint.textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 14.5f, resources.displayMetrics,
        )
        val textW = paint.measureText(text)
        val iconSize = dpF(20f)
        val gap = dpF(6f)
        val groupW = iconSize + gap + textW
        val iconCx = centerX - groupW / 2f + iconSize / 2f
        if (home) drawHomeIcon(canvas, iconCx, cy, iconSize, color)
        else drawPersonIcon(canvas, iconCx, cy, iconSize, color)
        paint.style = Paint.Style.FILL
        paint.color = color
        val fm = paint.fontMetrics
        canvas.drawText(
            text,
            centerX - groupW / 2f + iconSize + gap,
            cy - (fm.ascent + fm.descent) / 2f,
            paint,
        )
        canvas.restore()
    }

    private fun drawHomeIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val s = size / 2f
        val path = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            moveTo(cx, cy - s)
            lineTo(cx + s * 0.92f, cy - s * 0.08f)
            lineTo(cx + s * 0.72f, cy - s * 0.08f)
            lineTo(cx + s * 0.72f, cy + s * 0.88f)
            lineTo(cx - s * 0.72f, cy + s * 0.88f)
            lineTo(cx - s * 0.72f, cy - s * 0.08f)
            lineTo(cx - s * 0.92f, cy - s * 0.08f)
            close()
            addRect(
                RectF(cx - s * 0.24f, cy + s * 0.18f, cx + s * 0.24f, cy + s * 0.88f),
                Path.Direction.CW,
            )
        }
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawPath(path, paint)
    }

    private fun drawPersonIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val s = size / 2f
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawCircle(cx, cy - s * 0.42f, s * 0.42f, paint)
        val shoulders = Path().apply {
            moveTo(cx - s * 0.85f, cy + s * 0.95f)
            cubicTo(
                cx - s * 0.85f, cy + s * 0.25f,
                cx - s * 0.42f, cy + s * 0.05f,
                cx, cy + s * 0.05f,
            )
            cubicTo(
                cx + s * 0.42f, cy + s * 0.05f,
                cx + s * 0.85f, cy + s * 0.25f,
                cx + s * 0.85f, cy + s * 0.95f,
            )
            close()
        }
        canvas.drawPath(shoulders, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pad = dpF(5f)
        val baseW = (width - pad * 2) / 2f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                animator = null
                downX = event.x
                downFrac = indicatorFrac
                dragging = false
                lastMoveX = event.x
                lastMoveMs = event.eventTime
                indicatorVelocity = 0f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                if (!dragging && kotlin.math.abs(dx) > dpF(6f)) dragging = true
                if (dragging && baseW > 0f) {
                    // Elastic overshoot past either end, like pulling
                    // a droplet; velocity feeds the stretch.
                    val raw = downFrac + dx / baseW
                    indicatorFrac = when {
                        raw < 0f -> raw * 0.32f
                        raw > 1f -> 1f + (raw - 1f) * 0.32f
                        else -> raw
                    }
                    val dt = ((event.eventTime - lastMoveMs) / 1000f)
                        .coerceIn(0.004f, 0.1f)
                    val instV = ((event.x - lastMoveX) / baseW) / dt
                    indicatorVelocity = indicatorVelocity * 0.55f + instV * 0.45f
                    lastMoveX = event.x
                    lastMoveMs = event.eventTime
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasDragging = dragging
                dragging = false
                val index = if (wasDragging) {
                    if (indicatorFrac > 0.5f) 1 else 0
                } else {
                    if (event.x < width / 2f) 0 else 1
                }
                performClick()
                if (index != selected || index == 0) {
                    // switchTab calls setSelected, springing from the
                    // current (possibly dragged) position + velocity.
                    onTabSelected?.invoke(index)
                    if (index == selected && indicatorFrac != index.toFloat()) {
                        springTarget = index.toFloat()
                        startSpring()
                    }
                } else {
                    springTarget = index.toFloat()
                    startSpring()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    companion object {
        private const val CAPTURE_MARGIN_DP = 26f

        // Own AGSL: capsule + pill SDF refraction with dispersion and
        // directional rim light over the blurred backdrop sample.
        private const val LIQUID_AGSL = """
            uniform shader content;
            uniform float2 in_size;
            uniform float4 in_pill;
            uniform float4 in_params;
            uniform float4 in_tint;
            uniform float4 in_pillTint;
            uniform float in_dark;
            uniform float2 in_origin;

            float sdRoundBox(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + r;
                return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
            }
            float capsuleSd(float2 c) {
                float2 b = in_size * 0.5;
                return sdRoundBox(c - b, b, b.y);
            }
            float pillSd(float2 c) {
                return sdRoundBox(c - in_pill.xy, in_pill.zw, in_pill.w);
            }
            float2 gradOf(float2 c, float which) {
                float e = 0.75;
                float dx;
                float dy;
                if (which < 0.5) {
                    dx = capsuleSd(c + float2(e, 0.0)) - capsuleSd(c - float2(e, 0.0));
                    dy = capsuleSd(c + float2(0.0, e)) - capsuleSd(c - float2(0.0, e));
                } else {
                    dx = pillSd(c + float2(e, 0.0)) - pillSd(c - float2(e, 0.0));
                    dy = pillSd(c + float2(0.0, e)) - pillSd(c - float2(0.0, e));
                }
                float2 g = float2(dx, dy);
                float l = length(g);
                return l > 0.0001 ? g / l : float2(0.0, -1.0);
            }
            float rimFactor(float sd, float band) {
                float t = clamp(1.0 + sd / band, 0.0, 1.0);
                return t * t * (3.0 - 2.0 * t);
            }
            half4 main(float2 rawCoord) {
                float2 coord = rawCoord - in_origin;
                float band = in_params.x;
                float bend = in_params.y;
                float disp = in_params.z;
                float sd = capsuleSd(coord);
                float2 g = gradOf(coord, 0.0);
                float rim = rimFactor(sd, band);
                // Refract inward: sampling outward past the rim pulls
                // the dark text/shadow below the bar into a thick
                // black border; a real lens edge shows compressed
                // content from inside the capsule.
                float2 sampleAt = coord - g * (bend * rim * rim);

                float psd = pillSd(coord);
                float2 pg = gradOf(coord, 1.0);
                float prim = rimFactor(psd, band * 0.85);
                float inPill = smoothstep(1.0, -1.0, psd);
                // Pill lens: magnify toward its centre and bend harder
                // at its rim, so content warps as the pill passes over.
                float2 magnified = in_pill.xy + (coord - in_pill.xy) * (1.0 - in_params.w);
                sampleAt = mix(sampleAt, magnified - pg * (bend * 1.25 * prim * prim), inPill);

                float2 spread = (g * rim + pg * prim * inPill) * disp;
                // Never sample outside the capsule: clamp to a small
                // inset so no outside darkness can enter the rim.
                float2 lo = float2(2.0);
                float2 hi = in_size - float2(2.0);
                half3 col;
                col.r = content.eval(clamp(sampleAt + spread, lo, hi) + in_origin).r;
                col.g = content.eval(clamp(sampleAt, lo, hi) + in_origin).g;
                col.b = content.eval(clamp(sampleAt - spread, lo, hi) + in_origin).b;
                float a = content.eval(clamp(sampleAt, lo, hi) + in_origin).a;

                // Saturation lift, then glass tint.
                float luma = dot(col, half3(0.2126, 0.7152, 0.0722));
                // Saturation lift fades at the rim so edge content
                // cannot turn into a saturated dark band.
                col = mix(half3(luma), col, mix(1.45, 1.08, rim));
                col = mix(col, half3(in_tint.rgb), in_tint.a);
                // Pill lens tint over the bent backdrop.
                col = mix(col, half3(in_pillTint.rgb), in_pillTint.a * inPill);

                // Directional rim light: key light top-left, weaker
                // bounce from bottom-right, hairline at the edge.
                float hair = exp(min(sd, 0.0) * 0.55);
                float key = pow(max(dot(g, normalize(float2(-0.45, -1.0))), 0.0), 2.0);
                float bounce = pow(max(dot(g, normalize(float2(0.5, 1.0))), 0.0), 3.0);
                float light = hair * (key * 0.55 + bounce * 0.22 + 0.10);
                col += half3(light * mix(0.75, 0.45, in_dark));
                // Rim body lift: the edge band itself brightens toward
                // glass white (light) / pale gray (dark) instead of
                // darkening, all the way around the capsule.
                float rimBody = rim * rim;
                half3 rimTone = half3(mix(0.98, 0.42, in_dark));
                col = mix(col, rimTone, rimBody * mix(0.38, 0.22, in_dark));

                float pillHair = exp(min(psd, 0.0) * 0.6) * inPill;
                float pkey = pow(max(dot(pg, normalize(float2(-0.45, -1.0))), 0.0), 2.0);
                col += half3(pillHair * (pkey * 0.35 + 0.06));

                // Top sheen.
                float sheen = clamp(1.0 - coord.y / (in_size.y * 0.62), 0.0, 1.0);
                col += half3(sheen * sheen * mix(0.10, 0.05, in_dark));

                float cov = clamp(0.5 - sd, 0.0, 1.0);
                return half4(col * cov, max(a, 1.0) * cov);
            }
        """
    }
}


// ----------------------------------------------------------------------
// Category icon tiles (1.3.7): iOS-style colored rounded squares with
// a white glyph drawn per category (return chevron / island pills /
// margin brackets / privacy eye). Pure decoration.
// ----------------------------------------------------------------------

internal class CategoryIconView(
    context: android.content.Context,
    private val kind: Int,
    private val color: Int,
) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawRoundRect(RectF(0f, 0f, w, h), w * 0.28f, w * 0.28f, paint)
        paint.color = Color.WHITE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        val cx = w / 2f
        val cy = h / 2f
        when (kind) {
            KIND_RETURN -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = w * 0.11f
                val path = Path().apply {
                    moveTo(cx + w * 0.14f, cy - h * 0.22f)
                    lineTo(cx - w * 0.14f, cy)
                    lineTo(cx + w * 0.14f, cy + h * 0.22f)
                }
                canvas.drawPath(path, paint)
            }
            KIND_ISLAND -> {
                paint.style = Paint.Style.FILL
                // Big pill + small pill, like a dual-island group.
                canvas.drawRoundRect(
                    RectF(cx - w * 0.30f, cy - h * 0.13f, cx + w * 0.08f, cy + h * 0.13f),
                    h * 0.13f, h * 0.13f, paint,
                )
                canvas.drawRoundRect(
                    RectF(cx + w * 0.15f, cy - h * 0.13f, cx + w * 0.31f, cy + h * 0.13f),
                    h * 0.13f, h * 0.13f, paint,
                )
            }
            KIND_MARGINS -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = w * 0.10f
                // Inward brackets from both edges.
                val left = Path().apply {
                    moveTo(cx - w * 0.08f, cy - h * 0.20f)
                    lineTo(cx - w * 0.28f, cy - h * 0.20f)
                    lineTo(cx - w * 0.28f, cy + h * 0.20f)
                    lineTo(cx - w * 0.08f, cy + h * 0.20f)
                }
                val right = Path().apply {
                    moveTo(cx + w * 0.08f, cy - h * 0.20f)
                    lineTo(cx + w * 0.28f, cy - h * 0.20f)
                    lineTo(cx + w * 0.28f, cy + h * 0.20f)
                    lineTo(cx + w * 0.08f, cy + h * 0.20f)
                }
                canvas.drawPath(left, paint)
                canvas.drawPath(right, paint)
            }
            KIND_APPEARANCE -> {
                // Half-filled circle: light/dark appearance glyph.
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = w * 0.09f
                canvas.drawCircle(cx, cy, w * 0.27f, paint)
                paint.style = Paint.Style.FILL
                val half = Path().apply {
                    moveTo(cx, cy - h * 0.27f)
                    arcTo(
                        RectF(cx - w * 0.27f, cy - h * 0.27f, cx + w * 0.27f, cy + h * 0.27f),
                        -90f, 180f, false,
                    )
                    close()
                }
                canvas.drawPath(half, paint)
            }
            else -> { // KIND_PRIVACY: eye with slash
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = w * 0.09f
                val eye = Path().apply {
                    moveTo(cx - w * 0.30f, cy)
                    quadTo(cx, cy - h * 0.34f, cx + w * 0.30f, cy)
                    quadTo(cx, cy + h * 0.34f, cx - w * 0.30f, cy)
                }
                canvas.drawPath(eye, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, w * 0.09f, paint)
                paint.style = Paint.Style.STROKE
                canvas.drawLine(
                    cx - w * 0.26f, cy + h * 0.26f,
                    cx + w * 0.26f, cy - h * 0.26f, paint,
                )
            }
        }
    }

    companion object {
        const val KIND_RETURN = 0
        const val KIND_ISLAND = 1
        const val KIND_MARGINS = 2
        const val KIND_PRIVACY = 3
        const val KIND_APPEARANCE = 4
    }
}

// ----------------------------------------------------------------------
// Module logo (1.0.6, self-drawn): return chevron + heart on a warm
// gradient rounded square — "back" meets "lovez".
// ----------------------------------------------------------------------

internal class LogoView(context: android.content.Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = w * 0.24f
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f, 0f, w, h,
            Color.rgb(0xFF, 0x5E, 0x7E), Color.rgb(0xFF, 0x9A, 0x5C),
            Shader.TileMode.CLAMP,
        )
        paint.setShadowLayer(dpF(10f), 0f, dpF(4f), Color.argb(64, 0xFF, 0x5E, 0x7E))
        canvas.drawRoundRect(RectF(0f, 0f, w, h), radius, radius, paint)
        paint.clearShadowLayer()
        paint.shader = null

        // Return chevron (left).
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w * 0.085f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = Color.WHITE
        val chevron = Path().apply {
            moveTo(w * 0.40f, h * 0.33f)
            lineTo(w * 0.235f, h * 0.50f)
            lineTo(w * 0.40f, h * 0.67f)
        }
        canvas.drawPath(chevron, paint)

        // Heart (right of the chevron).
        paint.style = Paint.Style.FILL
        canvas.drawPath(heartPath(w * 0.645f, h * 0.53f, w * 0.185f), paint)
    }

    private fun heartPath(cx: Float, cy: Float, r: Float): Path = Path().apply {
        moveTo(cx, cy + r * 0.95f)
        cubicTo(cx - r * 1.55f, cy + r * 0.05f, cx - r * 0.95f, cy - r * 1.05f, cx, cy - r * 0.38f)
        cubicTo(cx + r * 0.95f, cy - r * 1.05f, cx + r * 1.55f, cy + r * 0.05f, cx, cy + r * 0.95f)
        close()
    }
}

// ----------------------------------------------------------------------
// Developer avatars: user-supplied photos (1.0.7) — 杰Jay's chosen
// image and 小八's yellow monster holding the bunny — circle-cropped;
// the 1.0.6 self-drawn versions remain as decode-failure fallback.
// ----------------------------------------------------------------------

internal class AvatarView(
    context: android.content.Context,
    private val kind: Int,
) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clipPath = Path()

    private val bitmap: Bitmap? by lazy {
        val resId = if (kind == KIND_JAY) R.drawable.avatar_jay else R.drawable.avatar_xiaoba
        runCatching { BitmapFactory.decodeResource(resources, resId) }.getOrNull()
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) / 2f
        clipPath.reset()
        clipPath.addCircle(cx, cy, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        val bmp = bitmap
        if (bmp != null) {
            canvas.drawBitmap(bmp, null, RectF(cx - r, cy - r, cx + r, cy + r), bitmapPaint)
        } else if (kind == KIND_JAY) {
            drawJay(canvas, cx, cy, r)
        } else {
            drawXiaoba(canvas, cx, cy, r)
        }
        canvas.restore()
    }

    private fun drawJay(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            cx - r, cy - r, cx + r, cy + r,
            Color.rgb(0x0A, 0x84, 0xFF), Color.rgb(0xBF, 0x5A, 0xF2),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r, paint)
        paint.shader = null
        paint.color = Color.WHITE
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, 700, false)
        paint.textSize = r * 1.05f
        paint.textAlign = Paint.Align.CENTER
        val fm = paint.fontMetrics
        canvas.drawText("J", cx, cy - (fm.ascent + fm.descent) / 2f, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    private fun drawXiaoba(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Warm backdrop, then the yellow monster holding bunny ears up.
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(0xFF, 0xF1, 0xD6)
        canvas.drawCircle(cx, cy, r, paint)

        // Bunny ears (white, pink inner).
        for (side in intArrayOf(-1, 1)) {
            val earCx = cx + side * r * 0.34f
            canvas.save()
            canvas.rotate(side * 14f, earCx, cy - r * 0.55f)
            paint.color = Color.WHITE
            canvas.drawOval(
                RectF(earCx - r * 0.17f, cy - r * 1.02f, earCx + r * 0.17f, cy - r * 0.38f),
                paint,
            )
            paint.color = Color.rgb(0xFF, 0xC2, 0xD1)
            canvas.drawOval(
                RectF(earCx - r * 0.08f, cy - r * 0.92f, earCx + r * 0.08f, cy - r * 0.48f),
                paint,
            )
            canvas.restore()
        }

        // Yellow body/head.
        paint.color = Color.rgb(0xFF, 0xC9, 0x3C)
        canvas.drawOval(
            RectF(cx - r * 0.72f, cy - r * 0.52f, cx + r * 0.72f, cy + r * 1.05f),
            paint,
        )

        // Eyes and smile.
        paint.color = Color.rgb(0x33, 0x2B, 0x1A)
        canvas.drawCircle(cx - r * 0.27f, cy + r * 0.02f, r * 0.075f, paint)
        canvas.drawCircle(cx + r * 0.27f, cy + r * 0.02f, r * 0.075f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.07f
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawArc(
            RectF(cx - r * 0.22f, cy + r * 0.02f, cx + r * 0.22f, cy + r * 0.42f),
            25f, 130f, false, paint,
        )
        paint.style = Paint.Style.FILL

        // Rosy cheeks.
        paint.color = Color.argb(120, 0xFF, 0x8F, 0xAB)
        canvas.drawCircle(cx - r * 0.47f, cy + r * 0.28f, r * 0.13f, paint)
        canvas.drawCircle(cx + r * 0.47f, cy + r * 0.28f, r * 0.13f, paint)
    }

    companion object {
        const val KIND_JAY = 0
        const val KIND_XIAOBA = 1
    }
}
