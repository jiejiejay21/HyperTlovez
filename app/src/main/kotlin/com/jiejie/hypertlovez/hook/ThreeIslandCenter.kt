package com.jiejie.hypertlovez.hook

import android.animation.ValueAnimator
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.AnimationUtils
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tanh

/**
 * 「双岛/三岛居中」(1.1.0, extended 1.1.1): when two or more compact
 * super-island pills are visible (double island = long task pill +
 * resident pill has the same group length problem as triple island),
 * centre the island group as a whole and squeeze the status-bar clock
 * toward the start edge by the amount the centred group needs,
 * mirroring iOS. A single island stays native. When the count drops
 * below two (or an island expands, or the setting is turned off) both
 * offsets animate back to zero. Triggering is length/offset driven:
 * the group must also be wide enough to matter.
 *
 * Structure verified against MiuiSystemUI 17.03.260226.r and
 * HyperIsland 3.3.9:
 *  - islands live in a separate plugin window whose root class is
 *    miui.systemui.dynamicisland.window.DynamicIslandWindowView
 *    (a FrameLayout); it is discoverable through
 *    WindowInspector.getGlobalWindowViews(), the same mechanism
 *    HyperIsland's ThreeIslandHook uses;
 *  - each pill is a DynamicIslandContentView with getState(),
 *    getCurrentIslandData()->getKey() and getBackgroundView(); the
 *    background view carries getActualLeft/Top/Width/Height;
 *  - SystemUI's DynamicIslandController.onIslandViewChanged(Bundle)
 *    receives add/remove/width/data/expand actions (action_key), which
 *    gives event-driven recompute triggers -- no polling;
 *  - HyperIsland implements/manages the third island itself
 *    (ThreeIslandHook, width reservation, auto-balance), so this
 *    feature never moves individual content views and never intercepts
 *    its geometry writes. It only offsets the whole island window
 *    root by its own translationX component, which shifts drawing and
 *    touch together and leaves plugin-local rects untouched.
 *
 * 1.1.1 robustness (1.1.0 had no effect on device, fail-open):
 *  - root discovery no longer relies on a single hidden-API call:
 *    WindowManagerGlobal.addView is hooked to capture the island
 *    window as it is added (HyperIsland itself has an addView
 *    fallback hook), with reflective WindowInspector as fallback;
 *  - pill counting no longer dedupes by island key (the third pill
 *    may reuse a native key) and no longer excludes Fake-named
 *    content views; only geometric overlap dedupes;
 *  - offset application uses root translationX instead of
 *    WindowManager.updateViewLayout, whose failure previously
 *    disabled the feature permanently until toggled;
 *  - failures now cool down and re-arm on the next island event
 *    instead of disabling until the setting is toggled.
 *
 * Clock ownership is split by component: ReturnSlotController owns
 * translationY (upward squeeze), this feature owns only its own
 * translationX component (appliedClockOffset). Restoration subtracts
 * exactly the component written here, preserving any external baseline.
 * The return entry anchor is computed from bar width in
 * ReturnSlotController and never follows clock translationX, so
 * squeezing the clock cannot squeeze away or cover the entry; the
 * centred island's start edge is additionally constrained to stay
 * clear of the entry touch slot while it is showing.
 *
 * State matrix (islands x return entry):
 *  - 0/1 islands, no entry: island native, clock X/Y baseline.
 *  - 0/1 islands, entry:    island native, clock X baseline,
 *                           Y squeezed up, entry below clock.
 *  - 2/3 islands, no entry: group centred, clock X squeezed left
 *                           by group length, Y baseline.
 *  - 2/3 islands, entry:    group centred (entry-clear), clock X
 *                           squeezed left plus a small extra amount
 *                           scaled by entry progress, Y squeezed up,
 *                           entry anchor unchanged and tappable.
 * Every transition animates from the currently applied offsets, so
 * island add/remove and entry show/hide never jump, and the final
 * cleared state is exactly zero X component + baseline Y.
 *
 * Fail-open: any exception disables only this feature, restores the
 * island window and clock, and leaves status-bar return untouched.
 * Toggling the setting off/on re-arms it.
 *
 * Island side centering (1.2.1, independent switch): whenever a
 * compact island is present (single island included), the clock
 * centres in the gap between the bar start edge and the island
 * group start edge, and the right-side system icons (signal/Wi-Fi/
 * battery, the system_icons container) centre in the gap between
 * the island group end edge and the bar end edge, iPhone-style.
 * The island group edges used are the final edges after double/
 * triple-island centering, so the two features compose: island
 * group centres first, sides centre around it. The clock keeps a
 * single translationX component owned here: side centering
 * replaces (never stacks with) the older clock squeeze. The return
 * entry anchor is independent of clock X, so side centering cannot
 * squeeze it away; entry clearance still constrains the island
 * group start edge as before. Right icons move as one container by
 * an own translationX component; layout and click targets move
 * with it, and the native bounds are recovered by subtracting the
 * applied component, so other modules' right-side changes are
 * preserved as the baseline. Turning the switch off animates both
 * sides back to the custom-margin baseline (below), not native;
 * island centering is unaffected.
 *
 * Custom side margins (1.2.2, resident baseline; 1.2.3 split by
 * island count): left/right margins pull the clock / right icons
 * in toward the island, always — no island, island expanded, or
 * both island switches off, both sides rest at the no-island
 * margin position (0dp = native). No-island / single-island /
 * double-island+ each keep their own left/right pair, because a
 * value that looks right beside a wide double-island group
 * over-pulls beside a single pill. Island-count changes switch
 * the margin target (debounced) and the same 110ms exponential
 * smoothing carries both sides over with no jump. Island
 * centering, side centering and the return-entry squeeze all
 * compose on top of this baseline.
 *
 * Predictive animation (1.3.3, HyperIsland author suggestion):
 * while the island is being swiped, clock and right icons bounce
 * a few dp in the swipe direction even when the island group
 * width does not change (three-island style), then spring back
 * on release. It is a separate component added on top of the
 * base clock/right offsets at write time only: base targets,
 * island window movement and touch handling never see it, the
 * touch hook stays purely observational, and it settles to
 * exactly zero. 1.3.5: the island touch hooks are installed
 * from the captured island root, because the dynamic-island
 * plugin classes are invisible to SystemUI's package
 * classloader (install-time resolution silently left only the
 * status-bar dispatch point, which island touches never reach).
 */
class ThreeIslandCenter(private val api: XposedInterface) {

    private data class Pill(val rect: Rect, val key: String?, val state: String)
    private data class Snapshot(
        val pills: List<Pill>,
        val group: Rect?,
        val expanded: Boolean,
        val signature: String,
    )
    private data class Targets(
        val root: Float,
        val clock: Float,
        val right: Float,
    )

    private data class ContentMethods(
        val getState: Method?,
        val getBackgroundView: Method?,
        val getCurrentIslandData: Method?,
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    private var controllerRef: WeakReference<ReturnSlotController>? = null
    private var barRef: WeakReference<View>? = null
    private var clockRef: WeakReference<View>? = null
    private var entryRef: WeakReference<View>? = null
    private var rightRef: WeakReference<View>? = null
    private var rootRef: WeakReference<FrameLayout>? = null
    private var listenedRootRef: WeakReference<FrameLayout>? = null

    private var returnProgress = 0f
    private var appliedRootOffset = 0f
    private var appliedClockOffset = 0f
    // 1.2.6: absolute external baseline for the clock ONLY.
    private var clockBaseline = 0f
    private var clockBaselineInit = false
    private var appliedRightOffset = 0f
    // 1.3.3 predictive animation bookkeeping. appliedClock/Right
    // remain the TOTAL components written to the views (base +
    // predictive) so native-geometry recovery by subtraction stays
    // exact; baseClock/Right are the layout targets' smoothed
    // values without the bounce, and predictiveOffset is the
    // spring state added on top at write time.
    private var baseClockOffset = 0f
    private var baseRightOffset = 0f
    @Volatile private var predictiveTargetPx = 0f
    private var predictiveOffsetPx = 0f
    private var predictiveVelocityPxPerSec = 0f
    @Volatile private var predictiveDownX = 0f
    @Volatile private var predictiveLastX = 0f
    @Volatile private var predictiveLastMs = 0L
    @Volatile private var predictiveSwipeVelocity = 0f
    @Volatile private var predictivePointerId = -1
    // 1.3.4: dedupe the same MotionEvent observed at several
    // dispatch levels (island root -> content view share one event
    // object), and throttle predictive drive logging.
    @Volatile private var lastObservedDownTime = -1L
    @Volatile private var lastObservedEventTime = -1L
    @Volatile private var lastObservedAction = -1
    @Volatile private var predictiveLogMs = 0L
    @Volatile private var predictiveSource = ""
    // 1.3.5: island plugin classes hooked at root-capture time,
    // once per class (see ensureIslandTouchHooks).
    private val hookedIslandTouchClasses =
        Collections.newSetFromMap(IdentityHashMap<Class<*>, Boolean>())
    @Volatile private var predictiveImpulseUntilMs = 0L
    private val sideListenedViews =
        Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
    private var disabled = false
    private var disabledUntilMs = 0L
    private var failureCount = 0
    @Volatile
    private var capturedRootRef: WeakReference<FrameLayout>? = null

    private var framePosted = false
    private var lastFrameNs = 0L
    private var lastEventMs = 0L
    private var stableFrames = 0
    private var lastSignature = ""
    private var lastLoggedSignature = ""

    // Diagnostic signals from SystemUI island bundles. They trigger
    // recompute and are logged, but visible-pill detection is primary:
    // islandMap/data-size semantics do not prove visible pill count
    // (HyperIsland's third pill may reuse a native key).
    // 1.2.3 margin state debounce: island-count flicker must not
    // bounce the margin target; a new state must persist briefly.
    private var marginState = Prefs.MARGIN_STATE_NONE
    private var marginStateInit = false
    private var pendingMarginState = -1
    private var pendingMarginSinceMs = 0L

    // 1.2.7 privacy-icon hide: debounced island presence, the
    // HyperTweak left container we fade, and control-centre rows.
    private var privacyIslandPresent = false
    private var privacyPresentInit = false
    private var pendingPrivacyPresent: Boolean? = null
    private var pendingPrivacySinceMs = 0L
    private var privacyContainerRef: WeakReference<View>? = null
    private var privacyAnimator: ValueAnimator? = null
    private var privacyTargetAlpha = 1f
    private var privacyLoggedContainer = false
    // 1.2.8: HyperTweak's 1.5s reconcile -> restoreHandover()
    // resets container alpha to 1; our frame loop has settled by
    // then, so nothing re-asserted the hide and icons flashed back
    // after ~1s. A pre-draw guard corrects the alpha before the
    // frame is drawn (event-driven, no polling).
    private var privacyGuardView: WeakReference<View>? = null
    private var privacyGuardListener: ViewTreeObserver.OnPreDrawListener? = null
    private var privacyGuardCorrections = 0
    private var privacyGuardWindowStartMs = 0L
    private var privacyGuardDisabled = false
    private val ccGuardListeners =
        IdentityHashMap<View, ViewTreeObserver.OnPreDrawListener>()
    // 1.2.9: source interception instead of after-the-fact
    // correction. HyperTweak's 1.5s reconcile resets the container
    // alpha to 1; the 1.2.8 pre-draw guard rewrote it to 0, but a
    // reset landing after pre-draw (or on a stale observer) still
    // flashed one frame. Hooking View.setAlpha and rewriting the
    // argument to 0 for the tagged container while locked means
    // the reset value never lands at all -- no flash, no fight.
    @Volatile private var privacyLockHide = false
    @Volatile private var privacySelfWrite = false
    @Volatile private var privacyAnimatedAlpha = 1f
    private var privacyInterceptCount = 0
    private val ccLockedViews: MutableSet<View> =
        Collections.synchronizedSet(
            Collections.newSetFromMap(IdentityHashMap<View, Boolean>()),
        )
    private val ccRowRefs = mutableListOf<WeakReference<View>>()
    private val ccHiddenAlphas = WeakHashMap<View, Float>()
    private var slotGetter: Method? = null
    private var slotGetterResolved = false

    private var lastRegionRect: Rect? = null
    private var lastRegionAtMs = 0L
    // 1.3.0 diagnostic: merged native island bounds from the last
    // computeTargets(), logged for HyperIsland author feedback.
    private var lastMergedGroup: Rect? = null
    private var lastDataSize: Int? = null
    private var lastBundleExpanded = false
    // 1.3.1: short geometry hold. Swipe/delete transitions make the
    // counted pill set flicker (n 3->2->1 within ~100ms, device log
    // 2026-12-16 19:21:32) while dataSize/Region still say the
    // multi-island group exists; dropping to baseline targets for
    // those frames yanked the island root and clock back and forth
    // ("three islands for an instant, then gone"). Hold the last
    // multi-island targets briefly; a real collapse (dataSize<2)
    // releases immediately.
    private var heldMultiTargets: Targets? = null
    private var heldMultiAtMs = 0L
    // 1.3.2: centering moves the island WINDOW (explicit width +
    // LEFT gravity + LayoutParams.x), not root translationX.
    // translationX shifted drawing only: the window input region
    // stayed at native coords, so HyperIsland's three-island
    // swipe (local getX hit-test + SwipeEventCoordinator) saw a
    // visual/touch mismatch equal to the offset and the third
    // island would not reveal / flashed back (1.1.2-1.1.6, 1.3.1
    // device video). 1.1.3/1.1.5 wrote LayoutParams.x while the
    // window width was MATCH_PARENT, so x was ignored and the
    // island never moved; pinning width to the display width
    // makes x effective: drawing, input region and local coords
    // move together, local hit-testing stays in native coords.
    private var rootBaselineX: Int? = null
    private var rootBaselineGravity: Int? = null
    private var rootBaselineWidth: Int? = null
    private var rootBaselineFor: WeakReference<FrameLayout>? = null
    private var appliedWindowOffsetPx = 0
    private var windowMoveFailed = false
    private var windowMoveLogged = false
    // Touch hold: while a finger is on the island window, targets
    // freeze at the applied offsets so the window does not move
    // under the gesture (local-x delta would otherwise include
    // our centering motion); release re-schedules smooth centering.
    @Volatile private var islandTouchActive = false
    @Volatile private var islandTouchDownMs = 0L

    private val methodsCache = HashMap<Class<*>, ContentMethods>()
    private val dataKeyMethods = HashMap<Class<*>, Method?>()

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            framePosted = false
            runCatching { onFrame(frameTimeNanos) }
                .onFailure { fail("frame", it) }
        }
    }

    private val rootLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        schedule("root-layout")
    }
    // No hierarchy-change listener on the island root: ViewGroup has
    // only a setter, so installing ours could overwrite HyperIsland's.
    // Child add/remove still surfaces via layout + island bundles.
    private val rootAttachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = schedule("root-attached")
        override fun onViewDetachedFromWindow(v: View) {
            postMain {
                if (rootRef?.get() === v) {
                    // Window is gone; its offset dies with it. The clock
                    // component still needs an animated restore.
                    rootRef = null
                    appliedRootOffset = 0f
                    appliedWindowOffsetPx = 0
                    rootBaselineFor = null
                    rootBaselineX = null
                    rootBaselineGravity = null
                    rootBaselineWidth = null
                    // 1.3.0: window gone -> drop its island occupancy.
                    lastRegionRect = null
                    lastMergedGroup = null
                    schedule("root-detached")
                }
            }
        }
    }

    fun install(classLoader: ClassLoader) {
        Prefs.addOnChangedListener {
            postMain {
                // Margins are resident, so any settings change re-arms.
                disabled = false
                failureCount = 0
                schedule("settings")
            }
        }
        installFeature("island controller") { hookIslandController(classLoader) }
        installFeature("status bar view (island)") { hookStatusBarView(classLoader) }
        installFeature("window addView (island)") { hookWindowAddView() }
        installFeature("control centre rows (privacy)") {
            hookControlCentreRows(classLoader)
        }
        installFeature("privacy alpha lock") { hookPrivacyAlphaLock() }
        installFeature("island touch hold") { hookIslandTouchHold(classLoader) }
        Log.i(
            Prefs.TAG,
            "three island centre installed enabled=${Prefs.threeIslandCenter} " +
                "sideCenter=${Prefs.islandSideCenter} " +
                "hidePrivacy=${Prefs.hidePrivacyWithIsland} " +
                "privacyStatusBarOnly=${Prefs.privacyHideStatusBarOnly} " +
                "predictive=${Prefs.predictiveAnimation} " +
                "predictiveStrengthDp=${Prefs.predictiveStrengthDp}",
        )
        schedule("install")
    }

    /** Observational callback from status-bar return; never throws. */
    fun onReturnController(controller: ReturnSlotController) {
        runCatching {
            controllerRef = WeakReference(controller)
            setBar(controller.statusBar)
            setClock(controller.clockView)
            entryRef = WeakReference(controller.entrySlot)
            returnProgress = controller.entryProgress
            schedule("return-progress")
        }.onFailure { Log.w(Prefs.TAG, "three island return callback failed", it) }
    }

    // ---------------------------------------------------------------- hooks

    private fun installFeature(name: String, block: () -> Unit) {
        runCatching { block() }
            .onSuccess { Log.i(Prefs.TAG, "HOOK_OK $name") }
            .onFailure { Log.w(Prefs.TAG, "HOOK_SKIPPED $name: ${it.message}") }
    }

    private fun hook(method: Method, hooker: XposedInterface.Hooker) {
        api.hook(method)
            .setPriority(HOOK_PRIORITY)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept(hooker)
    }

    private fun hookIslandController(classLoader: ClassLoader) {
        // Verified in MiuiSystemUI 17.03.260226.r classes2.dex:
        // public final onIslandViewChanged(Bundle): Bundle, dispatching
        // on Bundle key "action_key".
        val clazz = Class.forName(
            "com.android.systemui.statusbar.notification.DynamicIslandController",
            false, classLoader,
        )
        val method = clazz.getDeclaredMethod("onIslandViewChanged", Bundle::class.java)
        hook(method) { chain ->
            val result = chain.proceed()
            runCatching {
                val bundle = chain.args.getOrNull(0) as? Bundle
                if (bundle != null) onIslandBundle(bundle)
            }.onFailure { Log.w(Prefs.TAG, "three island bundle parse failed", it) }
            result
        }
    }

    private fun hookStatusBarView(classLoader: ClassLoader) {
        val clazz = Class.forName(
            "com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView",
            false, classLoader,
        )
        val method = clazz.getDeclaredMethod("onFinishInflate")
        hook(method) { chain ->
            val result = chain.proceed()
            runCatching {
                val bar = chain.thisObject as? View
                if (bar != null) postMain { onStatusBar(bar) }
            }.onFailure { Log.w(Prefs.TAG, "three island bar capture failed", it) }
            result
        }
    }

    /**
     * Capture the island window root as it is added to the window
     * manager. This does not depend on hidden-API window inspection,
     * which may be blocked for module code even inside SystemUI.
     */
    private fun hookWindowAddView() {
        val clazz = Class.forName("android.view.WindowManagerGlobal")
        val method = clazz.getDeclaredMethod(
            "addView", View::class.java,
            WindowManager.LayoutParams::class.java,
            android.view.Display::class.java,
            android.view.Window::class.java,
        )
        hook(method) { chain ->
            val result = chain.proceed()
            runCatching {
                val view = chain.args.getOrNull(0) as? FrameLayout
                if (view != null && view.javaClass.name == ISLAND_ROOT_CLASS) {
                    capturedRootRef = WeakReference(view)
                    Log.i(Prefs.TAG, "three island root captured via addView")
                    schedule("root-captured")
                }
            }.onFailure { Log.w(Prefs.TAG, "three island addView capture failed", it) }
            result
        }
    }

    /**
     * Capture control-centre header rows (the copies of the status
     * bar drawn in the shade) so the privacy hide can optionally
     * apply there too. Classes verified in HyperTweak's
     * LeftContainerHooker CC_ROW_CLASSES against OS4 SystemUI.
     */
    private fun hookControlCentreRows(classLoader: ClassLoader) {
        var hooked = 0
        for (name in CC_ROW_CLASSES) {
            val clazz = runCatching { Class.forName(name, false, classLoader) }
                .getOrNull() ?: continue
            val method = runCatching {
                clazz.getDeclaredMethod("onAttachedToWindow")
            }.getOrNull() ?: continue
            hook(method) { chain ->
                val result = chain.proceed()
                runCatching {
                    val row = chain.thisObject as? View
                    if (row != null) postMain {
                        ccRowRefs.removeAll { it.get() == null || it.get() === row }
                        ccRowRefs.add(WeakReference(row))
                        schedule("cc-row-attached")
                    }
                }.onFailure { Log.w(Prefs.TAG, "privacy cc row capture failed", it) }
                result
            }
            hooked++
        }
        check(hooked > 0) { "no control centre row class resolved" }
    }

    /**
     * Observational touch hold on the island window root. Never
     * modifies the event (1.1.4 coordinate compensation is not
     * repeated: with the window itself moved, local coords are
     * already native). DOWN freezes centering targets at the
     * applied offsets for the gesture; UP/CANCEL releases and
     * re-schedules, so swipe-to-reveal runs on a stationary
     * window and centering resumes smoothly after.
     *
     * 1.3.3 predictive animation rides the same observation:
     * swipe distance + velocity set a small same-direction bounce
     * target for clock/right icons; the event itself is never
     * modified, consumed or re-dispatched.
     */
    private fun hookIslandTouchHold(classLoader: ClassLoader) {
        // 1.3.4: 1.3.3 hooked only
        // DynamicIslandWindowView.getDeclaredMethod(
        // "dispatchTouchEvent"). If that class does not itself
        // override dispatchTouchEvent the lookup throws, the whole
        // feature is HOOK_SKIPPED, and neither touch hold nor the
        // predictive bounce ever sees a MOVE (device: three-island
        // swipe, clock/battery perfectly still). Resolve the
        // nearest declared dispatchTouchEvent up each target's
        // hierarchy instead, and observe three dispatch points:
        // island window root, island content view, and the status
        // bar view (in case the swipe is delivered to the status
        // bar window). When the resolved method lives on a shared
        // superclass (View/ViewGroup), the hook filters by exact
        // class name so no other SystemUI view is observed.
        val targets = listOf(ISLAND_ROOT_CLASS, CONTENT_VIEW_CLASS, STATUS_BAR_CLASS)
        val hookedMethods = HashSet<Method>()
        var hooked = 0
        for (name in targets) {
            val clazz = runCatching { Class.forName(name, false, classLoader) }
                .getOrNull()
            if (clazz == null) {
                Log.w(Prefs.TAG, "predictive touch target missing: $name")
                continue
            }
            var method: Method? = null
            var cursor: Class<*>? = clazz
            while (cursor != null && method == null) {
                method = runCatching {
                    cursor!!.getDeclaredMethod(
                        "dispatchTouchEvent", MotionEvent::class.java,
                    )
                }.getOrNull()
                cursor = cursor.superclass
            }
            if (method == null) {
                Log.w(Prefs.TAG, "predictive touch no dispatch method: $name")
                continue
            }
            Log.i(
                Prefs.TAG,
                "predictive touch observe $name via " +
                    "${method.declaringClass.name}.dispatchTouchEvent",
            )
            if (!hookedMethods.add(method)) continue
            hook(method) { chain ->
                val self = chain.thisObject
                val selfName = self?.javaClass?.name
                if (selfName != null && selfName in TOUCH_OBSERVE_CLASSES) {
                    val event = chain.args.getOrNull(0) as? MotionEvent
                    if (event != null) {
                        runCatching { onIslandTouchObserved(event, selfName) }
                            .onFailure {
                                Log.w(
                                    Prefs.TAG,
                                    "predictive touch observe failed", it,
                                )
                            }
                    }
                }
                chain.proceed()
            }
            hooked++
        }
        check(hooked > 0) { "no predictive touch dispatch point resolved" }
    }

    /**
     * 1.3.5: hook the island touch path from the captured root.
     *
     * Root cause of 1.3.3/1.3.4 never seeing a touch (log
     * 211946: 7252 three-island frames 21:18:48-21:19:51, all
     * touch=false predictive=0/0, zero touch-hold/drive lines,
     * while the video shows three-island swipes switching the
     * side pills): miui.systemui.dynamicisland.* classes live in
     * the dynamic-island PLUGIN classloader, not SystemUI's
     * package classloader, so install-time Class.forName for the
     * island root/content failed and only MiuiPhoneStatusBarView
     * resolved -- and island touches are delivered to the island
     * window, never to the status-bar view. Island geometry is
     * no substitute signal either: the same log shows n=1,
     * dataSize=1 and merged=401-754 constant through the swipes
     * (side pills are Hidden-state projections; only their
     * content changes).
     *
     * The captured root carries the plugin classloader, so hook
     * from it, once per class: the root's own declared
     * dispatchTouchEvent (verified present in the native
     * contract HyperIsland hooks), plus two native swipe signals
     * resolved through the same loader as backups --
     * DynamicIslandTouchInteractor.onTouchEvent(MotionEvent,
     * String) feeding the same observer (event dedupe applies),
     * and SwipeEventCoordinator.handleSwipe(float, float,
     * boolean, ArrayList) driving a direction impulse if touch
     * dispatch somehow still does not reach us. All purely
     * observational; results logged at capture time.
     */
    private fun ensureIslandTouchHooks(root: FrameLayout) {
        val rootClass = root.javaClass
        synchronized(hookedIslandTouchClasses) {
            if (!hookedIslandTouchClasses.add(rootClass)) return
        }
        val loader = rootClass.classLoader
        var dispatchVia = "missing"
        runCatching {
            var method: Method? = null
            var cursor: Class<*>? = rootClass
            while (cursor != null && method == null) {
                method = runCatching {
                    cursor!!.getDeclaredMethod(
                        "dispatchTouchEvent", MotionEvent::class.java,
                    )
                }.getOrNull()
                cursor = cursor.superclass
            }
            val resolved = method ?: error("no dispatchTouchEvent")
            dispatchVia = resolved.declaringClass.name
            hook(resolved) { chain ->
                if (chain.thisObject?.javaClass?.name == ISLAND_ROOT_CLASS) {
                    (chain.args.getOrNull(0) as? MotionEvent)?.let { event ->
                        runCatching { onIslandTouchObserved(event, ISLAND_ROOT_CLASS) }
                            .onFailure {
                                Log.w(Prefs.TAG, "predictive touch observe failed", it)
                            }
                    }
                }
                chain.proceed()
            }
        }.onFailure { Log.w(Prefs.TAG, "predictive root dispatch hook failed", it) }
        var interactorVia = "missing"
        runCatching {
            val clazz = Class.forName(TOUCH_INTERACTOR_CLASS, false, loader)
            val method = clazz.getDeclaredMethod(
                "onTouchEvent", MotionEvent::class.java, String::class.java,
            )
            interactorVia = clazz.name
            hook(method) { chain ->
                (chain.args.getOrNull(0) as? MotionEvent)?.let { event ->
                    runCatching { onIslandTouchObserved(event, TOUCH_INTERACTOR_CLASS) }
                        .onFailure {
                            Log.w(Prefs.TAG, "predictive interactor observe failed", it)
                        }
                }
                chain.proceed()
            }
        }.onFailure { Log.w(Prefs.TAG, "predictive interactor hook failed", it) }
        var swipeVia = "missing"
        runCatching {
            val clazz = Class.forName(SWIPE_COORDINATOR_CLASS, false, loader)
            val method = clazz.getDeclaredMethod(
                "handleSwipe",
                Float::class.javaPrimitiveType, Float::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType, ArrayList::class.java,
            )
            swipeVia = clazz.name
            hook(method) { chain ->
                runCatching {
                    onSwipeSignal(
                        (chain.args.getOrNull(0) as? Float) ?: 0f,
                        (chain.args.getOrNull(1) as? Float) ?: 0f,
                        (chain.args.getOrNull(2) as? Boolean) ?: false,
                    )
                }.onFailure { Log.w(Prefs.TAG, "predictive swipe signal failed", it) }
                chain.proceed()
            }
        }.onFailure { Log.w(Prefs.TAG, "predictive swipe hook failed", it) }
        Log.i(
            Prefs.TAG,
            "predictive island touch hooks root=${rootClass.name} " +
                "dispatchVia=$dispatchVia interactor=$interactorVia swipe=$swipeVia",
        )
    }

    /**
     * Backup predictive signal from the native swipe coordinator.
     * If touch observation is live it already drives the target
     * from the finger; this only adds an impulse when no island
     * touch is active, so the two never fight. The float args'
     * exact units are logged for device verification; direction
     * comes from the first non-trivial float.
     */
    private fun onSwipeSignal(a: Float, b: Float, flag: Boolean) {
        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - predictiveLogMs >= 120L) {
            predictiveLogMs = nowMs
            Log.i(
                Prefs.TAG,
                "predictive swipe signal a=$a b=$b flag=$flag " +
                    "touchActive=$islandTouchActive",
            )
        }
        if (islandTouchActive) return
        if (!Prefs.predictiveAnimation || Prefs.predictiveStrengthDp <= 0) return
        val density = (barRef?.get() ?: clockRef?.get())
            ?.resources?.displayMetrics?.density ?: return
        val drive = when {
            abs(a) >= 1f -> a / (14f * density)
            abs(b) >= 1f -> b / (14f * density)
            a != 0f -> a
            else -> b
        }
        if (drive == 0f) return
        predictiveTargetPx = Prefs.predictiveStrengthDp * density * tanh(drive)
        predictiveImpulseUntilMs = nowMs + 220L
        schedule("predictive-swipe-signal")
        mainHandler.postDelayed({
            if (!islandTouchActive &&
                SystemClock.uptimeMillis() >= predictiveImpulseUntilMs
            ) {
                predictiveTargetPx = 0f
                schedule("predictive-swipe-release")
            }
        }, 240L)
    }

    /**
     * Pure observation of island touches: touch hold (1.3.2) plus
     * predictive bounce target (1.3.3, repaired 1.3.4). Reads
     * coordinates only; never writes the event. The same event
     * object dispatched root -> content is observed once. Status
     * bar touches only engage near the island group, so shade
     * pull-downs elsewhere never bounce the sides.
     */
    private fun onIslandTouchObserved(event: MotionEvent, sourceClass: String) {
        // Dedupe multi-level dispatch of one event object.
        if (event.downTime == lastObservedDownTime &&
            event.eventTime == lastObservedEventTime &&
            event.actionMasked == lastObservedAction
        ) return
        lastObservedDownTime = event.downTime
        lastObservedEventTime = event.eventTime
        lastObservedAction = event.actionMasked
        val fromStatusBar = sourceClass == STATUS_BAR_CLASS
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (fromStatusBar && !touchNearIsland(event)) return
                islandTouchActive = true
                islandTouchDownMs = SystemClock.uptimeMillis()
                predictivePointerId = event.getPointerId(0)
                predictiveDownX = event.rawX
                predictiveLastX = event.rawX
                predictiveLastMs = event.eventTime
                predictiveSwipeVelocity = 0f
                predictiveTargetPx = 0f
                predictiveSource = sourceClass.substringAfterLast('.')
                Log.i(
                    Prefs.TAG,
                    "three island touch hold down x=${event.rawX.toInt()} " +
                        "src=$predictiveSource " +
                        "appliedRoot=${appliedRootOffset.roundToInt()} " +
                        "windowOffset=$appliedWindowOffsetPx " +
                        "predictive=${Prefs.predictiveAnimation}/" +
                        "${Prefs.predictiveStrengthDp}dp " +
                        "dataSize=$lastDataSize marginState=$marginState",
                )
            }
            MotionEvent.ACTION_MOVE -> {
                if (!islandTouchActive) return
                val index = event.findPointerIndex(predictivePointerId)
                if (index < 0) return
                // rawX: one coordinate space across root/content/
                // status-bar dispatch points (local x differs per
                // view and would corrupt distance/velocity).
                val x = event.getRawX(index)
                val dtMs = (event.eventTime - predictiveLastMs).coerceAtLeast(1L)
                val instantVelocity = (x - predictiveLastX) * 1000f / dtMs
                predictiveSwipeVelocity =
                    predictiveSwipeVelocity * 0.5f + instantVelocity * 0.5f
                predictiveLastX = x
                predictiveLastMs = event.eventTime
                val islandPresent = (lastDataSize ?: 0) >= 1 ||
                    marginState != Prefs.MARGIN_STATE_NONE ||
                    privacyIslandPresent || !fromStatusBar
                if (!Prefs.predictiveAnimation ||
                    Prefs.predictiveStrengthDp <= 0 || !islandPresent
                ) {
                    predictiveTargetPx = 0f
                    return
                }
                val density = (barRef?.get() ?: clockRef?.get())
                    ?.resources?.displayMetrics?.density ?: return
                val maxPx = Prefs.predictiveStrengthDp * density
                // 1.3.4 drive repair: 1.3.3 normalised distance by
                // 42dp and velocity by 1800dp/s, so a normal short
                // island swipe (~15-25dp, ~100ms) produced a 2-3dp
                // target that the slow spring (omega~16) only half
                // reached -- invisible on device. Saturate by ~14dp
                // of travel / ~700dp/s so the full strength shows
                // almost immediately, tanh still soft-clamps.
                val drive = (x - predictiveDownX) / (14f * density) +
                    predictiveSwipeVelocity / (700f * density)
                predictiveTargetPx = maxPx * tanh(drive)
                val nowMs = SystemClock.uptimeMillis()
                if (nowMs - predictiveLogMs >= 120L) {
                    predictiveLogMs = nowMs
                    Log.i(
                        Prefs.TAG,
                        "predictive drive src=$predictiveSource " +
                            "dx=${(x - predictiveDownX).roundToInt()} " +
                            "vel=${predictiveSwipeVelocity.roundToInt()} " +
                            "target=${predictiveTargetPx.roundToInt()} " +
                            "offset=${predictiveOffsetPx.roundToInt()} " +
                            "max=${maxPx.roundToInt()}",
                    )
                }
                schedule("predictive-move")
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                predictiveTargetPx = 0f
                predictivePointerId = -1
                if (islandTouchActive) {
                    islandTouchActive = false
                    schedule("island-touch-release")
                }
            }
        }
    }

    /** Status-bar touches engage only on/near the island group. */
    private fun touchNearIsland(event: MotionEvent): Boolean {
        val density = (barRef?.get() ?: clockRef?.get())
            ?.resources?.displayMetrics?.density ?: return false
        val bounds = lastMergedGroup ?: lastRegionRect
        if (bounds != null) {
            val pad = (28f * density).roundToInt()
            return event.rawX >= bounds.left - pad &&
                event.rawX <= bounds.right + pad &&
                event.rawY <= bounds.bottom + pad
        }
        val islandPresent = (lastDataSize ?: 0) >= 1 ||
            marginState != Prefs.MARGIN_STATE_NONE || privacyIslandPresent
        return islandPresent && event.rawY <= 90f * density
    }

    /**
     * Spring-integrate the predictive bounce toward its target
     * (swipe-driven while touching, zero after release). Slightly
     * under-damped for the elastic settle the author described;
     * snaps to exactly zero so no residue ever remains.
     */
    private fun stepPredictive(dtMs: Float): Boolean {
        if (!Prefs.predictiveAnimation) predictiveTargetPx = 0f
        val dt = (dtMs / 1000f).coerceIn(0.001f, 0.064f)
        // Sub-step for stability at low frame rates.
        val steps = max(1, (dt / 0.004f).roundToInt())
        val h = dt / steps
        repeat(steps) {
            val accel = PREDICTIVE_STIFFNESS * (predictiveTargetPx - predictiveOffsetPx) -
                PREDICTIVE_DAMPING * predictiveVelocityPxPerSec
            predictiveVelocityPxPerSec += accel * h
            predictiveOffsetPx += predictiveVelocityPxPerSec * h
        }
        if (predictiveTargetPx == 0f &&
            abs(predictiveOffsetPx) < 0.4f &&
            abs(predictiveVelocityPxPerSec) < 12f
        ) {
            predictiveOffsetPx = 0f
            predictiveVelocityPxPerSec = 0f
        }
        return predictiveOffsetPx != 0f || predictiveVelocityPxPerSec != 0f ||
            predictiveTargetPx != 0f
    }

    private fun resetPredictive() {
        predictiveTargetPx = 0f
        predictiveOffsetPx = 0f
        predictiveVelocityPxPerSec = 0f
        predictiveSwipeVelocity = 0f
        predictivePointerId = -1
    }

    /**
     * Intercept alpha writes at the source. Fast path: one volatile
     * read when the lock is off (the common case). While locked,
     * only the exact tagged HyperTweak container (status bar) and
     * the exact control-centre icon views we hid are rewritten;
     * every other view in SystemUI passes through untouched. Our
     * own fade writes bypass via [privacySelfWrite]; external
     * writes above the current animated value are clamped to it,
     * so the fade-out still plays but a reset to 1 never lands.
     * No visibility hook: alpha 0 already hides regardless of
     * visibility, and forcing INVISIBLE could disturb HyperTweak's
     * hand-over state checks.
     */
    private fun hookPrivacyAlphaLock() {
        val method = View::class.java.getDeclaredMethod(
            "setAlpha", Float::class.javaPrimitiveType,
        )
        hook(method) { chain ->
            if (!privacyLockHide && ccLockedViews.isEmpty()) {
                return@hook chain.proceed()
            }
            if (privacySelfWrite) return@hook chain.proceed()
            val view = chain.thisObject as? View ?: return@hook chain.proceed()
            val requested = (chain.args.getOrNull(0) as? Float)
                ?: return@hook chain.proceed()
            val ceiling = when {
                privacyLockHide && view.tag == LEFT_CONTAINER_TAG ->
                    privacyAnimatedAlpha
                view in ccLockedViews -> 0f
                else -> return@hook chain.proceed()
            }
            if (requested <= ceiling) return@hook chain.proceed()
            if (++privacyInterceptCount == 1) {
                Log.i(
                    Prefs.TAG,
                    "privacy hide alpha reset intercepted " +
                        "requested=$requested ceiling=$ceiling",
                )
            }
            chain.proceed(arrayOf<Any?>(ceiling))
        }
    }

    /** Our own alpha writes bypass the lock above. */
    private fun setPrivacyAlpha(view: View, alpha: Float) {
        privacySelfWrite = true
        try {
            view.alpha = alpha
        } finally {
            privacySelfWrite = false
        }
    }

    private fun onIslandBundle(bundle: Bundle) {
        val action = runCatching { bundle.getString("action_key") }.getOrNull() ?: return
        when (action) {
            "action_back_island_width_changed" -> {
                val region = runCatching {
                    @Suppress("DEPRECATION")
                    bundle.getParcelable<Region>("extra_back_island_region")
                }.getOrNull()
                lastRegionRect = region?.let {
                    val rect = Rect()
                    if (it.getBounds(rect) && !rect.isEmpty) Rect(rect) else null
                }
                lastRegionAtMs = SystemClock.uptimeMillis()
            }
            "action_island_data_changed" -> {
                lastDataSize = runCatching { bundle.getInt("extra_data_size", -1) }
                    .getOrDefault(-1).takeIf { it >= 0 }
                // 1.3.0: island count collapsed -> stale occupancy
                // must not keep pushing the clock (author feedback).
                if ((lastDataSize ?: 0) < 2) lastRegionRect = null
            }
            "action_location_changed_for_heads_up" -> {
                lastBundleExpanded = runCatching {
                    bundle.getBoolean("extra_is_expand", false)
                }.getOrDefault(false)
            }
        }
        if (action in RELEVANT_ACTIONS) {
            schedule("bundle:$action")
            // The island window/pills may materialise slightly after
            // the bundle; retry a couple of times (event-driven, not
            // polling) so a late-created root is still picked up.
            mainHandler.postDelayed({ schedule("bundle-retry:$action") }, 300)
            mainHandler.postDelayed({ schedule("bundle-retry2:$action") }, 900)
        }
    }

    private fun onStatusBar(bar: View) {
        setBar(bar)
        findClock(bar)?.let { setClock(it) }
        findRight(bar)?.let { setRight(it) }
        schedule("bar")
    }

    private val sideLayoutListener = View.OnLayoutChangeListener {
            _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
            schedule("side-layout")
        }
    }

    private fun listenSideLayout(view: View) {
        if (sideListenedViews.add(view)) {
            runCatching { view.addOnLayoutChangeListener(sideLayoutListener) }
        }
    }

    private fun setRight(right: View) {
        val old = rightRef?.get()
        if (old === right) return
        if (old != null && appliedRightOffset != 0f) {
            runCatching { applyRightOffset(old, 0f) }
                .onFailure { Log.w(Prefs.TAG, "three island old right restore failed", it) }
            // New view starts unwritten; keep base+predictive as the
            // virtual applied total so the next frame writes it whole.
            appliedRightOffset = baseRightOffset + predictiveOffsetPx
        }
        rightRef = WeakReference(right)
        listenSideLayout(right)
        if (right is ViewGroup) {
            for (i in 0 until right.childCount) listenSideLayout(right.getChildAt(i))
        }
    }

    private fun findRight(bar: View): View? = findByIdName(bar, "system_icons")

    // ------------------------------------------------------------- geometry

    private val barLayoutListener = View.OnLayoutChangeListener {
            _, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right - left != oldRight - oldLeft) schedule("bar-layout")
    }

    private fun setBar(bar: View) {
        if (barRef?.get() !== bar) {
            barRef = WeakReference(bar)
            runCatching { bar.addOnLayoutChangeListener(barLayoutListener) }
        }
    }

    private fun setClock(clock: View) {
        val old = clockRef?.get()
        if (old === clock) return
        if (old != null && appliedClockOffset != 0f) {
            runCatching { applyClockOffset(old, 0f) }
                .onFailure { Log.w(Prefs.TAG, "three island old clock restore failed", it) }
        }
        clockBaselineInit = false
        appliedClockOffset = 0f
        baseClockOffset = 0f
        clockRef = WeakReference(clock)
        listenSideLayout(clock)
    }

    private fun findClock(bar: View): View? {
        val id = runCatching {
            bar.resources.getIdentifier("clock", "id", "com.android.systemui")
        }.getOrDefault(0)
        return if (id != 0) bar.findViewById<View>(id) else null
    }

    private fun findRoot(): FrameLayout? {
        val current = rootRef?.get()
        capturedRootRef?.get()?.takeIf { it.isAttachedToWindow }?.let { return it }
        val candidates = runCatching {
            @Suppress("UNCHECKED_CAST")
            val views = runCatching {
                val m = WindowInspector::class.java
                    .getDeclaredMethod("getGlobalWindowViews")
                m.isAccessible = true
                m.invoke(null) as? List<View>
            }.getOrNull() ?: WindowInspector.getGlobalWindowViews()
            views.filterIsInstance<FrameLayout>()
                .filter { it.javaClass.name == ISLAND_ROOT_CLASS && it.isAttachedToWindow }
        }.getOrDefault(emptyList())
        if (candidates.isEmpty()) return current?.takeIf { it.isAttachedToWindow }
        if (candidates.size == 1) return candidates[0]
        // Ambiguous roots: prefer the one showing the most compact
        // pills; ties keep the current root to avoid offset churn.
        return candidates.maxWithOrNull(
            compareBy<FrameLayout> { collectSnapshot(it).pills.size }
                .thenBy { if (it === current) 1 else 0 },
        )
    }

    private fun ensureRootListeners(root: FrameLayout) {
        // 1.3.5: root capture is where the plugin classloader
        // becomes available for the predictive touch hooks.
        runCatching { ensureIslandTouchHooks(root) }
            .onFailure { Log.w(Prefs.TAG, "predictive island hooks failed", it) }
        val old = listenedRootRef?.get()
        if (old === root) return
        if (old != null) {
            runCatching {
                old.removeOnLayoutChangeListener(rootLayoutListener)
                old.removeOnAttachStateChangeListener(rootAttachListener)
            }
        }
        root.addOnLayoutChangeListener(rootLayoutListener)
        root.addOnAttachStateChangeListener(rootAttachListener)
        listenedRootRef = WeakReference(root)
    }

    private fun collectSnapshot(root: FrameLayout): Snapshot {
        val density = root.resources.displayMetrics.density
        val pills = mutableListOf<Pill>()
        // Bundle expand flag is diagnostic only: if a collapse bundle
        // were missed it must not gate the feature forever (1.0.10
        // lesson). Expanded state/height of the content view gates.
        var expanded = false
        val visited = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
        val stack = ArrayDeque<Pair<View, Int>>()
        stack.add(root to 0)
        while (stack.isNotEmpty()) {
            val (view, depth) = stack.removeLast()
            if (!visited.add(view)) continue
            if (isContentView(view)) {
                val pill = readPill(view, density)
                if (pill != null && !isHiddenState(pill.state)) {
                    if (pill.rect.height() > EXPANDED_MIN_HEIGHT_DP * density ||
                        isExpandedState(pill.state)
                    ) {
                        expanded = true
                    } else if (isCompact(pill.rect, density) && alphaChain(view, root) > 0.05f) {
                        pills.add(pill)
                    }
                }
            }
            if (view is ViewGroup && depth < MAX_DEPTH) {
                for (i in view.childCount - 1 downTo 0) {
                    stack.add(view.getChildAt(i) to depth + 1)
                }
            }
        }
        // 1.3.1: drop geometric outliers. During swipe/delete the
        // transitioning pill's actual rect can balloon far beyond
        // the SystemUI occupancy Region (log 19:21:32.479: merged
        // 152-1003 vs region 369-875), which swung targetRoot from
        // -44 to +77 and back within 100ms. A counted pill extending
        // well past the Region on either side is transition debris,
        // not group geometry; the Region merge in computeTargets()
        // still covers the real left edge.
        val region = lastRegionRect
        val sane = if (region != null && (lastDataSize ?: 0) >= 2) {
            val tolerance = OUTLIER_TOLERANCE_DP * density
            pills.filter { pill ->
                val nativeLeft = pill.rect.left - appliedRootOffset
                val nativeRight = pill.rect.right - appliedRootOffset
                nativeLeft >= region.left - tolerance &&
                    nativeRight <= region.right + tolerance
            }.ifEmpty { pills }
        } else {
            pills
        }
        val deduped = dedupe(sane, density).sortedBy { it.rect.left }
        val group = if (deduped.isEmpty()) null else Rect(
            deduped.minOf { it.rect.left },
            deduped.minOf { it.rect.top },
            deduped.maxOf { it.rect.right },
            deduped.maxOf { it.rect.bottom },
        )
        val signature = buildString {
            append("n=").append(deduped.size)
            append(" exp=").append(expanded)
            for (pill in deduped) {
                append(" [").append(pill.key ?: "?").append('/').append(pill.state)
                append(' ').append(pill.rect.left / 4).append(',')
                append(pill.rect.top / 4).append('-')
                append(pill.rect.right / 4).append(',')
                append(pill.rect.bottom / 4).append(']')
            }
        }
        return Snapshot(deduped, group, expanded, signature)
    }

    private fun isContentView(view: View): Boolean {
        val name = view.javaClass.name
        // Include Fake-named variants: HyperIsland's third pill may be
        // a fake content view; geometric overlap dedupe below removes
        // any double-count of the same pill.
        return name == CONTENT_VIEW_CLASS ||
            name.endsWith(".DynamicIslandContentView") ||
            name.endsWith("DynamicIslandContentView")
    }

    private fun isHiddenState(state: String): Boolean {
        val simple = state.substringAfterLast('$').substringAfterLast('.')
        // 1.3.1: Deleted is a swipe-away transition state, not a
        // resident pill. Counting it (log 19:21:32.479 n=3 with
        // [Deleted, SmallIsland, BigIsland], merged 152-1003) made
        // the group bounds balloon for ~50ms, targetRoot swung
        // -44 -> +77 -> -44 and the clock target jumped to -23,
        // visually yanking the three-island group and overlapping
        // the clock. Same for the other removal states.
        return simple == "Hidden" || simple == "None" || simple == "Idle" ||
            simple == "Deleted" || simple == "Deleting" ||
            simple == "Removed" || simple == "Dismissed"
    }

    private fun isExpandedState(state: String): Boolean {
        val simple = state.substringAfterLast('$').substringAfterLast('.')
        return simple == "Expanded" || simple == "AppExpanded" ||
            simple == "SubAppExpanded"
    }

    private fun isCompact(rect: Rect, density: Float): Boolean =
        rect.width() >= MIN_PILL_WIDTH_DP * density &&
            rect.height() >= MIN_PILL_HEIGHT_DP * density &&
            rect.height() <= EXPANDED_MIN_HEIGHT_DP * density &&
            rect.top <= MAX_PILL_TOP_DP * density &&
            rect.bottom <= MAX_PILL_BOTTOM_DP * density

    private fun dedupe(pills: List<Pill>, density: Float): List<Pill> {
        // Geometric dedupe only. Key-based dedupe was removed in
        // 1.1.1: the third pill may reuse a native island key, which
        // collapsed the count below the trigger threshold.
        val result = mutableListOf<Pill>()
        for (pill in pills) {
            val duplicate = result.indexOfFirst {
                abs(it.rect.centerX() - pill.rect.centerX()) < 8f * density &&
                    abs(it.rect.centerY() - pill.rect.centerY()) < 8f * density
            }
            if (duplicate < 0) {
                result.add(pill)
            } else if (area(pill.rect) > area(result[duplicate].rect)) {
                result[duplicate] = pill
            }
        }
        return result
    }

    private fun area(rect: Rect): Long = rect.width().toLong() * rect.height().toLong()

    private fun alphaChain(view: View, root: View): Float {
        var alpha = 1f
        var current: View? = view
        while (current != null) {
            if (current.visibility != View.VISIBLE) return 0f
            alpha *= current.alpha
            if (current === root) break
            current = current.parent as? View
        }
        return alpha
    }

    private fun readPill(content: View, density: Float): Pill? {
        if (!content.isShown) return null
        val methods = methodsCache.getOrPut(content.javaClass) {
            ContentMethods(
                getState = runCatching { content.javaClass.getMethod("getState") }.getOrNull(),
                getBackgroundView = runCatching {
                    content.javaClass.getMethod("getBackgroundView")
                }.getOrNull(),
                getCurrentIslandData = runCatching {
                    content.javaClass.getMethod("getCurrentIslandData")
                }.getOrNull(),
            )
        }
        val state = runCatching {
            methods.getState?.invoke(content)?.javaClass?.name
        }.getOrNull() ?: "?"
        val key = runCatching {
            val data = methods.getCurrentIslandData?.invoke(content) ?: return@runCatching null
            val getKey = dataKeyMethods.getOrPut(data.javaClass) {
                runCatching { data.javaClass.getMethod("getKey") }.getOrNull()
            }
            getKey?.invoke(data) as? String
        }.getOrNull()
        val background = runCatching {
            methods.getBackgroundView?.invoke(content) as? View
        }.getOrNull()
        if (background != null && background.alpha <= 0.05f) return null
        val bounds = bestBounds(background ?: content, density) ?: return null
        return Pill(bounds, key, state)
    }

    /**
     * Screen bounds for a pill. The background view's global visible
     * rect spans the whole island window (device log 2026-12-15:
     * every pill read 0,0-fullWidth, so overlap dedupe collapsed the
     * count to n=1 and the feature never triggered). The plugin's
     * actual-rect getters carry the real pill geometry and are
     * therefore primary; visible/located rects are only accepted
     * when they are clearly not window-sized.
     */
    private fun bestBounds(view: View, density: Float): Rect? {
        if (!view.isShown || view.width <= 0 || view.height <= 0) return null
        val displayWidth = view.resources.displayMetrics.widthPixels
        val actual = actualRectCandidates(view)
            .filter {
                it.width() >= MIN_PILL_WIDTH_DP * density &&
                    it.width() <= displayWidth * 0.92f &&
                    it.height() >= MIN_PILL_HEIGHT_DP * density &&
                    it.height() <= EXPANDED_MIN_HEIGHT_DP * density &&
                    it.top <= MAX_PILL_TOP_DP * density &&
                    it.bottom <= MAX_PILL_BOTTOM_DP * density &&
                    it.left >= -displayWidth * 0.1f &&
                    it.right <= displayWidth * 1.1f
            }
            .minByOrNull { area(it) }
        if (actual != null) return actual
        val visible = Rect()
        val hasVisible = view.getGlobalVisibleRect(visible) &&
            visible.width() > 0 && visible.height() > 0
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val located = Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
        val primary = when {
            hasVisible && visible.height() >= MIN_PILL_HEIGHT_DP * density -> visible
            located.height() >= MIN_PILL_HEIGHT_DP * density -> located
            hasVisible -> visible
            else -> located
        }
        // Reject window-sized rects: they are the background container,
        // not a pill, and counting them collapses detection.
        if (primary.width() > displayWidth * 0.92f) return null
        return Rect(primary)
    }

    private fun actualRectCandidates(view: View): List<Rect> {
        val clazz = view.javaClass
        fun call(name: String): Int? = runCatching {
            (clazz.getMethod(name).invoke(view) as? Number)?.toInt()
        }.getOrNull()
        val left = call("getActualLeft") ?: return emptyList()
        val top = call("getActualTop") ?: return emptyList()
        val width = call("getActualWidth") ?: return emptyList()
        val height = call("getActualHeight") ?: return emptyList()
        val localCandidates = listOf(
            RectF(left.toFloat(), top.toFloat(), (left + width).toFloat(), (top + height).toFloat()),
            RectF(left.toFloat(), top.toFloat(), width.toFloat(), height.toFloat()),
        )
        val matrix = Matrix()
        runCatching { view.transformMatrixToGlobal(matrix) }
        val result = mutableListOf<Rect>()
        for (candidate in localCandidates) {
            val mapped = RectF(candidate)
            matrix.mapRect(mapped)
            result.add(Rect(
                mapped.left.roundToInt(), mapped.top.roundToInt(),
                mapped.right.roundToInt(), mapped.bottom.roundToInt(),
            ))
            result.add(Rect(
                candidate.left.roundToInt(), candidate.top.roundToInt(),
                candidate.right.roundToInt(), candidate.bottom.roundToInt(),
            ))
        }
        return result
    }

    // ------------------------------------------------------------ animation

    private fun postMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun schedule(reason: String) {
        postMain {
            lastEventMs = SystemClock.uptimeMillis()
            if (!framePosted) {
                framePosted = true
                Choreographer.getInstance().postFrameCallback(frameCallback)
            }
        }
    }

    private fun onFrame(frameTimeNanos: Long) {
        if (disabled) {
            if (SystemClock.uptimeMillis() < disabledUntilMs) {
                restoreImmediate()
                return
            }
            disabled = false
            Log.i(Prefs.TAG, "three island re-armed after cooldown")
        }
        val root = findRoot()
        val oldRoot = rootRef?.get()
        if (root != null && oldRoot != null && root !== oldRoot &&
            appliedRootOffset != 0f
        ) {
            runCatching { applyRootOffset(oldRoot, 0f) }
                .onFailure { Log.w(Prefs.TAG, "three island old root restore failed", it) }
            appliedRootOffset = 0f
            lastRegionRect = null
            lastMergedGroup = null
        }
        if (root != null) {
            rootRef = WeakReference(root)
            ensureRootListeners(root)
        }
        val snapshot = root?.let { collectSnapshot(it) }
        runCatching { updatePrivacyHide(snapshot) }
            .onFailure { Log.w(Prefs.TAG, "privacy hide update failed", it) }
        val targets = computeTargets(root, snapshot)
        val targetRoot = targets.root
        val targetClock = targets.clock
        val targetRight = targets.right

        val dtMs = if (lastFrameNs == 0L) 16f
            else ((frameTimeNanos - lastFrameNs) / 1_000_000f).coerceIn(1f, 64f)
        lastFrameNs = frameTimeNanos
        val alpha = if (AnimationUtils.currentAnimationTimeMillis() >= 0 &&
            !android.animation.ValueAnimator.areAnimatorsEnabled()
        ) {
            1f
        } else {
            (1f - exp(-dtMs / TIME_CONSTANT_MS)).coerceIn(0.08f, 1f)
        }
        var newRoot = appliedRootOffset + (targetRoot - appliedRootOffset) * alpha
        // Base layout offsets smooth toward targets exactly as
        // before; the predictive bounce is a separate spring
        // component added only to the written totals.
        var newBaseClock = baseClockOffset + (targetClock - baseClockOffset) * alpha
        var newBaseRight = baseRightOffset + (targetRight - baseRightOffset) * alpha
        if (abs(targetRoot - newRoot) < 0.5f) newRoot = targetRoot
        if (abs(targetClock - newBaseClock) < 0.5f) newBaseClock = targetClock
        if (abs(targetRight - newBaseRight) < 0.5f) newBaseRight = targetRight
        baseClockOffset = newBaseClock
        baseRightOffset = newBaseRight
        val predictiveActive = stepPredictive(dtMs)
        val newClock = newBaseClock + predictiveOffsetPx
        val newRight = newBaseRight + predictiveOffsetPx

        if (root != null) applyRootOffset(root, newRoot) else appliedRootOffset = 0f
        clockRef?.get()?.let { applyClockOffset(it, newClock) }
            ?: run { appliedClockOffset = 0f; baseClockOffset = 0f }
        rightRef?.get()?.let { applyRightOffset(it, newRight) }
            ?: run { appliedRightOffset = 0f; baseRightOffset = 0f }

        val signature = (snapshot?.signature ?: "no-root") +
            " targetRoot=${targetRoot.roundToInt()} targetClock=${targetClock.roundToInt()}" +
            " targetRight=${targetRight.roundToInt()}"
        if (signature != lastLoggedSignature) {
            lastLoggedSignature = signature
            Log.i(
                Prefs.TAG,
                "three island $signature root=${root != null} " +
                    "bar=${barRef?.get() != null} clock=${clockRef?.get() != null} " +
                    "appliedRoot=${appliedRootOffset.roundToInt()} " +
                    "appliedClock=${appliedClockOffset.roundToInt()} " +
                    "appliedRight=${appliedRightOffset.roundToInt()} " +
                    "returnProgress=$returnProgress region=$lastRegionRect " +
                    "regionLeft=${lastRegionRect?.left} merged=$lastMergedGroup " +
                    "mergedLeft=${lastMergedGroup?.left} " +
                    "mergedRight=${lastMergedGroup?.right} " +
                    "dataSize=$lastDataSize windowOffset=$appliedWindowOffsetPx " +
                    "touch=$islandTouchActive " +
                    "predictive=${predictiveOffsetPx.roundToInt()}/" +
                    "${predictiveTargetPx.roundToInt()}",
            )
        }
        val settled = appliedRootOffset == targetRoot &&
            baseClockOffset == targetClock && baseRightOffset == targetRight &&
            !predictiveActive
        if (settled && signature == lastSignature) stableFrames++ else stableFrames = 0
        lastSignature = signature
        val sinceEvent = SystemClock.uptimeMillis() - lastEventMs
        if (predictiveActive ||
            (stableFrames < STABLE_FRAMES && sinceEvent < MAX_LOOP_MS)
        ) {
            framePosted = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        } else if (!settled) {
            // Long-running island animation: land exactly on target
            // rather than running frames indefinitely.
            if (root != null) applyRootOffset(root, targetRoot)
            baseClockOffset = targetClock
            baseRightOffset = targetRight
            clockRef?.get()?.let { applyClockOffset(it, targetClock + predictiveOffsetPx) }
            rightRef?.get()?.let { applyRightOffset(it, targetRight + predictiveOffsetPx) }
        }
    }

    /** Resident custom-margin baseline targets for a margin state. */
    private fun baselineTargets(state: Int): Targets {
        val bar = barRef?.get()
        val density = (bar ?: clockRef?.get() ?: rightRef?.get())
            ?.resources?.displayMetrics?.density ?: return Targets(0f, 0f, 0f)
        val rtl = bar?.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val marginLeft = Prefs.marginLeftFor(state)
        val marginRight = Prefs.marginRightFor(state)
        return if (!rtl) {
            Targets(0f, marginLeft * density, -marginRight * density)
        } else {
            Targets(0f, -marginRight * density, marginLeft * density)
        }
    }

    /**
     * Debounced island-count state for margin selection. The first
     * observed state adopts immediately; later changes must persist
     * MARGIN_STATE_DEBOUNCE_MS, with a delayed re-schedule so the
     * adoption still happens after the frame loop settles. The
     * 110ms smoothing then animates both sides to the new margins.
     */
    private fun debouncedMarginState(rawState: Int): Int {
        if (!marginStateInit) {
            marginStateInit = true
            marginState = rawState
            return marginState
        }
        if (rawState == marginState) {
            pendingMarginState = -1
            return marginState
        }
        val now = SystemClock.uptimeMillis()
        if (pendingMarginState != rawState) {
            pendingMarginState = rawState
            pendingMarginSinceMs = now
            mainHandler.postDelayed(
                { schedule("margin-state") },
                MARGIN_STATE_DEBOUNCE_MS + 20L,
            )
        } else if (now - pendingMarginSinceMs >= MARGIN_STATE_DEBOUNCE_MS) {
            marginState = rawState
            pendingMarginState = -1
            Log.i(Prefs.TAG, "three island margin state=$marginState")
        }
        return marginState
    }

    /**
     * 1.3.1 geometry hold (see heldMultiTargets): while the bundle
     * signals still report a multi-island group (dataSize>=2 with a
     * Region), a counted-pill flicker below two must not drop the
     * targets to baseline for a few frames. The hold is short
     * (400ms, refreshed only by real multi-island frames) and a
     * real collapse (dataSize<2 / Region cleared / switches off /
     * expanded) releases it at once, so收岛 still animates home
     * without lag.
     */
    private fun computeTargets(root: FrameLayout?, snapshot: Snapshot?): Targets {
        // 1.3.2 touch hold: freeze at applied offsets during an
        // island gesture (10s timeout guards a lost UP).
        if (islandTouchActive &&
            SystemClock.uptimeMillis() - islandTouchDownMs < 10_000L
        ) {
            // Freeze BASE offsets; predictive bounce rides on top.
            return Targets(appliedRootOffset, baseClockOffset, baseRightOffset)
        }
        islandTouchActive = false
        val targets = computeTargetsInternal(root, snapshot)
        val switchesOn = Prefs.threeIslandCenter || Prefs.islandSideCenter
        val multiNow = switchesOn && snapshot != null && !snapshot.expanded &&
            (snapshot.pills.size >= 2 ||
                ((lastDataSize ?: 0) >= 2 && lastRegionRect != null &&
                    snapshot.pills.isNotEmpty()))
        val now = SystemClock.uptimeMillis()
        if (multiNow) {
            heldMultiTargets = targets
            heldMultiAtMs = now
            return targets
        }
        val held = heldMultiTargets
        val flicker = switchesOn && snapshot != null && !snapshot.expanded &&
            snapshot.pills.size < 2 &&
            (lastDataSize ?: 0) >= 2 && lastRegionRect != null &&
            held != null && now - heldMultiAtMs < GEOMETRY_HOLD_MS
        if (flicker) {
            mainHandler.postDelayed(
                { schedule("geometry-hold-release") },
                GEOMETRY_HOLD_MS + 20L,
            )
            return held
        }
        if ((lastDataSize ?: 0) < 2 || snapshot?.expanded == true || !switchesOn) {
            heldMultiTargets = null
        }
        return targets
    }

    private fun computeTargetsInternal(root: FrameLayout?, snapshot: Snapshot?): Targets {
        // 1.2.3: margins follow the island count. Expanded island or
        // both switches off rest at the no-island margins.
        val rawState = when {
            root == null || snapshot == null -> Prefs.MARGIN_STATE_NONE
            !Prefs.threeIslandCenter && !Prefs.islandSideCenter ->
                Prefs.MARGIN_STATE_NONE
            snapshot.pills.size >= 2 -> Prefs.MARGIN_STATE_MULTI
            snapshot.pills.size == 1 -> Prefs.MARGIN_STATE_SINGLE
            (lastDataSize ?: 0) >= 2 && lastRegionRect != null ->
                Prefs.MARGIN_STATE_MULTI
            else -> Prefs.MARGIN_STATE_NONE
        }
        val state = debouncedMarginState(rawState)
        val marginLeftDp = Prefs.marginLeftFor(state)
        val marginRightDp = Prefs.marginRightFor(state)
        val zero = baselineTargets(state)
        if (root == null || snapshot == null) return zero
        if (!Prefs.threeIslandCenter && !Prefs.islandSideCenter) return zero
        // 1.3.0 (HyperIsland author feedback): expanded island no
        // longer resets everything when a compact pill (e.g. the
        // projected left small island) is still present -- the
        // clock keeps avoiding it below. No compact pill at all
        // still rests at the baseline.
        if (snapshot.expanded && snapshot.pills.isEmpty()) return zero
        // Primary: counted visible pills. Fallback: SystemUI bundle
        // signals (extra_data_size = island data count,
        // extra_back_island_region = island group region; device log
        // showed dataSize=2/3 with region Rect(295,31-948,131) while
        // pill counting was broken). Region is used only when pill
        // counting finds fewer than two.
        var usedFallbackRegion = false
        val groupMeasured = if (snapshot.pills.isNotEmpty()) {
            // Counted compact pills (single island included: side
            // centering / expanded avoidance still apply around
            // them). Region merging happens below, always.
            snapshot.group ?: return zero
        } else {
            val region = lastRegionRect ?: return zero
            if ((lastDataSize ?: 0) < 2) return zero
            usedFallbackRegion = true
            Rect(region).apply { offset(appliedRootOffset.roundToInt(), 0) }
        }
        val groupDensity = root.resources.displayMetrics.density
        // 1.3.0: merge the SystemUI occupancy Region into the
        // counted-pill bounds ALWAYS (not only as a <2 fallback).
        // HyperIsland's left island is projected from its queue:
        // visible on screen while its native state may still read
        // Hidden, so collectSnapshot() filters it out and n=2
        // (big + right small) missed the left edge entirely; the
        // Region already covers it. Coordinates: counted pills are
        // screen bounds including our root offset, subtracted
        // below; the Region is published in native screen coords
        // (the old fallback path offset it by appliedRootOffset
        // and subtracted it again, i.e. used it as-is), so both
        // merge in native coordinates here.
        val groupNative = Rect(groupMeasured).apply {
            offset(-appliedRootOffset.roundToInt(), 0)
        }
        var regionMerged = false
        val region = lastRegionRect
        if (!usedFallbackRegion && region != null &&
            ((lastDataSize ?: 0) >= 2 || snapshot.pills.size >= 2)
        ) {
            val displayWidth = root.resources.displayMetrics.widthPixels
            val plausible = region.width() >= MIN_PILL_WIDTH_DP * groupDensity &&
                region.width() <= displayWidth * 0.92f &&
                region.top <= MAX_PILL_TOP_DP * groupDensity &&
                region.bottom <= (MAX_PILL_BOTTOM_DP + 40f) * groupDensity &&
                region.left >= -displayWidth * 0.1f &&
                region.right <= displayWidth * 1.1f &&
                // Must overlap or sit near the counted group; a far
                // away region is stale occupancy from another window.
                region.right >= groupNative.left - 160f * groupDensity &&
                region.left <= groupNative.right + 160f * groupDensity
            if (plausible) {
                val before = Rect(groupNative)
                groupNative.union(region)
                regionMerged = groupNative != before
            }
        }
        lastMergedGroup = Rect(groupNative)
        val multiIsland = snapshot.pills.size >= 2 || usedFallbackRegion ||
            regionMerged
        val expandedAvoid = snapshot.expanded && snapshot.pills.isNotEmpty()
        val islandCentering = Prefs.threeIslandCenter && multiIsland &&
            !snapshot.expanded &&
            groupNative.width() >= MIN_GROUP_WIDTH_DP * groupDensity
        if (!islandCentering && !Prefs.islandSideCenter && !expandedAvoid) {
            return zero
        }
        val bar = barRef?.get() ?: return zero
        val clock = clockRef?.get() ?: return zero
        if (!bar.isAttachedToWindow || bar.width <= 0 || clock.width <= 0) return zero
        // Right container may appear after the bar; keep discovering.
        if (rightRef?.get() == null) findRight(bar)?.let { setRight(it) }

        val density = bar.resources.displayMetrics.density
        // Native (unshifted) merged group bounds (see above).
        val group = groupNative
        val barLoc = IntArray(2).also { bar.getLocationOnScreen(it) }
        val barLeft = barLoc[0].toFloat()
        val barRight = barLeft + bar.width
        val barCenter = (barLeft + barRight) / 2f
        val clockLoc = IntArray(2).also { clock.getLocationOnScreen(it) }
        val clockLeft0 = clockLoc[0] - appliedClockOffset
        val clockRight0 = clockLeft0 + clock.width
        val rtl = bar.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val progress = returnProgress.coerceIn(0f, 1f)
        val entry = entryRef?.get()?.takeIf { progress > 0.01f && it.isAttachedToWindow }
        val entryLoc = entry?.let { IntArray(2).also { loc -> it.getLocationOnScreen(loc) } }
        // 1.2.0: clearance uses the visual entry bounds, not the
        // enlarged touch slot, so the bigger hit area cannot push
        // the centred island group.
        val entryVisualLeft = if (entry != null && entryLoc != null) {
            entryLoc[0] + ((entry as? ReturnSlotView)?.visualLeftOffsetPx ?: 0)
        } else {
            null
        }
        val entryVisualRight = if (entry != null && entryVisualLeft != null) {
            entryVisualLeft +
                ((entry as? ReturnSlotView)?.visualWidthPx ?: entry.width)
        } else {
            null
        }

        val gap = ISLAND_CLOCK_GAP_DP * density
        val entryGap = ENTRY_ISLAND_GAP_DP * density
        // Island group centering first (double/triple only); side
        // centering then uses the final group edges. With island
        // centering off, sides centre around the native group.
        var desiredRoot = if (islandCentering) barCenter - group.centerX() else 0f
        if (islandCentering && !rtl) {
            val clockMinLeft = barLeft + CLOCK_MIN_MARGIN_DP * density
            var minFinalLeft = barLeft + 2f * density
            minFinalLeft = max(
                minFinalLeft,
                // 1.2.4: cap the margin term at the old 32dp max so a
                // large clock margin cannot push the island group;
                // the clock itself is clamped to the island edge below.
                clockMinLeft + clock.width + gap +
                    min(marginLeftDp, Prefs.MAX_SIDE_MARGIN_DP) * density,
            )
            if (entryVisualRight != null) {
                minFinalLeft = max(minFinalLeft, entryVisualRight + entryGap)
            }
            if (group.left + desiredRoot < minFinalLeft) {
                desiredRoot = minFinalLeft - group.left
            }
            val rightLimit = rightIconLimit(bar, barCenter) ?: (barRight - 24f * density)
            val maxFinalRight = rightLimit - entryGap
            if (group.right + desiredRoot > maxFinalRight &&
                group.width() <= maxFinalRight - minFinalLeft
            ) {
                desiredRoot = maxFinalRight - group.right
            }
        } else if ((islandCentering || expandedAvoid) && rtl) {
            val clockMaxRight = barRight - CLOCK_MIN_MARGIN_DP * density
            var maxFinalRight = barRight - 2f * density
            maxFinalRight = min(
                maxFinalRight,
                clockMaxRight - clock.width - gap -
                    marginRightDp * density,
            )
            if (entryVisualLeft != null) {
                maxFinalRight = min(maxFinalRight, entryVisualLeft - entryGap)
            }
            if (group.right + desiredRoot > maxFinalRight) {
                desiredRoot = maxFinalRight - group.right
            }
            val leftLimit = leftIconLimit(bar, barCenter) ?: (barLeft + 24f * density)
            val minFinalLeft = leftLimit + entryGap
            if (group.left + desiredRoot < minFinalLeft &&
                group.width() <= maxFinalRight - minFinalLeft
            ) {
                desiredRoot = minFinalLeft - group.left
            }
        }
        // Anti-divergence guard (1.1.3 lesson): a centering offset
        // beyond a fifth of the display width means measured
        // bounds stopped including the window shift; clamp rather
        // than walk the island off screen frame by frame.
        val maxRootOffset = bar.width * 0.2f
        desiredRoot = desiredRoot.coerceIn(-maxRootOffset, maxRootOffset)
        val finalLeft = group.left + desiredRoot
        val finalRight = group.right + desiredRoot
        // 1.3.2: clock/right avoidance uses the worst-case actual
        // edge during the root-offset animation, not only the
        // final edge. While appliedRootOffset is still travelling
        // to desiredRoot the drawn island can sit further left /
        // right than finalLeft/finalRight and cover the clock
        // (1.3.1 video: island left-expands over 19:31).
        val actualLeft = group.left + appliedRootOffset
        val actualRight = group.right + appliedRootOffset
        val avoidLeft = min(finalLeft, actualLeft)
        val avoidRight = max(finalRight, actualRight)

        // Clock: one translationX component. Side centering replaces
        // the older squeeze; never stack the two.
        val clockShift: Float
        if (Prefs.islandSideCenter) {
            clockShift = if (!rtl) {
                // 1.2.2 side margin: pull in from the pure midpoint
                // toward the island by the user's left margin.
                val desiredCenter = (barLeft + avoidLeft) / 2f +
                    marginLeftDp * density
                var shift = desiredCenter - (clockLeft0 + clockRight0) / 2f
                shift = min(shift, avoidLeft - gap - clockRight0)
                shift = max(shift, barLeft + CLOCK_MIN_MARGIN_DP * density - clockLeft0)
                shift
            } else {
                val desiredCenter = (avoidRight + barRight) / 2f -
                    marginRightDp * density
                var shift = desiredCenter - (clockLeft0 + clockRight0) / 2f
                shift = max(shift, avoidRight + gap - clockLeft0)
                shift = min(shift, barRight - CLOCK_MIN_MARGIN_DP * density - clockRight0)
                shift
            }
        } else if ((islandCentering || expandedAvoid) && !rtl) {
            // Squeeze composes on the resident left-margin baseline.
            val base = marginLeftDp * density
            val clockMinLeft = barLeft + CLOCK_MIN_MARGIN_DP * density
            var shift = base + min(0f, avoidLeft - gap - (clockRight0 + base))
            shift -= RETURN_EXTRA_SQUEEZE_DP * density * progress
            shift = max(shift, clockMinLeft - clockLeft0)
            clockShift = shift
        } else if (islandCentering && rtl) {
            val base = -marginRightDp * density
            val clockMaxRight = barRight - CLOCK_MIN_MARGIN_DP * density
            var shift = base + max(0f, avoidRight + gap - (clockLeft0 + base))
            shift += RETURN_EXTRA_SQUEEZE_DP * density * progress
            shift = min(shift, clockMaxRight - clockRight0)
            clockShift = shift
        } else {
            clockShift = zero.clock
        }

        // Right-side icons: centre the visible system_icons content
        // in the gap on the island's end side.
        var rightShift = zero.right
        if (Prefs.islandSideCenter && !snapshot.expanded) {
            val bounds = rightContentBounds(bar)
            if (bounds != null) {
                rightShift = if (!rtl) {
                    val desiredCenter = (avoidRight + barRight) / 2f -
                        marginRightDp * density
                    var shift = desiredCenter - (bounds.left + bounds.right) / 2f
                    shift = max(shift, avoidRight + gap - bounds.left)
                    shift = min(
                        shift,
                        barRight - CLOCK_MIN_MARGIN_DP * density - bounds.right,
                    )
                    shift
                } else {
                    val desiredCenter = (barLeft + avoidLeft) / 2f +
                        marginLeftDp * density
                    var shift = desiredCenter - (bounds.left + bounds.right) / 2f
                    shift = min(shift, avoidLeft - gap - bounds.right)
                    shift = max(
                        shift,
                        barLeft + CLOCK_MIN_MARGIN_DP * density - bounds.left,
                    )
                    shift
                }
            }
        }
        return Targets(desiredRoot, clockShift, rightShift)
    }

    /**
     * Native (unshifted) bounds of the visible right-side content:
     * union of the system_icons container's visible direct children
     * (status icon container, privacy view, battery), minus our
     * applied component. Match-parent placeholders are excluded so
     * they cannot fake a full-width content group.
     */
    private fun rightContentBounds(bar: View): RectF? {
        val container = rightRef?.get() as? ViewGroup ?: return null
        if (!container.isAttachedToWindow) return null
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        // 1.2.2: measure visible leaf views, not direct containers.
        // Container slots (empty icon placeholders, privacy area)
        // skewed the centre so the visible signal/5G/battery group
        // stayed glued to the edge on single island.
        fun visit(view: View, depth: Int) {
            listenSideLayout(view)
            if (!view.isShown || view.width <= 0 || view.alpha <= 0.01f) return
            if (view is ViewGroup && depth < 4 && view.childCount > 0) {
                for (i in 0 until view.childCount) visit(view.getChildAt(i), depth + 1)
                return
            }
            if (view.width > bar.width * 0.6f) return
            if (view is android.widget.ImageView && view.drawable == null) return
            if (view is android.widget.TextView && view.text.isNullOrEmpty()) return
            val loc = IntArray(2).also { view.getLocationOnScreen(it) }
            left = min(left, loc[0] - appliedRightOffset)
            right = max(right, loc[0] + view.width - appliedRightOffset)
        }
        for (i in 0 until container.childCount) visit(container.getChildAt(i), 0)
        if (left == Float.MAX_VALUE || right <= left) return null
        return RectF(left, 0f, right, 0f)
    }

    private fun rightIconLimit(bar: View, barCenter: Float): Float? {
        var limit: Float? = null
        for (name in listOf("battery", "mobile_signal_container")) {
            val view = findByIdName(bar, name) ?: continue
            if (!view.isShown || view.width <= 0) continue
            val loc = IntArray(2).also { view.getLocationOnScreen(it) }
            val nativeLeft = loc[0] - appliedRightOffset +
                baselineTargets(marginState).right
            if (nativeLeft > barCenter) {
                limit = limit?.let { min(it, nativeLeft) } ?: nativeLeft
            }
        }
        return limit
    }

    private fun leftIconLimit(bar: View, barCenter: Float): Float? {
        var limit: Float? = null
        for (name in listOf("battery", "mobile_signal_container")) {
            val view = findByIdName(bar, name) ?: continue
            if (!view.isShown || view.width <= 0) continue
            val loc = IntArray(2).also { view.getLocationOnScreen(it) }
            val right = loc[0] + view.width - appliedRightOffset +
                baselineTargets(marginState).right
            if (right < barCenter) {
                limit = limit?.let { max(it, right) } ?: right
            }
        }
        return limit
    }

    private fun findByIdName(bar: View, name: String): View? {
        val id = runCatching {
            bar.resources.getIdentifier(name, "id", "com.android.systemui")
        }.getOrDefault(0)
        return if (id != 0) bar.findViewById<View>(id) else null
    }

    // -------------------------------------------------------------- applying

    private fun applyRootOffset(root: FrameLayout, offset: Float) {
        if (!root.isAttachedToWindow) {
            appliedRootOffset = 0f
            appliedWindowOffsetPx = 0
            return
        }
        // 1.3.2: move the island window itself so drawing, input
        // region and local touch coords stay in sync (see field
        // comment). Explicit display width + START gravity makes
        // LayoutParams.x effective on the full-width island
        // window; only our x component is written, the plugin's
        // baseline x/gravity/width are captured and restored
        // exactly at offset 0. Integer-quantised: updateViewLayout
        // only when the pixel offset or a drifted param changes.
        val lp = root.layoutParams as? WindowManager.LayoutParams
        if (lp == null || windowMoveFailed) {
            applyRootTranslation(root, offset)
            return
        }
        if (rootBaselineFor?.get() !== root) {
            rootBaselineFor = WeakReference(root)
            rootBaselineX = lp.x
            rootBaselineGravity = lp.gravity
            rootBaselineWidth = lp.width
            appliedWindowOffsetPx = 0
            windowMoveLogged = false
        }
        val baseX = rootBaselineX ?: lp.x
        val baseGravity = rootBaselineGravity ?: lp.gravity
        val baseWidth = rootBaselineWidth ?: lp.width
        val offsetPx = offset.roundToInt()
        val displayWidth = root.resources.displayMetrics.widthPixels
        val desiredX: Int
        val desiredGravity: Int
        val desiredWidth: Int
        if (offsetPx == 0) {
            desiredX = baseX
            desiredGravity = baseGravity
            desiredWidth = baseWidth
        } else {
            desiredX = baseX + offsetPx
            // Keep vertical gravity, pin horizontal to LEFT so x
            // is a plain screen-space shift in both LTR and RTL.
            desiredGravity = (baseGravity and Gravity.VERTICAL_GRAVITY_MASK) or
                Gravity.LEFT
            desiredWidth = displayWidth
        }
        if (lp.x != desiredX || lp.gravity != desiredGravity ||
            lp.width != desiredWidth
        ) {
            val oldX = lp.x
            val oldGravity = lp.gravity
            val oldWidth = lp.width
            lp.x = desiredX
            lp.gravity = desiredGravity
            lp.width = desiredWidth
            val ok = runCatching {
                val wm = root.context.getSystemService(WindowManager::class.java)
                wm?.updateViewLayout(root, lp)
                wm != null
            }.getOrDefault(false)
            if (!ok) {
                lp.x = oldX
                lp.gravity = oldGravity
                lp.width = oldWidth
                windowMoveFailed = true
                Log.w(
                    Prefs.TAG,
                    "three island window move failed, falling back to translationX",
                )
                applyRootTranslation(root, offset)
                return
            }
            if (!windowMoveLogged && offsetPx != 0) {
                windowMoveLogged = true
                Log.i(
                    Prefs.TAG,
                    "three island window move x=$desiredX width=$desiredWidth " +
                        "gravity=$desiredGravity baseX=$baseX baseWidth=$baseWidth",
                )
            }
        }
        // Clear any translation component from a previous fallback
        // so window shift and translation never stack.
        if (appliedWindowOffsetPx == 0 && root.translationX != 0f &&
            offsetPx != 0
        ) {
            // Only our own component is known here; it was written
            // by applyRootTranslation as desired-applied+offset.
            root.translationX -= appliedRootOffset
        }
        appliedWindowOffsetPx = offsetPx
        appliedRootOffset = offset
    }

    /** Fallback if the window cannot be moved (pre-1.3.2 path). */
    private fun applyRootTranslation(root: FrameLayout, offset: Float) {
        val desired = root.translationX - appliedRootOffset + offset
        if (abs(root.translationX - desired) > 0.01f) {
            root.translationX = desired
        }
        appliedWindowOffsetPx = 0
        appliedRootOffset = offset
    }

    private fun applyClockOffset(clock: View, offset: Float) {
        // 1.2.6 minimal fix (clock only; 1.2.5 left-group sibling
        // translation is reverted -- it swept island placeholders
        // into the group width and pushed the island group off
        // screen). Absolute baseline: if another module resets the
        // clock translationX to baseline, losing our component,
        // re-add the full offset instead of computing
        // current-applied+target = baseline and never moving again
        // (1.2.4 no-island 100dp bug). Other external deltas are
        // preserved as a new baseline. No sibling is ever shifted,
        // so the HyperHelper mute icon does not follow the clock
        // until its container can be identified exactly.
        if (!clockBaselineInit) {
            clockBaseline = clock.translationX - appliedClockOffset
            clockBaselineInit = true
        }
        val current = clock.translationX
        val expected = clockBaseline + appliedClockOffset
        if (abs(current - expected) > 1f) {
            val lostComponent = appliedClockOffset != 0f &&
                abs(current - clockBaseline) <= 1f
            if (!lostComponent) clockBaseline = current - appliedClockOffset
        }
        val desired = clockBaseline + offset
        if (abs(clock.translationX - desired) > 0.01f) {
            clock.translationX = desired
        }
        appliedClockOffset = offset
    }

    private fun applyRightOffset(right: View, offset: Float) {
        // Own translationX component only, same ownership rule as
        // the clock: external baselines (other modules' right-side
        // tweaks) are preserved and restored exactly.
        val desired = right.translationX - appliedRightOffset + offset
        if (abs(right.translationX - desired) > 0.01f) {
            right.translationX = desired
        }
        appliedRightOffset = offset
    }

    private fun restoreImmediate() {
        resetPredictive()
        baseClockOffset = 0f
        baseRightOffset = 0f
        rootRef?.get()?.let { root ->
            runCatching { applyRootOffset(root, 0f) }
                .onFailure { Log.w(Prefs.TAG, "three island root restore failed", it) }
        } ?: run { appliedRootOffset = 0f }
        clockRef?.get()?.let { clock ->
            runCatching { applyClockOffset(clock, 0f) }
                .onFailure { Log.w(Prefs.TAG, "three island clock restore failed", it) }
        } ?: run { appliedClockOffset = 0f }
        rightRef?.get()?.let { right ->
            runCatching { applyRightOffset(right, 0f) }
                .onFailure { Log.w(Prefs.TAG, "three island right restore failed", it) }
        } ?: run { appliedRightOffset = 0f }
        restorePrivacyIcons()
    }

    // ------------------------------------------------- privacy icon hide

    /**
     * 1.2.7: while any island (single/double/triple, expanded
     * included) is showing, fade out the left-moved privacy icons
     * (mute/zen/alarm/location/...); with no island they show.
     *
     * Identification is exact, never guessed: HyperTweak's
     * LeftContainerHooker inserts a LinearLayout tagged
     * "hypertweak_left_container" right after the clock inside
     * phone_status_bar_left_container and renders StatusBarIconView
     * clones (getSlot()) there. We only fade that tagged container
     * inside our captured status bar. The native privacy_area
     * (camera/mic dots), clock, return entry, notification icons
     * and signal/battery are never touched. No tagged container ->
     * nothing is hidden (fail-open).
     *
     * Alpha, not visibility: HyperTweak re-asserts the container's
     * visibility on its 1.5s reconcile ticker and island events, so
     * GONE would flicker back; keeping layout space means the
     * clock/island geometry never shifts. 1.2.8: its 1.5s
     * reconcile also resets container alpha to 1 via
     * restoreHandover(); a pre-draw guard corrected it, but a
     * reset landing after pre-draw still flashed one frame.
     * 1.2.9 intercepts View.setAlpha for the tagged container
     * while locked and rewrites resets to the animated ceiling,
     * so the reset never lands; the guard stays as fallback.
     */
    private fun updatePrivacyHide(snapshot: Snapshot?) {
        val rawPresent = snapshot != null &&
            (snapshot.pills.isNotEmpty() || snapshot.expanded ||
                ((lastDataSize ?: 0) >= 1 && lastRegionRect != null))
        val present = debouncedPrivacyPresent(rawPresent)
        val hide = Prefs.hidePrivacyWithIsland && present
        val target = if (hide) 0f else 1f
        // Engage the source lock before fading out; release it
        // before fading back in so the restore is never clamped.
        if (!hide) privacyLockHide = false
        val container = findPrivacyContainer()
        if (container != null) {
            val old = privacyContainerRef?.get()
            if (old !== container) {
                privacyAnimator?.cancel()
                privacyAnimator = null
                old?.let { runCatching { setPrivacyAlpha(it, 1f) } }
                privacyContainerRef = WeakReference(container)
                privacyTargetAlpha = -1f // force apply on the new view
                if (!privacyLoggedContainer) {
                    privacyLoggedContainer = true
                    Log.i(
                        Prefs.TAG,
                        "privacy hide container found tag=$LEFT_CONTAINER_TAG " +
                            "class=${container.javaClass.name} " +
                            "slots=${privacyContainerSlots(container)}",
                    )
                }
            }
            attachPrivacyGuard(container)
            if (hide) {
                privacyAnimatedAlpha = min(privacyAnimatedAlpha, container.alpha)
                privacyLockHide = true
            }
            if (privacyTargetAlpha != target ||
                (privacyAnimator == null && abs(container.alpha - target) > 0.01f)
            ) {
                privacyTargetAlpha = target
                animatePrivacyAlpha(container, target)
            }
        } else if (privacyContainerRef?.get() != null) {
            // Container vanished (HyperTweak teardown): nothing to
            // restore, drop the reference.
            privacyAnimator?.cancel()
            privacyAnimator = null
            detachPrivacyGuard()
            privacyLockHide = false
            privacyContainerRef = null
            privacyTargetAlpha = 1f
        }
        updateControlCentrePrivacy(hide)
    }

    private fun debouncedPrivacyPresent(rawPresent: Boolean): Boolean {
        if (!privacyPresentInit) {
            privacyPresentInit = true
            privacyIslandPresent = rawPresent
            return privacyIslandPresent
        }
        if (rawPresent == privacyIslandPresent) {
            pendingPrivacyPresent = null
            return privacyIslandPresent
        }
        val now = SystemClock.uptimeMillis()
        if (pendingPrivacyPresent != rawPresent) {
            pendingPrivacyPresent = rawPresent
            pendingPrivacySinceMs = now
            mainHandler.postDelayed(
                { schedule("privacy-state") },
                MARGIN_STATE_DEBOUNCE_MS + 20L,
            )
        } else if (now - pendingPrivacySinceMs >= MARGIN_STATE_DEBOUNCE_MS) {
            privacyIslandPresent = rawPresent
            pendingPrivacyPresent = null
            Log.i(Prefs.TAG, "privacy hide islandPresent=$privacyIslandPresent")
        }
        return privacyIslandPresent
    }

    private fun findPrivacyContainer(): View? {
        val bar = barRef?.get() ?: return null
        // Fast path: sibling of the clock in the left container.
        val clockParent = clockRef?.get()?.parent as? ViewGroup
        if (clockParent != null) {
            for (i in 0 until clockParent.childCount) {
                val child = clockParent.getChildAt(i)
                if (child.tag == LEFT_CONTAINER_TAG) return child
            }
        }
        return findByTag(bar, LEFT_CONTAINER_TAG, 0)
    }

    private fun findByTag(view: View, tag: String, depth: Int): View? {
        if (view.tag == tag) return view
        if (view !is ViewGroup || depth >= MAX_DEPTH) return null
        for (i in 0 until view.childCount) {
            findByTag(view.getChildAt(i), tag, depth + 1)?.let { return it }
        }
        return null
    }

    private fun privacyContainerSlots(container: View): List<String> {
        if (container !is ViewGroup) return emptyList()
        return (0 until container.childCount)
            .mapNotNull { slotOf(container.getChildAt(it)) }
    }

    private fun slotOf(view: View): String? {
        if (!slotGetterResolved) {
            slotGetterResolved = true
            var c: Class<*>? = view.javaClass
            while (c != null && slotGetter == null) {
                val current = c
                slotGetter = current.interfaces.firstNotNullOfOrNull { iface ->
                    runCatching { iface.getMethod("getSlot") }.getOrNull()
                } ?: runCatching { current.getMethod("getSlot") }.getOrNull()
                c = c.superclass
            }
        }
        val getter = slotGetter ?: return null
        return runCatching { getter.invoke(view) as? String }.getOrNull()
    }

    private fun animatePrivacyAlpha(container: View, target: Float) {
        privacyAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled() ||
            abs(container.alpha - target) < 0.01f
        ) {
            privacyAnimatedAlpha = target
            setPrivacyAlpha(container, target)
            privacyAnimator = null
            return
        }
        privacyAnimator = ValueAnimator.ofFloat(container.alpha, target).apply {
            duration = PRIVACY_FADE_MS
            addUpdateListener {
                val value = it.animatedValue as Float
                privacyAnimatedAlpha = value
                setPrivacyAlpha(container, value)
            }
            // 1.2.8: clear the reference on end/cancel; a stale
            // non-null animator blocked the alpha re-assert check.
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (privacyAnimator === this@apply) privacyAnimator = null
                }
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    if (privacyAnimator === this@apply) privacyAnimator = null
                }
            })
            start()
        }
    }


    private fun attachPrivacyGuard(container: View) {
        if (privacyGuardView?.get() === container && privacyGuardListener != null) return
        detachPrivacyGuard()
        privacyGuardDisabled = false
        privacyGuardCorrections = 0
        val listener = ViewTreeObserver.OnPreDrawListener {
            runCatching {
                if (!privacyGuardDisabled && privacyTargetAlpha == 0f &&
                    privacyAnimator == null && container.alpha > 0.01f
                ) {
                    val now = SystemClock.uptimeMillis()
                    if (now - privacyGuardWindowStartMs > 10_000L) {
                        privacyGuardWindowStartMs = now
                        privacyGuardCorrections = 0
                    }
                    if (++privacyGuardCorrections > 60) {
                        // Fighting something at frame rate: stop
                        // guarding rather than burn power (fail-open).
                        privacyGuardDisabled = true
                        Log.w(Prefs.TAG, "privacy hide guard disabled (correction storm)")
                    } else {
                        setPrivacyAlpha(container, 0f)
                        if (privacyGuardCorrections == 1) {
                            Log.i(Prefs.TAG, "privacy hide guard re-asserted alpha=0")
                        }
                    }
                }
            }.onFailure { Log.w(Prefs.TAG, "privacy hide guard failed", it) }
            true
        }
        privacyGuardListener = listener
        privacyGuardView = WeakReference(container)
        runCatching { container.viewTreeObserver.addOnPreDrawListener(listener) }
    }

    private fun detachPrivacyGuard() {
        val view = privacyGuardView?.get()
        val listener = privacyGuardListener
        if (view != null && listener != null) {
            runCatching {
                if (view.viewTreeObserver.isAlive) {
                    view.viewTreeObserver.removeOnPreDrawListener(listener)
                }
            }
        }
        privacyGuardView = null
        privacyGuardListener = null
    }

    /**
     * Control-centre copies: only when the user turns OFF
     * "只隐藏状态栏，不隐藏控制中心". The status-bar container
     * above is a different view from these header rows, so with
     * the switch on (default) the control centre keeps showing
     * the icons untouched.
     */
    private fun updateControlCentrePrivacy(hide: Boolean) {
        val hideCc = hide && !Prefs.privacyHideStatusBarOnly
        if (!hideCc) {
            restoreControlCentrePrivacy()
            return
        }
        ccRowRefs.removeAll { it.get() == null }
        for (ref in ccRowRefs) {
            val row = ref.get() ?: continue
            hideCcSlots(row, 0)
        }
    }

    private fun hideCcSlots(view: View, depth: Int) {
        if (depth > MAX_DEPTH) return
        val slot = slotOf(view)
        if (slot != null && slot in PRIVACY_SLOTS) {
            if (!ccHiddenAlphas.containsKey(view)) {
                ccHiddenAlphas[view] = view.alpha
            }
            ccLockedViews.add(view)
            if (view.alpha != 0f) setPrivacyAlpha(view, 0f)
            if (!ccGuardListeners.containsKey(view)) {
                val listener = ViewTreeObserver.OnPreDrawListener {
                    runCatching {
                        if (ccHiddenAlphas.containsKey(view) && view.alpha > 0.01f) {
                            setPrivacyAlpha(view, 0f)
                        }
                    }
                    true
                }
                ccGuardListeners[view] = listener
                runCatching { view.viewTreeObserver.addOnPreDrawListener(listener) }
            }
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) hideCcSlots(view.getChildAt(i), depth + 1)
        }
    }

    private fun restoreControlCentrePrivacy() {
        if (ccHiddenAlphas.isEmpty() && ccGuardListeners.isEmpty()) return
        val entries = ccHiddenAlphas.entries.toList()
        ccHiddenAlphas.clear()
        ccLockedViews.clear()
        for ((view, listener) in ccGuardListeners.entries.toList()) {
            runCatching {
                if (view.viewTreeObserver.isAlive) {
                    view.viewTreeObserver.removeOnPreDrawListener(listener)
                }
            }
        }
        ccGuardListeners.clear()
        for ((view, alpha) in entries) {
            runCatching { setPrivacyAlpha(view, alpha) }
        }
    }

    /** Fail-open: every icon we faded comes back. */
    private fun restorePrivacyIcons() {
        runCatching {
            privacyAnimator?.cancel()
            privacyAnimator = null
            privacyTargetAlpha = 1f
            privacyLockHide = false
            privacyAnimatedAlpha = 1f
            detachPrivacyGuard()
            privacyContainerRef?.get()?.let { setPrivacyAlpha(it, 1f) }
            privacyTargetAlpha = 1f
            restoreControlCentrePrivacy()
        }.onFailure { Log.w(Prefs.TAG, "privacy hide restore failed", it) }
    }

    private fun fail(where: String, error: Throwable) {
        failureCount++
        disabled = true
        disabledUntilMs = SystemClock.uptimeMillis() + FAILURE_COOLDOWN_MS
        Log.w(
            Prefs.TAG,
            "three island disabled after failure #$failureCount at $where; " +
                "restoring island/clock, return feature untouched",
            error,
        )
        postMain { restoreImmediate() }
    }

    companion object {
        private const val HOOK_PRIORITY = 50
        private const val ISLAND_ROOT_CLASS =
            "miui.systemui.dynamicisland.window.DynamicIslandWindowView"
        private const val CONTENT_VIEW_CLASS =
            "miui.systemui.dynamicisland.window.content.DynamicIslandContentView"
        private const val STATUS_BAR_CLASS =
            "com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView"
        private val TOUCH_OBSERVE_CLASSES = setOf(
            ISLAND_ROOT_CLASS, CONTENT_VIEW_CLASS, STATUS_BAR_CLASS,
        )
        // 1.3.5 native swipe signals, resolved through the island
        // plugin classloader carried by the captured root (these
        // classes are not visible to SystemUI's package loader).
        private const val TOUCH_INTERACTOR_CLASS =
            "miui.systemui.dynamicisland.touch.domain.interactor.DynamicIslandTouchInteractor"
        private const val SWIPE_COORDINATOR_CLASS =
            "miui.systemui.dynamicisland.event.SwipeEventCoordinator"
        private const val MAX_DEPTH = 7
        private const val MIN_PILL_WIDTH_DP = 16f
        private const val MIN_PILL_HEIGHT_DP = 14f
        private const val EXPANDED_MIN_HEIGHT_DP = 72f
        private const val MAX_PILL_TOP_DP = 80f
        private const val MAX_PILL_BOTTOM_DP = 140f
        private const val MIN_GROUP_WIDTH_DP = 100f
        private const val FAILURE_COOLDOWN_MS = 5000L
        private const val ISLAND_CLOCK_GAP_DP = 8f
        private const val ENTRY_ISLAND_GAP_DP = 6f
        private const val CLOCK_MIN_MARGIN_DP = 6f
        private const val RETURN_EXTRA_SQUEEZE_DP = 4f
        private const val TIME_CONSTANT_MS = 110f
        private const val MARGIN_STATE_DEBOUNCE_MS = 150L
        private const val GEOMETRY_HOLD_MS = 400L
        private const val OUTLIER_TOLERANCE_DP = 48f
        // Predictive spring: 1.3.4 omega ~30rad/s, damping ratio
        // ~0.7 -- reaches the bounce within a short swipe and
        // still overshoots slightly on release (1.3.3 omega~16
        // never got there before the gesture ended).
        private const val PREDICTIVE_STIFFNESS = 900f
        private const val PREDICTIVE_DAMPING = 42f
        // HyperTweak LeftContainerHooker.CONTAINER_TAG (verified in
        // hypertweak-src): the left-moved icon container after the
        // clock. Exact tag match only -- never guess siblings.
        private const val LEFT_CONTAINER_TAG = "hypertweak_left_container"
        private const val PRIVACY_FADE_MS = 200L
        private val CC_ROW_CLASSES = listOf(
            "com.android.systemui.controlcenter.phone.widget.ControlCenterStatusBarIcon",
            "com.android.systemui.qs.MiuiQSHeaderView",
            "com.android.systemui.controlcenter.phone.widget.ControlCenterFakeStatusIcons",
        )
        // Slots HyperTweak can left-move (IconTunerOptions
        // slotsForLeftPreference), for the control-centre copies.
        private val PRIVACY_SLOTS = setOf(
            "zen", "volume", "mute", "alarm_clock", "location", "gps",
            "hotspot", "bluetooth", "nfc", "vpn", "airplane", "headset",
            "wireless_headset", "hypertweak_rotation_lock",
        )
        private const val STABLE_FRAMES = 10
        private const val MAX_LOOP_MS = 3000L
        private val RELEVANT_ACTIONS = setOf(
            "action_back_add_island",
            "action_back_remove_island",
            "action_back_island_width_changed",
            "action_big_island_width_changed",
            "action_island_data_changed",
            "action_location_changed_for_heads_up",
            "action_immerse_island_state_changed",
            "action_big_island_ticker_data_changed",
        )
    }
}
