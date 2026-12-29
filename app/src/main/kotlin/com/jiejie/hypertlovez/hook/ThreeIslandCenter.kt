package com.jiejie.hypertlovez.hook

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Matrix
import android.graphics.PorterDuff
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
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import android.widget.ImageView
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import android.widget.LinearLayout
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
 */
class ThreeIslandCenter(private val api: XposedInterface) {

    private data class Pill(val rect: Rect, val key: Int, val state: String)
    private data class Snapshot(
        val pills: List<Pill>,
        val group: Rect?,
        val expanded: Boolean,
        val signature: Int,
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

    private data class ActualRectMethods(
        val left: Method?, val top: Method?,
        val width: Method?, val height: Method?,
    )
    private val actualRectMethodsCache = HashMap<Class<*>, ActualRectMethods>()

    private val mainHandler = Handler(Looper.getMainLooper())

    private var controllerRef: WeakReference<ReturnSlotController>? = null
    private var barRef: WeakReference<View>? = null
    private var clockRef: WeakReference<View>? = null
    private var entryRef: WeakReference<View>? = null
    private var rightRef: WeakReference<View>? = null
    private var rootRef: WeakReference<FrameLayout>? = null
    private var listenedRootRef: WeakReference<FrameLayout>? = null

    private var returnProgress = 0f
    // 1.5.11: clock-shift progress for the privacy-icon lift
    // (0 when detach/fail restored the clock mid-animation;
    // see ReturnSlotController.clockLiftProgress).
    private var returnLiftProgress = 0f
    private var appliedRootOffset = 0f
    private var appliedClockOffset = 0f
    // 1.2.6: absolute external baseline for the clock ONLY.
    private var clockBaseline = 0f
    private var clockBaselineInit = false
    private var appliedRightOffset = 0f
    // 1.5.6: external-baseline tracking for the right cluster
    // (drift detection only -- the write stays relative, see
    // applyRightOffset; 1.5.4's absolute baseline is NOT back).
    private var rightBaseline = 0f
    private var rightBaselineInit = false
    // 1.5.6: pill-count transitions invalidate the right-content
    // bounds cache (island hide/show swaps signal/5G visibility,
    // so bounds measured in the other state clamp wrong).
    private var lastPillCountForBounds = -1
    private var lastExpandedForBounds: Boolean? = null
    // appliedClock/Right remain the TOTAL components written to
    // the views so native-geometry recovery by subtraction stays
    // exact; baseClock/Right are the layout targets' smoothed
    // values. (Predictive animation removed 1.5.22, user call.)
    private var baseClockOffset = 0f
    private var baseRightOffset = 0f
    // 1.5.21 privacy-icon squeeze (iOS location-arrow behaviour,
    // user device video 2026-12-21): when left-moved privacy
    // icons appear right of the clock, the clock slides toward
    // the start edge to make room and slides back to the set
    // margin when they go. Independent signed component on top
    // of base, spring-driven in the same frame
    // loop (omega=20, same as clock base). squeezeHeldWidthPx
    // is the last measured visible icon width; it is held (not
    // re-measured) while the island hides the icons or the
    // keyguard shows, so squeeze never fights island avoidance
    // or releases behind the lockscreen. Zero icons = zero
    // squeeze = resting position identical to 1.5.13.
    private var squeezeOffsetPx = 0f
    private var squeezeTargetPx = 0f
    private var squeezeVelPxPerSec = 0f
    private var squeezeHeldWidthPx = 0f
    private var squeezeMeasureRetries = 0
    // 1.5.42: armed while keyguard shows; first unlocked frame
    // adopts squeeze target instantly (state adoption, like
    // first reconcile) so clock is already at icon margin.
    private var squeezeSnapOnUnlock = false
    // 1.5.24 iOS location arrow (user request; sequence from
    // his real-iOS recording 2026-12-24, Weather app): location
    // starts -> blue disc + white arrow right of the clock for
    // ~2.5s, clock squeezed aside -> blue fades, plain arrow
    // in clock colour stays for the whole location session,
    // replacing the system location icon -> location ends,
    // arrow gone, clock springs back. Switching apps keeps
    // the arrow (it is status-bar level, like iOS).
    // State machine, all transitions event-driven (icon events
    // + one-shot delayed runnables, zero polling):
    //   IDLE --location appears--> SHOWING (plain iOS arrow in
    //     clock colour, system icon hidden in place, same box
    //     so squeeze width is unchanged)
    //   SHOWING --2s--> DONE (arrow fades out and is removed,
    //     system location icon restored and shown for the rest
    //     of the session; DONE with no arrow also = switch off)
    //   SHOWING/DONE --location gone--> IDLE (full reset; the
    //     next location session plays the arrow again)
    // Works on whichever left-move path is live: our own clone
    // container, or HyperTweak's container (arrow inserted as a
    // foreign child -- its syncClones only reorders its own
    // clones and never casts/removes foreign children, checked
    // against HyperTweak source; the location clone is hidden
    // via view alpha, which its imageAlpha fades never write).
    // No left-moved location icon = inert, native behaviour.
    private var locArrowState = LOC_ARROW_IDLE
    private var locArrowView: IosLocationArrowView? = null
    private var locArrowHost: ViewGroup? = null
    private var locArrowSystemIcon: View? = null
    private var locArrowSavedAlpha = 1f
    private var locArrowAnimator: ValueAnimator? = null
    private var locArrowGeneration = 0
    // 1.5.33: one reveal fraction drives icon alpha/scale/
    // emergence translation AND its squeeze-width contribution.
    // The old binary width count let the full box appear at its
    // final x before the clock spring had made room ("appears
    // far away, then squeezes the clock"), and mode restore
    // occupied full width in one geometry step. Fractions make
    // location-in / mode-out and location-out / mode-in share
    // one continuous width budget.
    private val privacyRevealFractions = WeakHashMap<View, Float>()
    // 1.5.35: views in this map are EXITING. Value = layout
    // push (px) from an entering icon ahead of them (mode icon
    // restoring VISIBLE ahead of the location icon shoves it
    // one box right in the LinearLayout). Exit pose counter-
    // translates by max(push, squeeze release) so the icon
    // fades in place on screen (true iOS) instead of sliding
    // right while the clock squeeze recovers.
    private val privacyExitCounterPx = WeakHashMap<View, Float>()
    private var locArrowExiting = false
    // 1.5.36: arrow entry is pinned to its FINAL screen x.
    // The container carries the arrow left as the squeeze
    // grows, so a plain fade-in still slides in from the
    // right; the entry pose counter-translates by the
    // remaining squeeze travel plus any layout push from a
    // suppressed mode icon ahead that is still VISIBLE.
    // Captured at intro start, cleared on swap/exit/cancel.
    private var locArrowEntryLeavingViews: List<View> = emptyList()
    private var locArrowEntryModeBudgetPx = 0f
    private var locArrowEntryOtherBudgetPx = 0f
    private var locArrowEntryCapPx = Float.MAX_VALUE
    private var htLocCounterView: View? = null
    private var locArrowRevealFraction = 0f
    // 1.5.32: mode icons (zen/volume/mute) suppressed while
    // location is active. Own-clone path needs no extra state
    // (fade target in updateLeftClone); HyperTweak path tracks
    // the children we hid so restore only touches those.
    private val htSuppressedModeViews =
        java.util.Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val htModeAnimators = WeakHashMap<View, ValueAnimator>()
    private val locArrowSwapRunnable = Runnable {
        runCatching { finishLocationArrowIntro() }
            .onFailure { Log.w(Prefs.TAG, "ios location arrow finish failed", it) }
    }
    // 1.3.4: dedupe the same MotionEvent observed at several
    // dispatch levels (island root -> content view share one
    // event object).
    @Volatile private var lastObservedDownTime = -1L
    @Volatile private var lastObservedEventTime = -1L
    @Volatile private var lastObservedAction = -1
    // 1.3.5: island plugin classes hooked at root-capture time,
    // once per class (see ensureIslandTouchHooks).
    private val hookedIslandTouchClasses =
        Collections.newSetFromMap(IdentityHashMap<Class<*>, Boolean>())
    // 1.5.10: weak keys -- strong IdentityHashMap retained
    // churned status-bar leaf views forever in SystemUI.
    private val sideListenedViews: MutableSet<View> =
        Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private var disabled = false
    private var disabledUntilMs = 0L
    private var failureCount = 0
    @Volatile
    private var capturedRootRef: WeakReference<FrameLayout>? = null

    @Volatile private var framePosted = false
    private var lastFrameNs = 0L
    // 1.5.0 extreme smoothness: geometry (island tree scan +
    // reflective pill reads + target computation + privacy
    // reconcile) is decoupled from the animation frame path.
    // Frames between geometry refreshes only integrate springs
    // and write translationX/alpha -- zero scan, zero reflection,
    // zero allocation, zero requestLayout/updateViewLayout churn
    // beyond the throttled window commit in applyRootOffset.
    @Volatile private var geometryDirty = true
    // 1.5.13: coalesced delayed wakeups. anim_state bundles fire
    // throughout island animations; treating each as an immediate
    // dirty event (1.5.12) doubled geometry rate to the 32ms
    // floor and kept waking the settled loop for the whole
    // animation -- clock/right chased stepped targets and the
    // user felt lag vs 1.5.10. One trailing refresh 120ms after
    // the last anim bundle still flips privacy/geometry with no
    // notification needed. Same coalescing for hold/bundle-retry
    // wakeups, which were re-posted on every geometry/bundle.
    private var animStateWakeupPosted = false
    private var holdWakeupPosted = false
    private var bundleRetryPosted = false
    // 1.5.13: shade/CC window showing (NotificationShadeWindowView
    // visibility, class verified in device log 2026-12-20). While
    // showing: no geometry recompute (shade-state measurements
    // produced jumping targets + main-thread tax during the pull
    // animation) and no clock/right baseline adoption (system
    // transiently moves the cluster; adopting that delta made
    // the clock land too far in on close, then correct). Cached
    // targets stay put, so close lands on the margin in one go.
    @Volatile private var shadeShowing = false
    private var kgSweepTrailingPosted = false
    private val animStateWakeup = Runnable {
        animStateWakeupPosted = false
        geometryDirty = true
        schedule("anim-state")
    }
    private var cachedSnapshot: Snapshot? = null
    private var cachedTargetRoot = 0f
    private var cachedTargetClock = 0f
    private var cachedTargetRight = 0f
    private var lastGeometryMs = 0L
    private var loopStartMs = 0L
    @Volatile private var leftReconcileDirty = true
    // 1.5.5: last keyguard-relevant settings tuple; slider ticks
    // (margins/size) must not re-run keyguard sweeps.
    private var lastKgSettingsMode = -1
    private var lastKgSettingsLockHide: Boolean? = null
    private var lastKgSettingsIcons: BooleanArray? = null
    // 1.5.5: return-entry progress changed since last target
    // refresh (lightweight path, no snapshot/privacy scans).
    @Volatile private var returnProgressDirty = false
    private var lastTargetRefreshMs = 0L
    private var lastWindowCommitMs = 0L
    // Cached island content views (discovery traversal is the
    // expensive part; pill rect reads on known views are cheap).
    private var discoveredContents: List<View> = emptyList()
    private var discoveredForRoot: WeakReference<FrameLayout>? = null
    private var lastDiscoveryMs = 0L
    private val tmpMatrix = Matrix()
    private val tmpRectF = RectF()
    private val cloneIconSource = IdentityHashMap<View, Any>()
    @Volatile private var privacyLockActive = false
    // 1.4.9 smooth motion: critically-damped spring velocities
    // for the base offsets (velocity continuity across target
    // reversals, no overshoot, no exponential trailing lag).
    private var rootVelPxPerSec = 0f
    private var clockVelPxPerSec = 0f
    private var rightVelPxPerSec = 0f
    // 1.5.7: last right target seen by the frame loop, to spot
    // one-frame target jumps (three islands swiped out at once)
    // and shed inherited spring velocity before it flings the
    // right cluster off screen. Cached density for the velocity
    // cap (read once, frame path stays allocation-free).
    private var lastTargetRightForVel = Float.NaN
    private var cachedDensity = 0f
    // 1.4.9 frame-path caches (zero-alloc hot path).
    private val tmpLoc = IntArray(2)
    private val tmpLoc2 = IntArray(2)
    // 1.5.9: bar screen position for the right hard cap,
    // refreshed on geometry frames / width change / 500ms
    // instead of getLocationOnScreen on every animation frame.
    private var cachedBarScreenX = 0
    private var cachedBarWidth = -1
    private var cachedBarLocMs = 0L
    // 1.5.9: last privacy-container scan result, returned
    // as-is while attached (no map/filter list per call).
    private var cachedPrivacyContainers: List<View> = emptyList()
    // 1.5.9: signature of the last privacy geometry update;
    // unchanged island/settings state skips both privacy
    // updates until the reconcile cadence (events force it).
    private var lastPrivacyGeometrySig = Int.MIN_VALUE
    private var lastPrivacyGeometryMs = 0L
    private var cachedRightBounds: RectF? = null
    private var cachedRightBoundsMs = 0L
    private var cachedRightBoundsFor: View? = null
    // 1.5.30: widest right-cluster content seen (signal+5G+battery).
    // While an island hides signal/5G, visible bounds shrink to
    // battery-only; avoidance must reserve the full width or the
    // returning icons slide under the island (device 2026-12-24).
    private var maxRightContentWidth = 0f
    private val idNameCache = HashMap<String, Int>()
    private var lastRootSearchMs = 0L
    private var lastEventMs = 0L
    private var stableFrames = 0
    private var lastLoggedSignature = 0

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
    private var privacyContainerRefs: List<WeakReference<View>> = emptyList()
    // 1.4.5 privacy icon left-move (own implementation): native
    // status icon views (zen/alarm/mute/...) are reparented into
    // our container right after the clock; the container writes
    // the same translationX component as the clock every frame,
    // so squeeze / side margins move clock
    // and icons together with zero misalignment. Original
    // parent/index/layout-params are recorded for exact restore.
    // 1.4.7 clone mechanism (see updatePrivacyLeftMove): slot ->
    // our StatusBarIconView clone beside the clock. The native
    // originals stay in the right cluster and are hidden there
    // through the manager block list, never reparented.
    private var leftMoveContainerRef: WeakReference<LinearLayout>? = null
    private val leftClones = HashMap<String, View>()
    private var iconManagerRef: WeakReference<Any>? = null
    private var setBlockListMethod: Method? = null
    // Pristine system block list (user-hidden slots, e.g.
    // alarm_clock hidden in system settings) as last emitted by
    // the system, before our migrated slots are appended.
    @Volatile private var pristineBlockList: List<String>? = null
    @Volatile private var lastAppliedBlockList: List<String>? = null
    private var iconViewCtor: Constructor<*>? = null
    private var iconViewSetMethod: Method? = null
    private var iconViewMIconField: Field? = null
    private var iconPayloadVisibleField: Field? = null
    private var isIconVisibleMethod: Method? = null
    private var darkDispatcherField: Field? = null
    // 1.4.9 tint sync: clones whose dark receiver registration
    // actually landed (retried until it does), clone fade state,
    // and the last clock colour pushed to the clones.
    private val darkRegisteredClones =
        Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
    private val cloneFadeAnimators = WeakHashMap<View, ValueAnimator>()
    private val cloneFadeTargets = WeakHashMap<View, Boolean>()
    private var lastCloneTintColor: Int? = null
    private var lastKgCloneTintColor: Int? = null
    private var leftMoveLogged = false
    private var leftMoveMissingLogged = false
    // 1.4.6: left-move reconcile is throttled (was every frame:
    // full right-tree traversal + reflective slot reads + child
    // re-order on the animation path = visible jank), yields to
    // a populated HyperTweak container instead of fighting its
    // 1.5s reconcile, and never moves system-hidden icons.
    private var lastLeftMoveReconcileMs = 0L
    private var lastIslandLogMs = 0L
    private var leftMoveYieldLogged = false
    // 1.4.8 keyguard (lockscreen) left-move state, mode
    // HOME_LOCK only: second clone container in
    // keyguard_left_frame, its own manager/pristine list.
    private var kgContainerRef: WeakReference<LinearLayout>? = null
    private val kgClones = HashMap<String, View>()
    // 1.5.2: EVERY keyguard status-bar instance ever captured
    // (lockscreen + AOD reuse / recreate the view; the old single
    // kgFrameRef could point at a stale instance while our clone
    // container lived in another one, so tag sweep missed it --
    // device: mute beside carrier on lockscreen AND in AOD with
    // lock-hide on, gone when the module is disabled = own clone).
    private val kgRootRefs = mutableListOf<WeakReference<ViewGroup>>()
    // 1.5.2 belt-and-braces: left-side selected-slot icon views
    // inside a keyguard tree (own clones if a container somehow
    // escapes removal, HyperTweak clones, native left copies)
    // alpha-locked to 0 while lock-hide is on. HT views are never
    // removed, only alpha-hidden, and restored when it turns off.
    private val kgAlphaLockedViews: MutableSet<View> =
        Collections.synchronizedSet(
            Collections.newSetFromMap(IdentityHashMap<View, Boolean>()),
        )
    private val kgAlphaSaved = WeakHashMap<View, Float>()
    private var lastKgSweepMs = 0L
    // 1.5.3: the MAIN status-bar clone container is the prime
    // suspect for the stubborn lockscreen mute. It lives in the
    // phone status-bar tree, NOT in any keyguard tree, so every
    // keyguard sweep/alpha-lock since 1.4.9 missed it; the main
    // bar stays drawn under the transparent keyguard bar (and in
    // AOD) while only the clock itself is hidden by the system,
    // leaving our sibling container visible beside the carrier.
    // HyperTweak gates its home container exactly this way
    // (LeftContainerHooker.shouldRender: home renders only when
    // !keyguardShowing, else container GONE; GPL-3.0). We mirror
    // that: main container GONE while keyguard is showing,
    // restored on unlock. Cached + event-driven, never per frame.
    private var keyguardManagerRef: WeakReference<KeyguardManager>? = null
    private var cachedKeyguardShowing = false
    private var cachedKeyguardShowingMs = 0L
    private var mainContainerKeyguardHidden = false
    // 1.5.44: definitive lock/unlock signals. Device log
    // 2026-12-29: five face-unlock cycles, gate hide never
    // logged and restore fired only once -- the visibility
    // hook does not toggle reliably on this HyperOS build,
    // so squeezeSnapOnUnlock was never armed and the frame
    // loop never woke on unlock; overlap lasted until an
    // unrelated event (minute tick) scheduled a frame.
    private var unlockReceiverRegistered = false
    // 1.5.45: post-unlock clock guard deadline (uptimeMs).
    // Device log 2026-12-29 (1.5.44): every unlock diag line
    // fired and pre-land/adoption landed squeeze=-55,
    // applied=-25, clockTx=-25, containerTx=-25 -- yet the
    // screenshot still showed the mute icon over the clock's
    // last digit by ~30px (= base). The values were right at
    // pre-land; something after it (keyguard-exit / status
    // bar reveal animation writing clock translationX) moved
    // the clock right again, and applyClockOffset adopted
    // that external delta as a new baseline, cementing the
    // overlap until an unrelated event rewrote it. During
    // this bounded window the baseline is frozen and the
    // frame loop keeps re-asserting baseline+offset.
    private var unlockGuardUntilMs = 0L
    private var unlockGuardLogged = true
    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            runCatching {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        squeezeSnapOnUnlock = true
                        cachedKeyguardShowingMs = 0L
                        // Hide own container before the keyguard
                        // bar draws over the main bar; restored
                        // only after clock pre-land on unlock.
                        leftMoveContainerRef?.get()?.let { c ->
                            if (c.visibility != View.GONE) {
                                c.visibility = View.GONE
                            }
                            mainContainerKeyguardHidden = true
                        }
                        Log.i(
                            Prefs.TAG,
                            "unlock diag screen-off snap armed " +
                                "squeezeTarget=${squeezeTargetPx.roundToInt()} " +
                                "squeeze=${squeezeOffsetPx.roundToInt()} " +
                                "held=${squeezeHeldWidthPx.roundToInt()}",
                        )
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        squeezeSnapOnUnlock = true
                        cachedKeyguardShowingMs = 0L
                        if (!keyguardShowingNow(forceRefresh = true)) {
                            onUnlockSignal("screen-on-unlocked")
                        } else {
                            applyMainContainerKeyguardGate("screen-on")
                        }
                    }
                    Intent.ACTION_USER_PRESENT ->
                        onUnlockSignal("user-present")
                }
            }.onFailure {
                Log.w(Prefs.TAG, "unlock receiver failed", it)
            }
        }
    }
    private var lastLockDumpMs = 0L
    private var lastLockDumpSig: String? = null
    private val kgAttachListened: MutableSet<View> =
        Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private var kgManagerRef: WeakReference<Any>? = null
    private var kgFrameRef: WeakReference<ViewGroup>? = null
    private var kgClockRef: WeakReference<View>? = null
    private var kgRightRef: WeakReference<ViewGroup>? = null
    @Volatile private var kgPristineBlockList: List<String>? = null
    @Volatile private var kgLastAppliedBlockList: List<String>? = null
    // 1.5.1 lock-hide reconcile cache: signature of the inputs
    // (mode/lock-hide/selected mask/pristine identity) last
    // pushed to the keyguard manager, so the geometry path only
    // compares ints/refs -- no list building per frame.
    private var kgBlockSig = Int.MIN_VALUE
    private var kgBlockPristineRef: List<String>? = null
    private var lastKgReconcileMs = 0L
    private var kgLogged = false
    private var lastPrivacyScanMs = 0L
    private var lastCcPrivacyMs = 0L
    private var privacyAnimator: ValueAnimator? = null
    private var privacyTargetAlpha = 1f
    private var privacyLoggedContainer = false
    // 1.2.8: HyperTweak's 1.5s reconcile -> restoreHandover()
    // resets container alpha to 1; our frame loop has settled by
    // then, so nothing re-asserted the hide and icons flashed back
    // after ~1s. A pre-draw guard corrects the alpha before the
    // frame is drawn (event-driven, no polling).
    private val privacyGuardListeners =
        IdentityHashMap<View, ViewTreeObserver.OnPreDrawListener>()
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
    private var lastRegionRect: Rect? = null
    private var lastRegionAtMs = 0L
    private var lastMultiPillAtMs = 0L
    private var multiExpiryWakeupPosted = false

    private fun multiSignalFresh(): Boolean {
        val now = SystemClock.uptimeMillis()
        return now - lastRegionAtMs < 2_500L ||
            now - lastMultiPillAtMs < 2_500L
    }
    // 1.3.0 diagnostic: merged native island bounds from the last
    // computeTargets(), logged for HyperIsland author feedback.
    private var lastMergedGroup: Rect? = null
    private var lastDataSize: Int? = null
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
    // 1.5.3: geometry refreshes faster briefly after release.
    @Volatile private var lastTouchReleaseMs = 0L

    private val methodsCache = HashMap<Class<*>, ContentMethods>()

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            framePosted = false
            runCatching { onFrame(frameTimeNanos) }
                .onFailure { fail("frame", it) }
        }
    }

    private val rootLayoutListener = View.OnLayoutChangeListener {
            _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        // 1.5.0: our own window commits move x only; reacting to
        // position-only layout fed schedule() -> frame -> window
        // commit -> layout forever. Size changes are real geometry.
        if (right - left != oldRight - oldLeft ||
            bottom - top != oldBottom - oldTop
        ) {
            geometryDirty = true
            schedule("root-layout")
        }
    }
    // No hierarchy-change listener on the island root: ViewGroup has
    // only a setter, so installing ours could overwrite HyperIsland's.
    // Child add/remove still surfaces via layout + island bundles.
    private val rootAttachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            geometryDirty = true
            schedule("root-attached")
        }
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
                // 1.5.38: arrow size; its box/squeeze follow.
                runCatching { locArrowView?.setArrowSizeSp(Prefs.iosLocationArrowSizeSp); locArrowView?.alignInkToClock() }
                // Margins are resident, so any settings change re-arms.
                disabled = false
                failureCount = 0
                geometryDirty = true
                leftReconcileDirty = true
                // 1.5.5: keyguard heavy work (orphan sweep, block
                // list, gate) only when scope/lock-hide/icon
                // selection actually changed. Every slider tick
                // (margins, privacy margin, entry
                // size) previously re-ran full keyguard tree
                // sweeps in SystemUI -- the margin-page jank and
                // a reason sliders felt delayed/dead.
                val kgChanged = Prefs.privacyLeftMode != lastKgSettingsMode ||
                    Prefs.privacyLockHide != lastKgSettingsLockHide ||
                    !(lastKgSettingsIcons?.contentEquals(Prefs.privacyLeftIcons)
                        ?: false)
                if (kgChanged) {
                    lastKgSettingsMode = Prefs.privacyLeftMode
                    lastKgSettingsLockHide = Prefs.privacyLockHide
                    lastKgSettingsIcons = Prefs.privacyLeftIcons.copyOf()
                }
                // 1.5.2: apply lock-hide/scope to keyguard clones
                // immediately, not via the frame loop -- on the
                // lockscreen/AOD the loop is settled or dozing and
                // a scheduled frame may never run there.
                if (kgChanged) runCatching {
                    if (!kgClonesActive()) {
                        if (kgClones.isNotEmpty() ||
                            kgContainerRef?.get() != null
                        ) {
                            teardownKeyguardLeftMove()
                        }
                        sweepKeyguardOrphans(force = true)
                    } else {
                        restoreKgLockHideAlpha()
                    }
                    ensureKeyguardBlockList()
                    // 1.5.3: main-container keyguard gate + dump.
                    applyMainContainerKeyguardGate("settings")
                    dumpLockState("settings")
                }.onFailure {
                    Log.w(Prefs.TAG, "keyguard settings apply failed", it)
                }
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
        installFeature("privacy left move blocklist") {
            hookIconBlockList(classLoader)
        }
        installFeature("privacy left move keyguard") {
            hookKeyguardLeftMove(classLoader)
        }
        installFeature("island touch hold") { hookIslandTouchHold(classLoader) }
        installFeature("clone tint clock colour") { hookClockColour() }
        installFeature("keyguard visibility gate") {
            hookKeyguardVisibility()
        }
        Log.i(
            Prefs.TAG,
            "three island centre installed enabled=${Prefs.threeIslandCenter} " +
                "sideCenter=${Prefs.islandSideCenter} " +
                "hidePrivacy=${Prefs.hidePrivacyWithIsland} " +
                "privacyStatusBarOnly=${Prefs.privacyHideStatusBarOnly} " +
                "privacyLeftMove=${Prefs.privacyLeftMove} " +
                "privacyLeftMarginDp=${Prefs.privacyLeftMarginDp}",
        )
        schedule("install")
    }

    /** Observational callback from status-bar return; never throws. */
    fun onReturnController(controller: ReturnSlotController) {
        // 1.5.0: progress callbacks fire per entry-animation frame;
        // same controller = update the float only, no WeakReference
        // churn, no bar/clock re-capture.
        if (controllerRef?.get() === controller) {
            // 1.5.5: progress fires per entry-animation frame;
            // marking geometryDirty forced a full snapshot +
            // privacy reconcile EVERY frame, bypassing the 64ms
            // geometry throttle. Flag the lightweight target
            // refresh instead (cached snapshot, 32ms cadence).
            returnProgress = controller.entryProgress
            returnLiftProgress = controller.clockLiftProgress
            returnProgressDirty = true
            // 1.5.11: lift the left-moved privacy icons with the
            // clock in THIS call stack -- syncFrame just wrote
            // the clock's translationY for this exact progress
            // and then notified us, so writing the containers'
            // translationY here lands in the same frame. Routing
            // it only through the choreographer loop would lag
            // the clock by a frame and look detached (iOS moves
            // clock + privacy icons as one unit).
            syncPrivacyLiftY()
            schedule("return-progress")
            return
        }
        runCatching {
            controllerRef = WeakReference(controller)
            setBar(controller.statusBar)
            setClock(controller.clockView)
            entryRef = WeakReference(controller.entrySlot)
            returnProgress = controller.entryProgress
            returnLiftProgress = controller.clockLiftProgress
            syncPrivacyLiftY()
            geometryDirty = true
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
                    geometryDirty = true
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
     * 1.3.3 touch hold rides the same observation:
     * swipe distance + velocity set a small same-direction bounce
     * target for clock/right icons; the event itself is never
     * modified, consumed or re-dispatched.
     */
    /**
     * 1.4.9: clock colour changes (dark/light inversion) must
     * reach the clones even when the frame loop has settled --
     * app switches do not schedule island frames. Observational
     * only; sync runs after the native write lands.
     */
    private fun hookClockColour() {
        val method = TextView::class.java.getDeclaredMethod(
            "setTextColor", Int::class.javaPrimitiveType,
        )
        hook(method) { chain ->
            val result = chain.proceed()
            if (leftClones.isNotEmpty() || kgClones.isNotEmpty()) {
                val view = chain.thisObject as? View
                if (view != null &&
                    (view === clockRef?.get() || view === kgClockRef?.get())
                ) {
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        runCatching { syncCloneTint() }
                    } else {
                        postMain { runCatching { syncCloneTint() } }
                    }
                }
            }
            result
        }
    }

    private fun hookIslandTouchHold(classLoader: ClassLoader) {
        // 1.3.4: 1.3.3 hooked only
        // DynamicIslandWindowView.getDeclaredMethod(
        // "dispatchTouchEvent"). If that class does not itself
        // override dispatchTouchEvent the lookup throws, the whole
        // feature is HOOK_SKIPPED, and neither touch hold nor the
        // touch hold ever sees a DOWN (device: three-island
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
                Log.w(Prefs.TAG, "touch-hold target missing: $name")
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
                Log.w(Prefs.TAG, "touch-hold no dispatch method: $name")
                continue
            }
            Log.i(
                Prefs.TAG,
                "touch-hold observe $name via " +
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
                                    "touch-hold observe failed", it,
                                )
                            }
                    }
                }
                chain.proceed()
            }
            hooked++
        }
        check(hooked > 0) { "no touch-hold dispatch point resolved" }
    }

    /**
     * 1.3.5: hook the island touch path from the captured root.
     *
     * Root cause of 1.3.3/1.3.4 never seeing a touch (log
     * 211946: 7252 three-island frames 21:18:48-21:19:51, all
     * touch=false, zero touch-hold lines,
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
                                Log.w(Prefs.TAG, "touch-hold observe failed", it)
                            }
                    }
                }
                chain.proceed()
            }
        }.onFailure { Log.w(Prefs.TAG, "touch-hold root dispatch hook failed", it) }
        Log.i(
            Prefs.TAG,
            "touch-hold island hook root=${rootClass.name} " +
                "dispatchVia=$dispatchVia",
        )
    }

    /**
     * Pure observation of island touches for the touch hold
     * (1.3.2): geometry freezes while a finger is on the island
     * so side targets do not chase the swipe, and refreshes once
     * on release. Reads coordinates only; never writes the
     * event. The same event object dispatched root -> content
     * is observed once. Status bar touches only engage near the
     * island group, so shade pull-downs elsewhere never hold.
     * (Predictive bounce removed 1.5.22: MOVE is not observed.)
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
                // Land the exact window offset before the gesture
                // so visual/input coords match for the whole swipe.
                rootRef?.get()?.let { root ->
                    runCatching {
                        applyRootOffset(root, appliedRootOffset, force = true)
                    }
                }
                if (DEBUG_DIAG) Log.i(
                    Prefs.TAG,
                    "three island touch hold down x=${event.rawX.toInt()} " +
                        "src=${sourceClass.substringAfterLast('.')} " +
                        "appliedRoot=${appliedRootOffset.roundToInt()} " +
                        "windowOffset=$appliedWindowOffsetPx",
                )
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (islandTouchActive) {
                    islandTouchActive = false
                    lastTouchReleaseMs = SystemClock.uptimeMillis()
                    // Right content may have changed mid-swipe.
                    cachedRightBoundsMs = 0L
                    geometryDirty = true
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

    // 1.5.0: reusable spring result (was a Pair allocation x3
    // per animation frame).
    private var springX = 0f
    private var springV = 0f

    /** Critically-damped spring step, sub-stepped, exact settle. */
    private fun springStep(
        value: Float, velocity: Float, target: Float, dtMs: Float,
        stiffness: Float = SMOOTH_STIFFNESS,
        damping: Float = SMOOTH_DAMPING,
        maxVelocity: Float = Float.MAX_VALUE,
    ) {
        var x = value
        var v = velocity.coerceIn(-maxVelocity, maxVelocity)
        val dt = (dtMs / 1000f).coerceIn(0.001f, 0.064f)
        val steps = max(1, (dt / 0.004f).roundToInt())
        val h = dt / steps
        repeat(steps) {
            val accel = stiffness * (target - x) - damping * v
            v = (v + accel * h).coerceIn(-maxVelocity, maxVelocity)
            x += v * h
        }
        springX = x
        springV = v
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
            // 1.5.0: single volatile read fast path. This hook sits
            // on View.setAlpha for ALL of SystemUI; the old path
            // also probed a synchronized set on every alpha write.
            if (!privacyLockActive) {
                return@hook chain.proceed()
            }
            if (privacySelfWrite) return@hook chain.proceed()
            val view = chain.thisObject as? View ?: return@hook chain.proceed()
            val requested = (chain.args.getOrNull(0) as? Float)
                ?: return@hook chain.proceed()
            val ceiling = when {
                Prefs.privacyLockHide && view in kgAlphaLockedViews -> 0f
                privacyLockHide &&
                    (view.tag == LEFT_CONTAINER_TAG ||
                        view.tag == OWN_LEFT_CONTAINER_TAG) ->
                    privacyAnimatedAlpha
                view in ccLockedViews -> 0f
                else -> return@hook chain.proceed()
            }
            if (requested <= ceiling) return@hook chain.proceed()
            if (DEBUG_DIAG && ++privacyInterceptCount == 1) {
                Log.i(
                    Prefs.TAG,
                    "privacy hide alpha reset intercepted " +
                        "requested=$requested ceiling=$ceiling",
                )
            }
            chain.proceed(arrayOf<Any?>(ceiling))
        }
    }

    private fun refreshPrivacyLockActive() {
        privacyLockActive = privacyLockHide ||
            ccLockedViews.isNotEmpty() ||
            kgAlphaLockedViews.isNotEmpty()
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
                val newDataSize = runCatching { bundle.getInt("extra_data_size", -1) }
                    .getOrDefault(-1).takeIf { it >= 0 }
                // 1.5.6: island count change swaps right-cluster
                // content (signal/5G hide/show); bounds measured
                // in the previous state must not clamp the new
                // target (battery slid off screen on island return).
                if (newDataSize != lastDataSize) cachedRightBoundsMs = 0L
                lastDataSize = newDataSize
                // 1.3.0: island count collapsed -> stale occupancy
                // must not keep pushing the clock (author feedback).
                if ((lastDataSize ?: 0) < 2) lastRegionRect = null
            }
            // 1.5.9: heads-up expand flag was stored but never
            // read (dead state); expanded comes from the pill
            // snapshot. Action stays in RELEVANT_ACTIONS so the
            // geometry refresh still fires.
            "action_location_changed_for_heads_up" -> Unit
        }
        if (action == "action_island_anim_state_changed") {
            // 1.5.13: trailing coalesce (see field comment). The
            // refresh still happens without any notification, so
            // the 1.5.12 privacy/geometry fix is preserved; it
            // just no longer runs geometry at animation rate.
            if (!animStateWakeupPosted) {
                animStateWakeupPosted = true
                mainHandler.postDelayed(animStateWakeup, 120L)
            } else {
                mainHandler.removeCallbacks(animStateWakeup)
                mainHandler.postDelayed(animStateWakeup, 120L)
            }
            return
        }
        if (action in RELEVANT_ACTIONS) {
            geometryDirty = true
            schedule("bundle")
            // The island window/pills may materialise slightly
            // after the bundle; retry so a late-created root is
            // still picked up. 1.5.9: only when we actually lack
            // a root/snapshot -- width-changed bundles fire
            // throughout island animations, and unconditionally
            // posting two delayed wakeups per bundle kept
            // restarting the frame loop long after settling
            // (steady SystemUI wakeups + allocations).
            if ((rootRef?.get() == null || cachedSnapshot == null) &&
                !bundleRetryPosted
            ) {
                bundleRetryPosted = true
                mainHandler.postDelayed({
                    geometryDirty = true; schedule("bundle-retry")
                }, 300)
                mainHandler.postDelayed({
                    bundleRetryPosted = false
                    geometryDirty = true; schedule("bundle-retry2")
                }, 900)
            }
        }
    }

    private fun onStatusBar(bar: View) {
        setBar(bar)
        findClock(bar)?.let { setClock(it) }
        findRight(bar)?.let { setRight(it) }
        // 1.5.23: capture after SystemUI restart must force a
        // geometry pass. Without dirty, a frame scheduled <64ms
        // after the last geometry skipped it, saw settled, and
        // stopped forever -- right cluster stayed at its native
        // (middle) position until an unrelated island/message
        // event woke the loop (device).
        geometryDirty = true
        schedule("bar")
    }

    private val sideLayoutListener = View.OnLayoutChangeListener {
            _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        // 1.5.0: size changes only. Position-only layout (sibling
        // shifts from clone container / icon churn) used to
        // re-arm the frame loop constantly.
        if (right - left != oldRight - oldLeft ||
            bottom - top != oldBottom - oldTop
        ) {
            cachedRightBoundsMs = 0L
            geometryDirty = true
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
            // 1.5.23 review: new view is unwritten (translationX
            // is native), so applied must reset to 0 -- the old
            // applied=base made the relative write cancel the
            // margin exactly, and settled (base==target) then
            // stopped the loop with the cluster at native/middle
            // after every SystemUI restart. Base stays as spring
            // state; velocity resets so no inherited fling.
            appliedRightOffset = 0f
            rightVelPxPerSec = 0f
            lastTargetRightForVel = Float.NaN
        }
        rightRef = WeakReference(right)
        // 1.5.6: new container instance -> re-sample its baseline
        // and re-measure bounds, never carry the old view's.
        rightBaselineInit = false
        cachedRightBoundsMs = 0L
        cachedRightBounds = null
        cachedRightBoundsFor = null
        geometryDirty = true
        schedule("right-captured")
        listenSideLayout(right)
        if (right is ViewGroup) {
            for (i in 0 until right.childCount) listenSideLayout(right.getChildAt(i))
        }
    }

    private fun findRight(bar: View): View? = findByIdName(bar, "system_icons")

    // ------------------------------------------------------------- geometry

    private val barLayoutListener = View.OnLayoutChangeListener {
            _, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right - left != oldRight - oldLeft) {
            geometryDirty = true
            schedule("bar-layout")
        }
    }

    private fun setBar(bar: View) {
        if (barRef?.get() !== bar) {
            barRef = WeakReference(bar)
            cachedRightBounds = null
            cachedRightBoundsFor = null
            cachedBarLocMs = 0L
            geometryDirty = true
            schedule("bar-captured")
            runCatching { bar.addOnLayoutChangeListener(barLayoutListener) }
            ensureUnlockReceiver(bar.context)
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
        squeezeOffsetPx = 0f
        squeezeVelPxPerSec = 0f
        clockRef = WeakReference(clock)
        geometryDirty = true
        schedule("clock-captured")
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
        current?.takeIf { it.isAttachedToWindow }?.let { return it }
        // 1.4.9: WindowInspector global scan allocates a window
        // list; at most 4x/s while no island root is captured
        // (addView capture is the primary path anyway).
        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - lastRootSearchMs < 250L) return null
        lastRootSearchMs = nowMs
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
        // becomes available for the touch-hold hooks.
        runCatching { ensureIslandTouchHooks(root) }
            .onFailure { Log.w(Prefs.TAG, "touch-hold island hooks failed", it) }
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
        var expanded = false
        // 1.5.0: full island-tree discovery at most 1/s (or on a
        // new root); between discoveries only the known content
        // views' pill rects are re-read. The old path traversed
        // the whole island window + reflective reads every frame.
        val nowMs = SystemClock.uptimeMillis()
        if (discoveredForRoot?.get() !== root ||
            nowMs - lastDiscoveryMs >= DISCOVERY_MS
        ) {
            lastDiscoveryMs = nowMs
            discoveredForRoot = WeakReference(root)
            val found = mutableListOf<View>()
            val visited = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
            val stack = ArrayDeque<View>()
            val depths = ArrayDeque<Int>()
            stack.add(root); depths.add(0)
            while (stack.isNotEmpty()) {
                val view = stack.removeLast()
                val depth = depths.removeLast()
                if (!visited.add(view)) continue
                if (isContentView(view)) found.add(view)
                if (view is ViewGroup && depth < MAX_DEPTH) {
                    for (i in view.childCount - 1 downTo 0) {
                        stack.add(view.getChildAt(i)); depths.add(depth + 1)
                    }
                }
            }
            discoveredContents = found
        }
        for (view in discoveredContents) {
            if (!view.isAttachedToWindow) continue
            val pill = readPill(view, density) ?: continue
            if (isHiddenState(pill.state)) continue
            if (pill.rect.height() > EXPANDED_MIN_HEIGHT_DP * density ||
                isExpandedState(pill.state)
            ) {
                expanded = true
            } else if (isCompact(pill.rect, density) &&
                alphaChain(view, root) > 0.05f
            ) {
                pills.add(pill)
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
        val sane = if (region != null && (lastDataSize ?: 0) >= 2 &&
            pills.size > 1
        ) {
            val tolerance = OUTLIER_TOLERANCE_DP * density
            // 1.5.9: only allocate the filtered list when an
            // outlier actually exists (the common case reuses
            // the pills list as-is).
            val hasOutlier = pills.any { pill ->
                val nativeLeft = pill.rect.left - appliedRootOffset
                val nativeRight = pill.rect.right - appliedRootOffset
                nativeLeft < region.left - tolerance ||
                    nativeRight > region.right + tolerance
            }
            if (!hasOutlier) {
                pills
            } else {
                pills.filter { pill ->
                    val nativeLeft = pill.rect.left - appliedRootOffset
                    val nativeRight = pill.rect.right - appliedRootOffset
                    nativeLeft >= region.left - tolerance &&
                        nativeRight <= region.right + tolerance
                }.ifEmpty { pills }
            }
        } else {
            pills
        }
        // 1.5.9: in-place sort (dedupe already returns a fresh
        // mutable list); sortedBy copied it every refresh.
        val deduped = dedupe(sane, density)
        if (deduped.size > 1) deduped.sortBy { it.rect.left }
        val group = if (deduped.isEmpty()) null else Rect(
            deduped.minOf { it.rect.left },
            deduped.minOf { it.rect.top },
            deduped.maxOf { it.rect.right },
            deduped.maxOf { it.rect.bottom },
        )
        // 1.4.9: integer signature hash instead of a built string
        // every frame (stable-frame detection only needs equality).
        var signature = deduped.size * 31 + if (expanded) 1 else 0
        for (pill in deduped) {
            signature = signature * 31 + pill.key
            signature = signature * 31 + pill.state.hashCode()
            signature = signature * 31 + pill.rect.left / 4
            signature = signature * 31 + pill.rect.top / 4
            signature = signature * 31 + pill.rect.right / 4
            signature = signature * 31 + pill.rect.bottom / 4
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

    private fun dedupe(pills: List<Pill>, density: Float): MutableList<Pill> {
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
        // 1.5.0: island key was only signature fodder; identity
        // hash serves the same purpose without two reflective
        // invokes (getCurrentIslandData + getKey) per pill.
        // 1.5.9: keep it an Int -- toString() allocated per pill
        // on every geometry refresh for no reader.
        val key = System.identityHashCode(content)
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
        val actual = bestActualRect(view, density)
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

    /**
     * 1.5.9: same two interpretations (right/bottom vs
     * width/height, raw + matrix-mapped) as the old candidate
     * list, but evaluated inline: no ArrayList and no Rect
     * allocations except the single winning rect. Geometry
     * refresh runs every 32-64ms while the loop is alive, so
     * per-pill list churn was steady GC pressure in SystemUI.
     */
    private fun bestActualRect(view: View, density: Float): Rect? {
        val methods = actualRectMethodsCache.getOrPut(view.javaClass) {
            fun m(name: String) = runCatching {
                view.javaClass.getMethod(name)
            }.getOrNull()
            ActualRectMethods(
                m("getActualLeft"), m("getActualTop"),
                m("getActualWidth"), m("getActualHeight"),
            )
        }
        fun call(method: Method?): Int? = runCatching {
            (method?.invoke(view) as? Number)?.toInt()
        }.getOrNull()
        val left = call(methods.left) ?: return null
        val top = call(methods.top) ?: return null
        val width = call(methods.width) ?: return null
        val height = call(methods.height) ?: return null
        val displayWidth = view.resources.displayMetrics.widthPixels
        tmpMatrix.reset()
        runCatching { view.transformMatrixToGlobal(tmpMatrix) }
        var best: Rect? = null
        var bestArea = Long.MAX_VALUE
        for (pass in 0..1) {
            val rLeft = left.toFloat()
            val rTop = top.toFloat()
            val rRight = if (pass == 0) (left + width).toFloat() else width.toFloat()
            val rBottom = if (pass == 0) (top + height).toFloat() else height.toFloat()
            for (mapped in 0..1) {
                tmpRectF.set(rLeft, rTop, rRight, rBottom)
                if (mapped == 0) tmpMatrix.mapRect(tmpRectF)
                val l = tmpRectF.left.roundToInt()
                val t = tmpRectF.top.roundToInt()
                val r = tmpRectF.right.roundToInt()
                val b = tmpRectF.bottom.roundToInt()
                val w = r - l
                val h = b - t
                if (w < MIN_PILL_WIDTH_DP * density ||
                    w > displayWidth * 0.92f ||
                    h < MIN_PILL_HEIGHT_DP * density ||
                    h > EXPANDED_MIN_HEIGHT_DP * density ||
                    t > MAX_PILL_TOP_DP * density ||
                    b > MAX_PILL_BOTTOM_DP * density ||
                    l < -displayWidth * 0.1f ||
                    r > displayWidth * 1.1f
                ) {
                    continue
                }
                val area = w.toLong() * h.toLong()
                if (area < bestArea) {
                    bestArea = area
                    best = Rect(l, t, r, b)
                }
            }
        }
        return best
    }

    // ------------------------------------------------------------ animation

    private fun postMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun schedule(reason: String) {
        // 1.5.0: already-posted = return immediately. The old path
        // allocated a postMain lambda and reset lastEventMs on
        // EVERY call (layout listeners, touch MOVEs, icon events),
        // which also defeated the loop time cap.
        if (framePosted) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            lastEventMs = SystemClock.uptimeMillis()
            if (loopStartMs == 0L) loopStartMs = lastEventMs
            framePosted = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        } else {
            mainHandler.post {
                lastEventMs = SystemClock.uptimeMillis()
                if (loopStartMs == 0L) loopStartMs = lastEventMs
                if (!framePosted) {
                    framePosted = true
                    Choreographer.getInstance().postFrameCallback(frameCallback)
                }
            }
        }
    }

    private fun onFrame(frameTimeNanos: Long) {
        if (disabled) {
            if (SystemClock.uptimeMillis() < disabledUntilMs) {
                restoreImmediate()
                loopStartMs = 0L
                return
            }
            disabled = false
            if (DEBUG_DIAG) Log.i(Prefs.TAG, "three island re-armed after cooldown")
        }
        val nowMs = SystemClock.uptimeMillis()
        // 1.5.0: geometry refresh is decoupled from animation
        // frames. It runs on dirty events (bundle/settings/return/
        // layout-size/icon) or at most every GEOMETRY_REFRESH_MS
        // while the loop is running (island width animating);
        // every other frame below only integrates springs and
        // writes translationX. Touch hold freezes geometry too:
        // targets stay cached.
        val touchHeld = islandTouchActive &&
            nowMs - islandTouchDownMs < 10_000L
        // 1.5.3: while the island root is still travelling (or
        // just after a swipe release) targets step at 64ms and
        // the right cluster visibly rebounds in late steps;
        // refresh geometry at 32ms only during that window.
        val geometryIntervalMs =
            if (abs(appliedRootOffset - cachedTargetRoot) > 2f ||
                nowMs - lastTouchReleaseMs < 350L
            ) {
                GEOMETRY_REFRESH_FAST_MS
            } else {
                GEOMETRY_REFRESH_MS
            }
        // 1.5.10: dirty events (bundle/icon/slider) no longer
        // bypass the throttle entirely -- during island width
        // animation bundles arrive per frame and geometry ran
        // at 60-120Hz. Dirty means "as soon as the 32ms floor
        // allows"; keepRunning below holds the loop until it runs.
        val needGeometry = !touchHeld && !shadeShowing && (cachedSnapshot == null ||
            nowMs - lastGeometryMs >=
            if (geometryDirty || leftReconcileDirty) {
                GEOMETRY_REFRESH_FAST_MS
            } else {
                geometryIntervalMs
            })
        var root = rootRef?.get()
        if (needGeometry) {
            geometryDirty = false
            lastGeometryMs = nowMs
            root = findRoot()
            val oldRoot = rootRef?.get()
            if (root != null && oldRoot != null && root !== oldRoot &&
                appliedRootOffset != 0f
            ) {
                runCatching { applyRootOffset(oldRoot, 0f, force = true) }
                    .onFailure { Log.w(Prefs.TAG, "three island old root restore failed", it) }
                appliedRootOffset = 0f
                lastRegionRect = null
                lastMergedGroup = null
                discoveredContents = emptyList()
                discoveredForRoot = null
            }
            if (root != null) {
                if (rootRef?.get() !== root) rootRef = WeakReference(root)
                ensureRootListeners(root)
            }
            val snapshot = root?.let { collectSnapshot(it) }
            // 1.5.6: pill-count / expanded transitions re-measure
            // right bounds in the NEW state before targets are
            // computed (see lastPillCountForBounds).
            val pillCount = snapshot?.pills?.size ?: 0
            if (pillCount != lastPillCountForBounds ||
                snapshot?.expanded != lastExpandedForBounds
            ) {
                lastPillCountForBounds = pillCount
                lastExpandedForBounds = snapshot?.expanded
                cachedRightBoundsMs = 0L
            }
            cachedSnapshot = snapshot
            // 1.5.9: privacy left-move/hide only depend on the
            // island signature + privacy settings + icon events
            // (which set leftReconcileDirty). While the island
            // animates, geometry refreshes every 32-64ms but
            // the privacy state is unchanged -- re-running both
            // updates (container scans, gate checks, list
            // building) each time was pure SystemUI tax. Skip
            // until the 1.2s reconcile cadence; any signature
            // or settings change, or an icon/settings event,
            // runs them immediately. Fade timing is unchanged:
            // island appear/disappear changes the signature.
            // 1.5.10: coarse state only -- snapshot.signature
            // contains pill rects, so it changed every geometry
            // frame while the island animated and defeated the
            // skip above. Privacy depends on presence/count/
            // expanded, never on exact coordinates.
            var privacySig = (snapshot?.pills?.size ?: 0) * 31 +
                if (snapshot?.expanded == true) 1 else 0
            // 1.5.12: rawPresent also falls back to data/region
            // when no pill is counted; that bit must be in the
            // signature or pill-less island show/hide never
            // re-runs the privacy update.
            privacySig = privacySig * 31 +
                if ((lastDataSize ?: 0) >= 1 && lastRegionRect != null) 1 else 0
            privacySig = privacySig * 31 + Prefs.privacyLeftMode
            privacySig = privacySig * 31 +
                (if (Prefs.privacyLockHide) 1 else 0)
            privacySig = privacySig * 31 +
                (if (Prefs.hidePrivacyWithIsland) 1 else 0)
            privacySig = privacySig * 31 +
                (if (Prefs.privacyHideStatusBarOnly) 1 else 0)
            privacySig = privacySig * 31 +
                (if (Prefs.iosLocationArrow) 1 else 0)
            privacySig = privacySig * 31 +
                (if (Prefs.locationSuppressMode) 1 else 0)
            // 1.5.12: a pending debounced privacy state MUST
            // re-run updatePrivacyHide after the debounce --
            // the signature does not change between the two
            // calls (same island transition), so gating on it
            // alone swallowed the adoption forever and icons
            // only flipped on the next notification (device).
            // 1.5.13: pending alone re-ran both privacy updates
            // on every 32ms geometry during the debounce window;
            // only the elapsed adoption run is needed (the +100ms
            // wakeup guarantees it happens, no deadlock).
            if (leftReconcileDirty ||
                (pendingPrivacyPresent != null &&
                    nowMs - pendingPrivacySinceMs >=
                    MARGIN_STATE_DEBOUNCE_MS) ||
                privacySig != lastPrivacyGeometrySig ||
                nowMs - lastPrivacyGeometryMs >= LEFT_MOVE_RECONCILE_MS
            ) {
                lastPrivacyGeometrySig = privacySig
                lastPrivacyGeometryMs = nowMs
                runCatching { updatePrivacyLeftMove() }
                    .onFailure { Log.w(Prefs.TAG, "privacy left move update failed", it) }
                runCatching { updatePrivacyHide(snapshot) }
                    .onFailure { Log.w(Prefs.TAG, "privacy hide update failed", it) }
            }
            val targets = computeTargets(root, snapshot)
            adoptTargets(targets)
            // 1.5.21: squeeze target after privacy updates +
            // target adoption (cap uses the adopted clock base).
            updateSqueezeTarget()
            lastTargetRefreshMs = nowMs
            returnProgressDirty = false
        } else if (returnProgressDirty &&
            nowMs - lastTargetRefreshMs >= GEOMETRY_REFRESH_FAST_MS
        ) {
            // 1.5.5 lightweight target refresh for return-entry
            // progress: cached snapshot/root only, no island
            // scan, no privacy reconcile. Entry squeeze/clearance
            // still tracks the animation at 32ms cadence and the
            // springs smooth the steps.
            returnProgressDirty = false
            lastTargetRefreshMs = nowMs
            val targets = computeTargets(root, cachedSnapshot)
            adoptTargets(targets)
            // 1.5.21: cap-only refresh (entry extra squeeze
            // moved the clock base); no icon re-measure here.
            updateSqueezeTarget(measure = false)
        }
        // 1.5.42: unlock adoption for paths gate restore did
        // not cover (HyperTweak container / no own container).
        // 1.5.43: this is the real adoption point -- it runs
        // AFTER the first unlocked geometry above, so base and
        // squeeze land on the fresh targets in the same frame
        // the container is visible; no spring chase, no
        // overlap. If geometry was throttled this frame, hold
        // the squeeze and keep the flag for the geometry frame.
        if (squeezeSnapOnUnlock && !keyguardShowingNow()) {
            squeezeOffsetPx = squeezeTargetPx
            squeezeVelPxPerSec = 0f
            if (needGeometry) {
                squeezeSnapOnUnlock = false
                baseClockOffset = cachedTargetClock
                clockVelPxPerSec = 0f
                Log.i(
                    Prefs.TAG,
                    "unlock diag adoption squeeze=${squeezeOffsetPx.roundToInt()} " +
                        "held=${squeezeHeldWidthPx.roundToInt()} " +
                        "base=${baseClockOffset.roundToInt()} " +
                        "applied=${appliedClockOffset.roundToInt()} " +
                        "clockTx=${clockRef?.get()?.translationX?.roundToInt()} " +
                        "containerTx=" +
                        "${leftMoveContainerRef?.get()?.translationX?.roundToInt()}",
                )
            }
        }
        // 1.4.4 target deadband (anti-tremble, kept): refuse to
        // chase sub-1.25px target wobble.
        val targetRoot = if (abs(cachedTargetRoot - appliedRootOffset) <=
            TARGET_DEADBAND_PX
        ) appliedRootOffset else cachedTargetRoot
        val targetClock = if (abs(cachedTargetClock - baseClockOffset) <=
            TARGET_DEADBAND_PX
        ) baseClockOffset else cachedTargetClock
        val targetRight = if (abs(cachedTargetRight - baseRightOffset) <=
            TARGET_DEADBAND_PX
        ) baseRightOffset else cachedTargetRight

        val dtMs = if (lastFrameNs == 0L) 16f
            else ((frameTimeNanos - lastFrameNs) / 1_000_000f).coerceIn(1f, 64f)
        lastFrameNs = frameTimeNanos
        val instant = !ValueAnimator.areAnimatorsEnabled()
        var newRoot: Float
        var newBaseClock: Float
        var newBaseRight: Float
        if (instant) {
            newRoot = targetRoot; newBaseClock = targetClock
            newBaseRight = targetRight
            rootVelPxPerSec = 0f; clockVelPxPerSec = 0f
            rightVelPxPerSec = 0f
            squeezeOffsetPx = squeezeTargetPx
            squeezeVelPxPerSec = 0f
        } else {
            springStep(appliedRootOffset, rootVelPxPerSec, targetRoot, dtMs)
            newRoot = springX; rootVelPxPerSec = springV
            springStep(baseClockOffset, clockVelPxPerSec, targetClock, dtMs)
            newBaseClock = springX; clockVelPxPerSec = springV
            // 1.5.21 squeeze spring: same critically-damped
            // omega=20 as the clock base, velocity continuity
            // across appear/disappear reversals, no overshoot.
            // 1.5.34: while a privacy reveal runs, squeeze uses a
            // stiffer spring so the clock tracks the reveal
            // fraction instead of lagging behind the arrow.
            val revealActive = locArrowAnimator != null ||
                cloneFadeAnimators.isNotEmpty() ||
                htModeAnimators.isNotEmpty()
            if (revealActive) {
                springStep(
                    squeezeOffsetPx, squeezeVelPxPerSec,
                    squeezeTargetPx, dtMs, 900f, 60f,
                )
            } else {
                springStep(squeezeOffsetPx, squeezeVelPxPerSec, squeezeTargetPx, dtMs)
            }
            squeezeOffsetPx = springX; squeezeVelPxPerSec = springV
            // 1.5.7: right rebound was too forceful. The omega=26
            // spring (1.5.3, to fix battery lag) plus velocity
            // inherited across a one-frame target jump -- all
            // three islands swiped out at once -- flung the right
            // cluster off screen. Now: same critically-damped
            // omega=20 as the clock (normalised motion stays in
            // sync, no overshoot), a hard velocity cap, and
            // inherited velocity shed on large target jumps.
            // The 1.5.6 screen hard cap below stays as backstop.
            if (cachedDensity == 0f) {
                cachedDensity = (barRef?.get() ?: clockRef?.get()
                    ?: rightRef?.get())?.resources?.displayMetrics
                    ?.density ?: 0f
            }
            val density = if (cachedDensity > 0f) cachedDensity else 2.75f
            if (!lastTargetRightForVel.isNaN() &&
                abs(targetRight - lastTargetRightForVel) >
                RIGHT_JUMP_SHED_DP * density
            ) {
                rightVelPxPerSec *= RIGHT_JUMP_VEL_KEEP
            }
            lastTargetRightForVel = targetRight
            springStep(
                baseRightOffset, rightVelPxPerSec, targetRight, dtMs,
                RIGHT_STIFFNESS, RIGHT_DAMPING,
                RIGHT_MAX_VEL_DP_PER_SEC * density,
            )
            newBaseRight = springX; rightVelPxPerSec = springV
        }
        if (abs(targetRoot - newRoot) < 0.4f &&
            abs(rootVelPxPerSec) < 14f) { newRoot = targetRoot; rootVelPxPerSec = 0f }
        if (abs(targetClock - newBaseClock) < 0.4f &&
            abs(clockVelPxPerSec) < 14f) { newBaseClock = targetClock; clockVelPxPerSec = 0f }
        if (abs(targetRight - newBaseRight) < 0.4f &&
            abs(rightVelPxPerSec) < 14f) { newBaseRight = targetRight; rightVelPxPerSec = 0f }
        if (abs(squeezeTargetPx - squeezeOffsetPx) < 0.4f &&
            abs(squeezeVelPxPerSec) < 14f) {
            squeezeOffsetPx = squeezeTargetPx; squeezeVelPxPerSec = 0f
        }
        baseClockOffset = newBaseClock
        baseRightOffset = newBaseRight
        val newClock = newBaseClock + squeezeOffsetPx
        var newRight = newBaseRight
        // 1.5.6 hard screen cap on the APPLIED right component
        // spring velocity inherited across
        // an island hide/show target reversal can overshoot a
        // correctly clamped target and slide the battery off
        // screen for a few frames (device video). The cap uses
        // the measured content bounds (re-measured on every
        // pill-count transition above) and also pulls the
        // spring state back inside, so rebound stays smooth
        // instead of sticking at the edge.
        // 1.5.23: cap must not skip when bounds are >1s old or
        // were just invalidated by a pill-count transition
        // (cachedRightBoundsMs=0): those are exactly the
        // island-switch frames where the battery flew off
        // screen. Stale bounds still bound the right edge
        // safely; fresh measurement happens in geometry.
        cachedRightBounds?.takeIf {
            !shadeShowing && cachedRightBoundsFor === rightRef?.get()
        }?.let { bounds ->
            val bar = barRef?.get()
            if (bar != null && bar.width > 0) {
                // 1.5.9: cached bar position (see field comment);
                // the cap math itself is unchanged.
                if (needGeometry || bar.width != cachedBarWidth ||
                    nowMs - cachedBarLocMs >= 500L
                ) {
                    bar.getLocationOnScreen(tmpLoc)
                    cachedBarScreenX = tmpLoc[0]
                    cachedBarWidth = bar.width
                    cachedBarLocMs = nowMs
                }
                val density = if (cachedDensity > 0f) cachedDensity
                    else bar.resources.displayMetrics.density
                val minMargin = CLOCK_MIN_MARGIN_DP * density
                val maxRight = cachedBarScreenX + bar.width - minMargin - bounds.right
                val minRight = cachedBarScreenX + minMargin - bounds.left
                if (newRight > maxRight) {
                    newRight = maxRight
                    if (baseRightOffset > maxRight) {
                        baseRightOffset = maxRight
                    }
                    if (rightVelPxPerSec > 0f) rightVelPxPerSec = 0f
                } else if (newRight < minRight && minRight <= maxRight) {
                    newRight = minRight
                    if (baseRightOffset < minRight) {
                        baseRightOffset = minRight
                    }
                    if (rightVelPxPerSec < 0f) rightVelPxPerSec = 0f
                }
            }
        }

        val rootSettled = newRoot == targetRoot
        if (root != null) {
            applyRootOffset(root, newRoot, force = rootSettled)
        } else {
            appliedRootOffset = 0f
        }
        val clock = clockRef?.get()
        if (clock != null) {
            applyClockOffset(clock, newClock)
        } else {
            appliedClockOffset = 0f; baseClockOffset = 0f
            // Target kept: spring re-travels when a clock returns,
            // same as the base component above.
            squeezeOffsetPx = 0f; squeezeVelPxPerSec = 0f
        }
        syncLeftMoveTranslation()
        // 1.5.9: no per-frame clone tint. HyperTweak's left
        // move does zero per-frame work (event sync + 1.5s
        // ticker); inversion reaches our clones via the dark
        // receiver, the clock setTextColor hook, and the 1.2s
        // reconcile -- all event-driven.
        val right = rightRef?.get()
        if (right != null) {
            applyRightOffset(right, newRight)
        } else {
            appliedRightOffset = 0f; baseRightOffset = 0f
        }

        if (DEBUG_DIAG) {
            var signature = cachedSnapshot?.signature ?: 0x5eed
            signature = signature * 31 + targetRoot.roundToInt() / 4
            signature = signature * 31 + targetClock.roundToInt() / 4
            signature = signature * 31 + targetRight.roundToInt() / 4
            if (signature != lastLoggedSignature &&
                nowMs - lastIslandLogMs >= ISLAND_LOG_MIN_MS
            ) {
                lastLoggedSignature = signature
                lastIslandLogMs = nowMs
                Log.i(
                    Prefs.TAG,
                    "three island sig=$signature tRoot=${targetRoot.roundToInt()} " +
                        "tClock=${targetClock.roundToInt()} " +
                        "tRight=${targetRight.roundToInt()} " +
                        "appliedRoot=${appliedRootOffset.roundToInt()} " +
                        "windowOffset=$appliedWindowOffsetPx " +
                        "touch=$islandTouchActive",
                )
            }
        }
        // 1.5.23 review: settled must check APPLIED, not only
        // spring state -- a swapped/clamped/externally-moved
        // view otherwise reads settled at the wrong position
        // and the loop stops forever.
        val settled = appliedRootOffset == targetRoot &&
            baseClockOffset == targetClock && baseRightOffset == targetRight &&
            squeezeOffsetPx == squeezeTargetPx &&
            abs(appliedRightOffset - baseRightOffset) < 0.5f &&
            abs(appliedClockOffset - (baseClockOffset + squeezeOffsetPx)) < 0.5f
        if (settled) stableFrames++ else stableFrames = 0
        val loopAgeMs = if (loopStartMs == 0L) 0L else nowMs - loopStartMs
        // 1.5.22 review: dirty geometry must not spin the loop
        // while shade/touch-hold blocks geometry (close/release
        // re-schedules, dirty retained); returnProgressDirty
        // must keep it alive or the entry tail refresh is lost.
        // 1.5.45: keep frames running through the post-unlock
        // guard so applyClockOffset re-asserts the landed
        // offset every frame against keyguard-exit writes;
        // bounded by UNLOCK_GUARD_MS, then zero wakeup again.
        val unlockGuardActive = nowMs < unlockGuardUntilMs
        if (!unlockGuardActive && !unlockGuardLogged) {
            unlockGuardLogged = true
            Log.i(
                Prefs.TAG,
                "unlock diag guard end applied=" +
                    "${appliedClockOffset.roundToInt()} " +
                    "clockTx=${clock?.translationX?.roundToInt()} " +
                    "containerTx=" +
                    "${leftMoveContainerRef?.get()?.translationX?.roundToInt()}",
            )
        }
        val keepRunning = unlockGuardActive ||
            (!shadeShowing && !touchHeld &&
            (geometryDirty || leftReconcileDirty ||
                pendingMarginState != -1)) ||
            returnProgressDirty ||
            !settled || stableFrames < STABLE_FRAMES
        if (keepRunning && loopAgeMs < MAX_LOOP_MS) {
            framePosted = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        } else {
            if (!settled) {
                // Safety land exactly on target rather than running
                // frames indefinitely.
                if (root != null) applyRootOffset(root, targetRoot, force = true)
                baseClockOffset = targetClock
                // 1.5.23: safety land obeys the same screen cap
                // as the frame path (cached target may predate
                // a bounds change).
                baseRightOffset = cappedRightOffset(targetRight)
                squeezeOffsetPx = squeezeTargetPx
                squeezeVelPxPerSec = 0f
                clock?.let {
                    applyClockOffset(
                        it,
                        targetClock + squeezeOffsetPx,
                    )
                }
                syncLeftMoveTranslation()
                right?.let { applyRightOffset(it, baseRightOffset) }
            }
            loopStartMs = 0L
            lastFrameNs = 0L
        }
    }

    /**
     * 1.5.13: refuse sub-1.5px target steps. Geometry refreshes
     * during island animation produced slightly different
     * targets each cycle (pill rects mid-animation, window
     * commit quantisation); springs chasing every step read as
     * judder. Cumulative real changes still exceed the band
     * against the cached target and adopt whole.
     */
    /** Screen-cap a right offset against measured content bounds. */
    private fun cappedRightOffset(offset: Float): Float {
        val bounds = cachedRightBounds ?: return offset
        if (cachedRightBoundsFor !== rightRef?.get()) return offset
        val bar = barRef?.get() ?: return offset
        if (bar.width <= 0) return offset
        bar.getLocationOnScreen(tmpLoc)
        val density = if (cachedDensity > 0f) cachedDensity
            else bar.resources.displayMetrics.density
        val minMargin = CLOCK_MIN_MARGIN_DP * density
        val maxRight = tmpLoc[0] + bar.width - minMargin - bounds.right
        val minRight = tmpLoc[0] + minMargin - bounds.left
        return if (minRight <= maxRight) offset.coerceIn(minRight, maxRight)
        else min(offset, maxRight)
    }

    private fun adoptTargets(targets: Targets) {
        // 1.5.31: per-component deadband. All-or-nothing adoption
        // let a moving clock/root target drag a sub-1.5px right
        // target step in every 64ms geometry cycle; the right
        // spring chased morph-rect noise in steps (dead/jumpy).
        if (abs(targets.root - cachedTargetRoot) > 1.5f) {
            cachedTargetRoot = targets.root
        }
        if (abs(targets.clock - cachedTargetClock) > 1.5f) {
            cachedTargetClock = targets.clock
        }
        if (abs(targets.right - cachedTargetRight) > 1.5f) {
            cachedTargetRight = targets.right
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
    private fun debouncedMarginState(rawState: Int, force: Boolean = false): Int {
        if (!marginStateInit || force) {
            // 1.5.23: force = island definitively gone (no
            // pills, data<1). Adopt NONE at once instead of
            // debouncing: a lost/coalesced wakeup left the
            // right cluster resting at the single/multi margin
            // after a long island disappeared (device).
            marginStateInit = true
            marginState = rawState
            pendingMarginState = -1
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
                { geometryDirty = true; schedule("margin-state") },
                MARGIN_STATE_DEBOUNCE_MS + 20L,
            )
        } else if (now - pendingMarginSinceMs >= MARGIN_STATE_DEBOUNCE_MS) {
            marginState = rawState
            pendingMarginState = -1
            if (DEBUG_DIAG) Log.i(Prefs.TAG, "three island margin state=$marginState")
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
    // 1.5.12: drawn island offset is the COMMITTED window px
    // (commits quantise to >=2px/32ms), not the float spring
    // value. Recovering native bounds with the float fed a
    // 1-2px limit cycle: target biased by the uncommitted
    // remainder, spring chased it, window committed, next
    // geometry biased back. Translation fallback draws the
    // float exactly, so use it there.
    private fun effectiveRootOffsetPx(): Int =
        if (windowMoveFailed) appliedRootOffset.roundToInt()
        else appliedWindowOffsetPx

    private fun computeTargets(root: FrameLayout?, snapshot: Snapshot?): Targets {
        // 1.3.2 touch hold: freeze at applied offsets during an
        // island gesture (10s timeout guards a lost UP).
        if (islandTouchActive &&
            SystemClock.uptimeMillis() - islandTouchDownMs < 10_000L
        ) {
            // Freeze base offsets during the gesture.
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
            // 1.5.13: was re-posted on every geometry run while
            // flickering -- a pile of delayed wakeups each forcing
            // geometry. One outstanding wakeup is enough.
            if (!holdWakeupPosted) {
                holdWakeupPosted = true
                mainHandler.postDelayed(
                    {
                        holdWakeupPosted = false
                        geometryDirty = true
                        schedule("geometry-hold-release")
                    },
                    GEOMETRY_HOLD_MS + 20L,
                )
            }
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
            (lastDataSize ?: 0) >= 2 && lastRegionRect != null &&
                multiSignalFresh() -> Prefs.MARGIN_STATE_MULTI
            else -> Prefs.MARGIN_STATE_NONE
        }
        // 1.5.23 review: data/region corroborate MULTI only
        // while fresh (2.5s). After a long island disappears
        // data can stay >=2 with a stale region and pinned the
        // right cluster at the multi margin (~70px left of the
        // set margin, device). One coalesced wakeup re-runs
        // geometry at expiry so the correction is not passive.
        if (snapshot != null && snapshot.pills.size >= 2) {
            lastMultiPillAtMs = SystemClock.uptimeMillis()
        }
        if (snapshot != null && snapshot.pills.size < 2 &&
            (lastDataSize ?: 0) >= 2 && lastRegionRect != null &&
            multiSignalFresh() && !multiExpiryWakeupPosted
        ) {
            multiExpiryWakeupPosted = true
            mainHandler.postDelayed(
                {
                    multiExpiryWakeupPosted = false
                    geometryDirty = true
                    schedule("multi-signal-expiry")
                },
                2_600L,
            )
        }
        // 1.5.30: no counted pill = no island for MARGIN state,
        // immediately. Stale data>=2/region kept the multi margin
        // after the island left, so the no-island right-margin
        // slider appeared to do nothing (user 2026-12-24). Region
        // fallback geometry below still uses fresh signals.
        val islandGone = snapshot != null && snapshot.pills.isEmpty()
        val state = debouncedMarginState(
            if (islandGone) Prefs.MARGIN_STATE_NONE else rawState,
            force = islandGone,
        )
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
            if ((lastDataSize ?: 0) < 2 || !multiSignalFresh()) return zero
            usedFallbackRegion = true
            Rect(region).apply { offset(effectiveRootOffsetPx(), 0) }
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
            offset(-effectiveRootOffsetPx(), 0)
        }
        var regionMerged = false
        val region = lastRegionRect
        if (!usedFallbackRegion && region != null &&
            (snapshot.pills.size >= 2 ||
                ((lastDataSize ?: 0) >= 2 && multiSignalFresh()))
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
        // 1.5.30: do not early-return past right avoidance just
        // because side-centring is off (single island + three-
        // island-centre only previously returned zero here).
        if (!islandCentering && !Prefs.islandSideCenter && !expandedAvoid &&
            snapshot.pills.isEmpty()
        ) {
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
        bar.getLocationOnScreen(tmpLoc)
        val barLeft = tmpLoc[0].toFloat()
        val barRight = barLeft + bar.width
        clock.getLocationOnScreen(tmpLoc2)
        val clockLoc = tmpLoc2
        // 1.4.4: native layout positions are whole pixels; round
        // the recovered native edge so integer screen coords
        // minus our fractional offset cannot flip it by 1px and
        // feed the tremble limit cycle (see onFrame deadband).
        val clockLeft0 = (clockLoc[0] - appliedClockOffset).roundToInt().toFloat()
        val clockRight0 = clockLeft0 + clock.width
        val rtl = bar.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val progress = returnProgress.coerceIn(0f, 1f)
        val gap = ISLAND_CLOCK_GAP_DP * density
        // 1.5.22: island window is NEVER moved (user accepted
        // dropping strict centering after 1.5.21 true-move broke
        // triple-island reveal on device). desiredRoot stays 0,
        // so the plugin keeps full control of gesture/expand and
        // triple island triggers exactly as in 1.5.13. Sides
        // avoid the group's REAL drawn edges: group is native
        // bounds and, with the window untouched, native == drawn.
        // (1.5.13/1.5.21 avoided phantom edges offset by the
        // believed root shift: right cluster centred against a
        // phantom right edge, battery pushed off screen on
        // island->none, signal/5G squeezed out in dual state --
        // 2026-12-21 device video, cluster right edge 1150px of
        // 1156 no-island vs 1010-1034 resting.)
        val desiredRoot = 0f
        val avoidLeft = group.left.toFloat()
        val avoidRight = group.right.toFloat()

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
        } else if ((islandCentering || expandedAvoid) && rtl) {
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
        // 1.5.30: right avoidance runs whenever an island is
        // present, regardless of the side-centre toggle -- gating
        // it on islandSideCenter left dual/triple islands covering
        // signal/battery with no adaptive margin (user 2026-12-24).
        // Single-island gap-centring still requires the toggle;
        // otherwise rest at set margin + avoidance push.
        if (!snapshot.expanded) {
            val bounds = rightContentBounds(bar, forceFresh = multiIsland)
            if (bounds != null) {
                rightShift = if (multiIsland) {
                    // 1.5.22: multi-island right cluster RESTS at
                    // the user's set margin (zero.right), never
                    // gap-centred. Gap-centring against bounds
                    // measured while the system had signal/5G
                    // hidden centred a battery-only cluster and
                    // kept 5GA squeezed out though the gap had
                    // room; and the dual->none target jump flung
                    // the cluster off the right edge. Resting at
                    // the margin keeps native signal/5GA/battery
                    // width, and island->none only animates the
                    // small multi->none margin delta, landing
                    // exactly on the set margin. Only a real
                    // overlap with the drawn island edge pushes
                    // the cluster aside, hard-clamped below.
                    if (!rtl) {
                        max(zero.right, avoidRight + gap - bounds.left)
                    } else {
                        min(zero.right, avoidLeft - gap - bounds.right)
                    }
                } else if (!Prefs.islandSideCenter) {
                    if (!rtl) {
                        max(zero.right, avoidRight + gap - bounds.left)
                    } else {
                        min(zero.right, avoidLeft - gap - bounds.right)
                    }
                } else if (!rtl) {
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
                // 1.5.23: never target beyond the user's set
                // margin. Bounds measured mid-morph (signal/5G
                // still visible, cache 250ms) made the multi
                // push formula shove the cluster ~+94px to the
                // screen edge for ~0.25s on none->dual (device
                // video right edge 1127-1155 of 1156, resting
                // 1046). Resting at the margin keeps battery
                // fully visible and 5GA in native width; the
                // island may briefly overlap, never fly out.
                // 1.5.29: the 1.5.23 cap pinned the target AT
                // zero.right (multi formula max(zero, avoid)
                // then min(..., zero) == zero always), so the
                // cluster was written dead -- it never moved
                // with the island (user 2026-12-24). Allow the
                // avoidance push to travel from the set margin
                // toward native (0) as the island grows, and
                // fall back to the margin as it shrinks/gone;
                // never beyond native, so the 1.5.23 fly-out
                // (target past native on stale bounds) cannot
                // recur. Hard screen clamp below still applies.
                rightShift = if (!rtl) {
                    min(rightShift, 0f)
                } else {
                    max(rightShift, 0f)
                }
                // 1.5.6 final hard clamp, both edges, applied
                // last so no earlier max() (island avoidance)
                // can push content off screen: when the island
                // group is too wide for the remaining gap, the
                // right cluster stays on screen and the island
                // overlaps it briefly instead of the battery
                // sliding out. Right edge wins if bounds are
                // wider than the bar.
                val minMargin = CLOCK_MIN_MARGIN_DP * density
                val maxShift = barRight - minMargin - bounds.right
                val minShift = barLeft + minMargin - bounds.left
                rightShift = if (minShift <= maxShift) {
                    rightShift.coerceIn(minShift, maxShift)
                } else {
                    min(rightShift, maxShift)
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
    private fun rightContentBounds(bar: View, forceFresh: Boolean = false): RectF? {
        val container = rightRef?.get() as? ViewGroup ?: return null
        if (!container.isAttachedToWindow) return null
        // 1.4.9: native bounds are stable between layout/icon
        // changes; refresh at most every 250ms instead of a full
        // leaf traversal + location reads every animation frame.
        val nowMs = SystemClock.uptimeMillis()
        cachedRightBounds?.let { cached ->
            // 1.5.3: was 1000ms (comment said 250) -- signal/4G
            // content width changes during dual-island swipes
            // left the right target computed for stale bounds,
            // then jumping when the cache expired: battery
            // rebound half a beat late, dots overlapping 4G.
            if (!forceFresh && cachedRightBoundsFor === container &&
                nowMs - cachedRightBoundsMs < 250L
            ) return cached
        }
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
            view.getLocationOnScreen(tmpLoc)
            left = min(left, tmpLoc[0] - appliedRightOffset)
            right = max(right, tmpLoc[0] + view.width - appliedRightOffset)
        }
        for (i in 0 until container.childCount) visit(container.getChildAt(i), 0)
        if (left == Float.MAX_VALUE || right <= left) return null
        // 1.4.4: round recovered native bounds to whole pixels
        // (same anti-tremble feedback break as the clock edge).
        // 1.5.30: reserve full cluster width (see field comment):
        // effective left = right - widest seen, so avoidance
        // pushes far enough for signal/5G to reappear uncovered.
        val width = right - left
        if (width > maxRightContentWidth) maxRightContentWidth = width
        // 1.5.31: bounds carry the ACTUAL left edge. The reserved
        // full-width left (right - maxRightContentWidth) is only
        // for avoidance push math; feeding it to the frame hard
        // cap made minRight yank the spring state sideways in
        // one frame when the reserve was wider than reality.
        val bounds = RectF(
            left.roundToInt().toFloat(), 0f,
            right.roundToInt().toFloat(), 0f,
        )
        cachedRightBounds = bounds
        cachedRightBoundsMs = nowMs
        cachedRightBoundsFor = container
        return bounds
    }

    private fun findByIdName(bar: View, name: String): View? {
        // getIdentifier is a resource-table scan; cache per name.
        val id = idNameCache.getOrPut(name) {
            runCatching {
                bar.resources.getIdentifier(name, "id", "com.android.systemui")
            }.getOrDefault(0)
        }
        return if (id != 0) bar.findViewById<View>(id) else null
    }

    // -------------------------------------------------------------- applying

    private fun applyRootOffset(root: FrameLayout, offset: Float, force: Boolean = false) {
        if (!root.isAttachedToWindow) {
            appliedRootOffset = 0f
            appliedWindowOffsetPx = 0
            return
        }
        // 1.5.22: desiredRoot is always 0 and the island window
        // is never touched -- no baseline capture, no drift
        // write-back, no updateViewLayout. The plugin may change
        // lp.x/gravity/width for expand/reveal/gesture and we
        // must not revert it a frame later (review P2-1). Only
        // a legacy non-zero applied offset (in-process upgrade
        // from a window-moving build) falls through once to
        // restore the captured baseline.
        if (offset.roundToInt() == 0 && appliedWindowOffsetPx == 0) {
            appliedRootOffset = 0f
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
        // 1.5.0: updateViewLayout is a WindowManager relayout of
        // the whole island window (IPC + island tree layout) --
        // committing it for every 1px spring step was a prime
        // jank source. Commit at >=2px steps or 32ms cadence;
        // force (settled/restore/touch-down) always lands exact.
        val commitNowMs = SystemClock.uptimeMillis()
        val windowDrift = lp.gravity != desiredGravity ||
            lp.width != desiredWidth
        val commitDue = force || windowDrift ||
            abs(offsetPx - appliedWindowOffsetPx) >= WINDOW_COMMIT_MIN_PX ||
            commitNowMs - lastWindowCommitMs >= WINDOW_COMMIT_MIN_MS
        if (commitDue && (lp.x != desiredX || windowDrift)) {
            lastWindowCommitMs = commitNowMs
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
        if (commitDue) appliedWindowOffsetPx = offsetPx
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
        // 1.5.45: during the post-unlock guard, external clock
        // writes are the keyguard-exit animation, not a new
        // baseline -- adopting them cemented the icon/clock
        // overlap (device 1.5.44). Freeze the baseline and
        // force baseline+offset below.
        val unlockGuard = SystemClock.uptimeMillis() <
            unlockGuardUntilMs
        if (!unlockGuard &&
            abs(current - expected) > 1f && !shadeShowing
        ) {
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
        // tweaks) are preserved and restored exactly. The write
        // stays RELATIVE (current - applied + offset): 1.5.4's
        // absolute-baseline variant broke the right margin and
        // was rolled back, do not reintroduce it.
        // 1.5.6 baseline re-sample: if an external writer (system
        // island hide/show animation, another module) moved the
        // cluster since our last write, the bounds recovered by
        // subtracting only our component are stale by that delta
        // and the clamp lets the battery slide off screen when
        // the external delta reverts. Detect the drift, adopt
        // the new baseline for tracking, and force a bounds
        // re-measure + target recompute next geometry cycle;
        // the spring then rebounds smoothly to the corrected
        // target instead of sticking out.
        if (!rightBaselineInit) {
            rightBaseline = right.translationX - appliedRightOffset
            rightBaselineInit = true
        } else {
            val expected = rightBaseline + appliedRightOffset
            if (abs(right.translationX - expected) > 1f &&
                !shadeShowing
            ) {
                rightBaseline = right.translationX - appliedRightOffset
                cachedRightBoundsMs = 0L
                geometryDirty = true
                schedule("right-baseline-drift")
            }
        }
        val desired = right.translationX - appliedRightOffset + offset
        if (abs(right.translationX - desired) > 0.01f) {
            right.translationX = desired
        }
        appliedRightOffset = offset
    }

    private fun restoreImmediate() {
        // 1.5.32 fail-open: never leave HT mode icons hidden.
        restoreHtModeViews()
        baseClockOffset = 0f
        baseRightOffset = 0f
        // 1.5.21 fail-open: squeeze fully released, including
        // the component written to HyperTweak's container.
        squeezeOffsetPx = 0f
        squeezeTargetPx = 0f
        squeezeVelPxPerSec = 0f
        squeezeHeldWidthPx = 0f
        for (container in cachedPrivacyContainers) {
            if (container.tag == LEFT_CONTAINER_TAG &&
                container.translationX != 0f
            ) {
                container.translationX = 0f
            }
        }
        rootRef?.get()?.let { root ->
            runCatching { applyRootOffset(root, 0f, force = true) }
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
        runCatching { teardownLeftMove() }
            .onFailure { Log.w(Prefs.TAG, "privacy left move restore failed", it) }
    }


    // ------------------------------------------- privacy icon left-move

    /**
     * 1.4.7 privacy-icon left-move, clone mechanism adapted from
     * HyperTweak (TakeKazeX/HyperTweak, GPL-3.0; this module is
     * also GPL-3.0, attribution kept here and in README/About):
     * the native icon views are NOT moved. For each selected
     * slot a fresh StatusBarIconView clone is rendered in our
     * container right after the clock (payload mirrored from the
     * native view, layout params copied, dark-tint receiver
     * registered), and the right-cluster originals are hidden by
     * appending the migrated slots to the icon manager's block
     * list -- the system's own icon_blacklist behaviour.
     *
     * Why 1.4.5/1.4.6 failed the hidden alarm: reparenting the
     * native view out of system_icons bypassed the block-list
     * hiding (blocked holders are simply not measured there;
     * the view itself stays VISIBLE with real size), so checking
     * visibility/alpha/width could never see the hiding.
     *
     * System-hidden guarantee (our addition on top of the
     * adapted mechanism): the pristine system block list is
     * remembered on every setBlockList emission, and a clone is
     * shown only when the native icon is logically visible
     * (isIconVisible) AND its slot is not in the pristine list.
     * A user-hidden alarm_clock therefore never renders beside
     * the clock, while our own appended slots only hide the
     * right-cluster originals.
     *
     * The container keeps the 1.4.5 displacement contract: its
     * translationX is written the clock's exact component every
     * frame (squeeze/margins), and the custom
     * privacy-icon margin slider (-8..24dp) is the container's
     * marginStart, applied live. Island hide fades the whole
     * container exactly like before. Reconcile is throttled
     * (300ms on the frame path) and re-armed by icon-manager
     * events (onIconAdded/onSetIcon/onRemoveIcon/setBlockList),
     * never by a polling timer; clone sync is idempotent.
     * Switch off / yield
     * to HyperTweak / failure: clones removed and the pristine
     * block list re-applied, so right-cluster icons return.
     * Default off; settings copy tells the user to disable
     * HyperTweak/米客 left-move first, and a populated
     * HyperTweak container makes us yield instead of fighting.
     */
    /** Keyguard clones render only in HOME_LOCK with lock-hide off. */
    private fun kgClonesActive(): Boolean =
        Prefs.privacyLeftMode == Prefs.LEFT_MODE_HOME_LOCK &&
            !Prefs.privacyLockHide

    /**
     * 1.5.3 keyguard-showing signal, adapted from HyperTweak
     * LeftContainerHooker.keyguardShowing (GPL-3.0):
     * KeyguardManager.isKeyguardLocked, plus a shown keyguard
     * status-bar root as belt-and-braces for insecure (swipe)
     * locks where isKeyguardLocked may read false. Cached
     * 500ms: isKeyguardLocked is a binder call and must never
     * ride the animation frame path; lock/unlock transitions
     * force-refresh through the visibility/attach hooks.
     */
    private fun keyguardShowingNow(forceRefresh: Boolean = false): Boolean {
        val nowMs = SystemClock.uptimeMillis()
        if (!forceRefresh && nowMs - cachedKeyguardShowingMs < 500L) {
            return cachedKeyguardShowing
        }
        cachedKeyguardShowingMs = nowMs
        val locked = runCatching {
            val manager = keyguardManagerRef?.get() ?: run {
                val context = barRef?.get()?.context
                    ?: clockRef?.get()?.context
                    ?: kgRootRefs.firstNotNullOfOrNull { it.get() }?.context
                val found = context?.getSystemService(
                    Context.KEYGUARD_SERVICE,
                ) as? KeyguardManager
                if (found != null) {
                    keyguardManagerRef = WeakReference(found)
                }
                found
            }
            manager?.isKeyguardLocked == true ||
                manager?.isDeviceLocked == true
        }.getOrDefault(false)
        val kgShown = kgRootRefs.any { ref ->
            val root = ref.get()
            root != null && root.visibility == View.VISIBLE &&
                root.isShown &&
                root.windowVisibility == View.VISIBLE
        }
        cachedKeyguardShowing = locked || kgShown
        return cachedKeyguardShowing
    }

    /**
     * 1.5.3 strong fix: while the keyguard is showing, the MAIN
     * clone container (phone status-bar tree) is GONE so it can
     * never show through the transparent keyguard bar or in
     * AOD; on unlock it is restored exactly. Only our own
     * container is touched; island-hide alpha is independent.
     * Event-driven (visibility/attach/settings/icon/reconcile),
     * never on the animation frame path.
     */
    private fun ensureUnlockReceiver(context: Context?) {
        if (unlockReceiverRegistered || context == null) return
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            context.registerReceiver(unlockReceiver, filter, null, mainHandler)
            unlockReceiverRegistered = true
            Log.i(Prefs.TAG, "unlock diag receiver registered")
        }.onFailure {
            Log.w(Prefs.TAG, "unlock receiver register failed", it)
        }
    }

    private fun onUnlockSignal(reason: String) {
        squeezeSnapOnUnlock = true
        // 1.5.45: arm the post-unlock clock guard (see field).
        unlockGuardUntilMs =
            SystemClock.uptimeMillis() + UNLOCK_GUARD_MS
        unlockGuardLogged = false
        cachedKeyguardShowingMs = 0L
        Log.i(
            Prefs.TAG,
            "unlock diag $reason squeezeTarget=${squeezeTargetPx.roundToInt()} " +
                "squeeze=${squeezeOffsetPx.roundToInt()} " +
                "held=${squeezeHeldWidthPx.roundToInt()} " +
                "base=${baseClockOffset.roundToInt()} " +
                "applied=${appliedClockOffset.roundToInt()} " +
                "clockTx=${clockRef?.get()?.translationX?.roundToInt()} " +
                "containerVis=${leftMoveContainerRef?.get()?.visibility}",
        )
        applyMainContainerKeyguardGate(reason)
        leftReconcileDirty = true
        geometryDirty = true
        schedule("unlock-$reason")
    }

    private fun applyMainContainerKeyguardGate(reason: String) {
        val container = leftMoveContainerRef?.get()
            ?: findPrivacyContainers()
                .firstOrNull { it.tag == OWN_LEFT_CONTAINER_TAG }
            ?: return
        if (keyguardShowingNow()) {
            squeezeSnapOnUnlock = true
            if (container.visibility != View.GONE) {
                container.visibility = View.GONE
                mainContainerKeyguardHidden = true
                Log.i(
                    Prefs.TAG,
                    "privacy left move main container GONE " +
                        "(keyguard showing, $reason)",
                )
                dumpLockState("gate-hide-$reason")
            } else {
                mainContainerKeyguardHidden = true
            }
        } else if (mainContainerKeyguardHidden || squeezeSnapOnUnlock) {
            // 1.5.44: also pre-land when the gate never hid the
            // container (visibility hook missed the lock), as
            // long as an unlock snap is armed.
            mainContainerKeyguardHidden = false
            // 1.5.42: land squeeze BEFORE container shows, so
            // first unlocked frame never overlaps clock/icon.
            // 1.5.43: do NOT clear squeezeSnapOnUnlock here --
            // device still overlapped: gate pre-land used the
            // stale lock-time base/target, then the first
            // unlocked geometry re-aimed base+squeeze and the
            // springs chased for ~0.5s with the container
            // already visible. The flag now survives until
            // onFrame has run that first geometry, where base
            // and squeeze adopt the fresh targets together.
            squeezeOffsetPx = squeezeTargetPx
            squeezeVelPxPerSec = 0f
            clockRef?.get()?.let {
                runCatching {
                    applyClockOffset(it, baseClockOffset + squeezeOffsetPx)
                }
            }
            syncLeftMoveTranslation()
            Log.i(
                Prefs.TAG,
                "unlock diag gate pre-land $reason " +
                    "squeeze=${squeezeOffsetPx.roundToInt()} " +
                    "applied=${appliedClockOffset.roundToInt()} " +
                    "clockTx=${clockRef?.get()?.translationX?.roundToInt()} " +
                    "containerTx=${container.translationX.roundToInt()} " +
                    "containerVis=${container.visibility}",
            )
            if (Prefs.privacyLeftMove &&
                container.visibility == View.GONE
            ) {
                container.visibility = View.VISIBLE
                Log.i(
                    Prefs.TAG,
                    "privacy left move main container restored " +
                        "(keyguard gone, $reason)",
                )
            }
            leftReconcileDirty = true
            dumpLockState("gate-restore-$reason")
        }
    }

    /**
     * 1.5.3 diagnostic: one throttled log line naming where
     * every clone container/icon actually lives (tree, tag,
     * class, visibility, alpha, slot, screen position) plus
     * the keyguard signals, so the next device log separates
     * main-bar show-through from a keyguard-tree residue.
     * Event-driven only; identical state within 1s is skipped.
     */
    private fun dumpLockState(reason: String) {
        // 1.5.5: diagnostics default off. In 1.5.3 this ran
        // ungated on visibility/settings/icon events -- keyguard
        // tree scans + string building in SystemUI, a direct
        // smoothness tax (gated in the rolled-back 1.5.4; only
        // this gate is reapplied, not its shade/right changes).
        if (!DEBUG_DIAG) return
        runCatching {
            val nowMs = SystemClock.uptimeMillis()
            val main = leftMoveContainerRef?.get()
            val roots = kgRootRefs.mapNotNull { it.get() }
            val sig = "$reason|${keyguardShowingNow()}|" +
                "${main?.visibility}|${main?.alpha}|" +
                roots.joinToString(",") {
                    "${it.visibility}/${it.isShown}"
                }
            if (sig == lastLockDumpSig &&
                nowMs - lastLockDumpMs < 1000L
            ) {
                return
            }
            lastLockDumpSig = sig
            lastLockDumpMs = nowMs
            val loc = IntArray(2)
            fun describe(view: View?): String {
                if (view == null) return "null"
                view.getLocationOnScreen(loc)
                return "${view.javaClass.simpleName}" +
                    "[tag=${view.tag} vis=${view.visibility} " +
                    "alpha=${view.alpha} shown=${view.isShown} " +
                    "attached=${view.isAttachedToWindow} " +
                    "loc=${loc[0]},${loc[1]} " +
                    "parent=${(view.parent as? View)?.javaClass?.simpleName}]"
            }
            val kgOwn = mutableListOf<View>()
            val kgLeftIcons = mutableListOf<View>()
            val selected = Prefs.selectedLeftSlots().toSet()
            for (root in roots) {
                collectByTag(root, OWN_LEFT_CONTAINER_TAG, 0, kgOwn)
                if (selected.isNotEmpty()) {
                    collectKgLeftIcons(
                        root, kgRightRef?.get(), selected, 0,
                        kgLeftIcons,
                    )
                }
            }
            Log.i(
                Prefs.TAG,
                "lock dump reason=$reason " +
                    "keyguardShowing=${keyguardShowingNow()} " +
                    "mode=${Prefs.privacyLeftMode} " +
                    "lockHide=${Prefs.privacyLockHide} " +
                    "leftMove=${Prefs.privacyLeftMove} " +
                    "mainContainer=${describe(main)} " +
                    "mainSlots=${main?.let { privacyContainerSlots(it) }} " +
                    "clock=${describe(clockRef?.get())} " +
                    "bar=${describe(barRef?.get())} " +
                    "kgRoots=${roots.map { describe(it) }} " +
                    "kgOwnContainers=${kgOwn.map { describe(it) }} " +
                    "kgLeftIcons=${kgLeftIcons.map {
                        "${slotOf(it)}:${describe(it)}"
                    }} " +
                    "kgFrame=${describe(kgFrameRef?.get())} " +
                    "kgManager=${kgManagerRef?.get() != null} " +
                    "kgClones=${kgClones.keys.sorted()}",
            )
        }.onFailure { Log.w(Prefs.TAG, "lock dump failed", it) }
    }

    /**
     * 1.5.3: lock/unlock transitions toggle the keyguard (and
     * phone) status-bar visibility; observe exactly those two
     * classes so the main-container gate reacts immediately,
     * including AOD entry/exit. Fast path is two class-name
     * compares; setVisibility is not a per-frame call.
     */
    private fun hookKeyguardVisibility() {
        val method = View::class.java.getDeclaredMethod(
            "setVisibility", Int::class.javaPrimitiveType,
        )
        hook(method) { chain ->
            val result = chain.proceed()
            val view = chain.thisObject as? View
            val name = view?.javaClass?.name
            if (name == SHADE_WINDOW_CLASS && view != null) {
                val showing = view.visibility == View.VISIBLE
                if (showing != shadeShowing) {
                    shadeShowing = showing
                    if (!showing) {
                        // Close: one geometry refresh so the clock
                        // lands exactly on its margin target.
                        geometryDirty = true
                        postMain { schedule("shade-close") }
                    }
                }
                return@hook result
            }
            // 1.5.10: fast gate -- this hook is on every
            // setVisibility in SystemUI; skip class-name work
            // when neither left-move nor lock-hide is active.
            if (!Prefs.privacyLeftMove && !Prefs.privacyLockHide) {
                return@hook result
            }
            if (name == KEYGUARD_VIEW_CLASS ||
                name == STATUS_BAR_CLASS
            ) {
                postMain {
                    runCatching {
                        cachedKeyguardShowingMs = 0L
                        applyMainContainerKeyguardGate("visibility")
                        if (!kgClonesActive()) {
                            sweepKeyguardOrphans(force = true)
                        }
                        if (!keyguardShowingNow()) {
                            leftReconcileDirty = true
                            geometryDirty = true
                            schedule("kg-unlock")
                        }
                        dumpLockState("visibility-$name")
                    }.onFailure {
                        Log.w(Prefs.TAG, "keyguard gate failed", it)
                    }
                }
            }
            result
        }
    }

    /**
     * Desired keyguard block list (1.5.1): lock-hide on blocks
     * every selected slot (right originals hidden, clones swept
     * by the caller) in ANY scope incl. OFF; lock-hide off keeps
     * the pre-1.5.1 rule (HOME_LOCK blocks cloned slots only,
     * other scopes pristine/native).
     */
    private fun desiredKgBlockList(): List<String>? {
        val pristine = kgPristineBlockList ?: return null
        return when {
            Prefs.privacyLockHide -> {
                val merged = LinkedHashSet(pristine)
                merged.addAll(Prefs.selectedLeftSlots())
                merged.toList()
            }
            kgClonesActive() -> mergedBlockList(pristine, kgClones, true)
            else -> pristine
        }
    }

    private fun kgBlockSignature(): Int {
        var sig = Prefs.privacyLeftMode
        if (Prefs.privacyLockHide) sig = sig or 0x100
        val icons = Prefs.privacyLeftIcons
        for (i in icons.indices) if (icons[i]) sig = sig or (1 shl (9 + i))
        // Cloned-slot set only matters when clones render.
        if (kgClonesActive()) sig = sig xor (kgClones.keys.hashCode() shl 1)
        return sig
    }

    /**
     * Event-driven keyguard block reconcile: re-applies through
     * the setBlockList hook only when an input actually changed
     * (scope / lock-hide / per-icon / pristine emission / clone
     * set). Steady state is one int + one ref compare.
     */
    private fun ensureKeyguardBlockList() {
        val manager = kgManagerRef?.get() ?: return
        if (kgPristineBlockList == null) return
        val sig = kgBlockSignature()
        if (sig == kgBlockSig &&
            kgPristineBlockList === kgBlockPristineRef
        ) {
            return
        }
        kgBlockSig = sig
        kgBlockPristineRef = kgPristineBlockList
        val desired = desiredKgBlockList() ?: return
        if (desired != kgLastAppliedBlockList) {
            reapplyBlockList(manager, kgPristineBlockList)
        }
        if (DEBUG_DIAG) Log.i(
            Prefs.TAG,
            "privacy lock hide=${Prefs.privacyLockHide} " +
                "mode=${Prefs.privacyLeftMode} kgBlocked=$desired",
        )
    }

    private fun updatePrivacyLeftMove() {
        // 1.5.12: capture and clear the dirty flag up front.
        // Early returns below (left-move off, bar/clock not
        // captured yet) used to leak it, so keepRunning held
        // the frame loop alive and geometry re-ran every 32ms
        // forever -- clock/battery trembling on device.
        val reconcileWasDirty = leftReconcileDirty
        leftReconcileDirty = false
        if (!Prefs.privacyLeftMove) {
            if (leftClones.isNotEmpty() ||
                leftMoveContainerRef?.get() != null
            ) {
                teardownLeftMove()
            }
            if (kgClones.isNotEmpty() || kgContainerRef?.get() != null) {
                teardownKeyguardLeftMove()
            }
            // OFF: orphan container (lost ref) must not survive.
            sweepKeyguardOrphans()
            // 1.5.1: lock-hide is independent of scope -- OFF
            // still hides selected slots on the lockscreen.
            ensureKeyguardBlockList()
            applyMainContainerKeyguardGate("left-move-off")
            // 1.5.24: own left-move off but HyperTweak may
            // still left-move the location icon -- arrow there.
            runCatching { updateLocationArrow() }
                .onFailure { Log.w(Prefs.TAG, "ios location arrow update failed", it) }
            return
        }
        // 1.4.8 scope: HOME_LOCK also renders on the lockscreen
        // (unless lock-hide suppresses keyguard clones, 1.5.1).
        if (kgClonesActive()) {
            runCatching { updateKeyguardLeftMove() }
                .onFailure {
                    Log.w(Prefs.TAG, "keyguard left move update failed", it)
                }
        } else {
            // 1.4.9 strict scope gate: HOME mode must never render
            // on the lockscreen. Teardown alone missed orphan
            // containers left in keyguard_left_frame when our ref
            // was lost (device screenshot: mute+location beside
            // carrier AND still on the right). Sweep by tag.
            // 1.5.0 strict: sweep on EVERY geometry refresh in
            // HOME/OFF (direct-children tag check is cheap), not
            // throttled by the keyguard reconcile timestamp --
            // device still showed mute beside carrier + on the
            // right in HOME mode after 1.4.9.
            if (kgClones.isNotEmpty() || kgContainerRef?.get() != null) {
                teardownKeyguardLeftMove()
            }
            sweepKeyguardOrphans()
            ensureKeyguardBlockList()
        }
        // 1.5.3: main container must never show through the
        // keyguard/AOD. While locked, hide it and skip main
        // clone sync entirely (saves power; unlock re-arms).
        applyMainContainerKeyguardGate("reconcile")
        if (keyguardShowingNow()) {
            // Unlock visibility/attach hooks re-arm reconcile.
            return
        }
        val bar = barRef?.get()
        val clock = clockRef?.get()
        val clockParent = clock?.parent as? ViewGroup
        if (bar == null || clock == null || clockParent == null ||
            !bar.isAttachedToWindow
        ) {
            return
        }
        // 1.4.7 perf: inside the reconcile window the frame
        // path only syncs translation -- no container scans,
        // no reflective slot reads, no allocations. Animation
        // components (centering/return) untouched.
        val frameNowMs = SystemClock.uptimeMillis()
        if (lastLeftMoveReconcileMs != 0L && !reconcileWasDirty &&
            frameNowMs - lastLeftMoveReconcileMs < LEFT_MOVE_RECONCILE_MS
        ) {
            syncLeftMoveTranslation()
            return
        }
        if (rightRef?.get() == null) findRight(bar)?.let { setRight(it) }
        val right = rightRef?.get() as? ViewGroup
        // Conflict yield (1.4.6): a populated HyperTweak left
        // container means its left-move is still on; two modules
        // cloning/blocking the same slots would fight.
        val htContainer = findPrivacyContainers()
            .firstOrNull { it.tag == LEFT_CONTAINER_TAG }
        if (htContainer is ViewGroup && htContainer.childCount > 0) {
            if (leftClones.isNotEmpty() ||
                leftMoveContainerRef?.get() != null
            ) {
                teardownLeftMove()
            }
            lastLeftMoveReconcileMs = frameNowMs
            if (!leftMoveYieldLogged) {
                leftMoveYieldLogged = true
                Log.i(
                    Prefs.TAG,
                    "privacy left move yielding to HyperTweak " +
                        "container (turn its left-move off to use ours)",
                )
            }
            // 1.5.24: arrow still works on HyperTweak's
            // container while our left-move yields.
            runCatching { updateLocationArrow() }
                .onFailure { Log.w(Prefs.TAG, "ios location arrow update failed", it) }
            return
        }
        leftMoveYieldLogged = false
        val container = ensureLeftMoveContainer(clock, clockParent)
        // Custom privacy-icon margin slider: gap between clock
        // and container, live (1.4.5 contract kept).
        val density = bar.resources.displayMetrics.density
        (container.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            val margin = (Prefs.privacyLeftMarginDp * density).roundToInt()
            if (lp.marginStart != margin) {
                lp.marginStart = margin
                container.layoutParams = lp
            }
        }
        lastLeftMoveReconcileMs = frameNowMs
        if (right != null) syncLeftClones(
            right, container, suppressModeForLocation = true,
        )
        runCatching { updateLocationArrow() }
            .onFailure { Log.w(Prefs.TAG, "ios location arrow update failed", it) }
        syncCloneTint()
        syncLeftMoveTranslation()
        if (!leftMoveLogged && leftClones.isNotEmpty()) {
            leftMoveLogged = true
            Log.i(
                Prefs.TAG,
                "privacy left move clones ready " +
                    "slots=${leftClones.keys.sorted()} " +
                    "pristineBlocked=$pristineBlockList " +
                    "marginDp=${Prefs.privacyLeftMarginDp}",
            )
        }
        if (leftClones.isEmpty() && !leftMoveMissingLogged) {
            leftMoveMissingLogged = true
            Log.i(
                Prefs.TAG,
                "privacy left move: no slot icons/clone path " +
                    "(fail-open, nothing blocked)",
            )
        }
    }

    /**
     * Hook IconManager.setBlockList (declared on the base class,
     * final): remember the pristine system list, capture the
     * home DarkIconManager, and while left-move is on append
     * our migrated (successfully cloned) slots so the right
     * originals hide. Fail-open: any doubt passes the original
     * list through untouched.
     */
    private fun hookIconBlockList(classLoader: ClassLoader) {
        val base = Class.forName(
            "com.android.systemui.statusbar.phone.ui.IconManager",
            false, classLoader,
        )
        val method = base.getDeclaredMethod("setBlockList", List::class.java)
        method.isAccessible = true
        setBlockListMethod = method
        hook(method) { chain ->
            val manager = chain.thisObject
            val incoming = (chain.args.getOrNull(0) as? List<*>)
                ?.filterIsInstance<String>()
            val isKeyguard = manager?.javaClass?.name ==
                "com.android.systemui.statusbar.phone.MiuiLightDarkIconManager"
            if (manager == null || incoming == null ||
                (!isKeyguard && manager.javaClass.name !=
                    "com.android.systemui.statusbar.phone.ui.DarkIconManager")
            ) {
                return@hook chain.proceed()
            }
            if (isKeyguard) {
                kgManagerRef = WeakReference(manager)
                if (incoming != kgLastAppliedBlockList &&
                    incoming != kgPristineBlockList
                ) {
                    kgPristineBlockList = incoming
                    if (kgClonesActive() || Prefs.privacyLockHide) {
                        leftReconcileDirty = true
                        schedule("privacy-left-kg-blocklist")
                    }
                }
                // 1.5.1: lock-hide blocks selected slots in any
                // scope; otherwise pre-1.5.1 clone-only merge.
                val applied = desiredKgBlockList() ?: incoming
                kgLastAppliedBlockList = applied
                return@hook if (applied == incoming) {
                    chain.proceed()
                } else {
                    chain.proceed(arrayOf<Any?>(ArrayList(applied)))
                }
            }
            iconManagerRef = WeakReference(manager)
            // Our own re-applied list coming back through the
            // hook must not overwrite the pristine system list.
            if (incoming != lastAppliedBlockList &&
                incoming != pristineBlockList
            ) {
                pristineBlockList = incoming
                // 1.5.21: also wake for the squeeze when
                // HyperTweak moved the icons (own left-move off):
                // its container in cache means icon show/hide must
                // re-aim the squeeze, or it never triggers at rest.
                if (Prefs.privacyLeftMove || hasHyperTweakContainer()) {
                    leftReconcileDirty = true
                    schedule("privacy-left-blocklist")
                }
            }
            val applied = mergedBlockList(
                pristineBlockList, leftClones, Prefs.privacyLeftMove,
            )
            lastAppliedBlockList = applied
            if (applied == incoming) {
                chain.proceed()
            } else {
                chain.proceed(arrayOf<Any?>(ArrayList(applied)))
            }
        }
        // Event-driven clone re-sync (no polling ticker):
        // icon add/set/remove on the home manager re-arms one
        // frame; the 300ms reconcile throttle coalesces bursts.
        val managerClasses = listOfNotNull(
            runCatching {
                Class.forName(
                    "com.android.systemui.statusbar.phone.ui.DarkIconManager",
                    false, classLoader,
                )
            }.getOrNull(),
            runCatching {
                Class.forName(
                    "com.android.systemui.statusbar.phone.MiuiLightDarkIconManager",
                    false, classLoader,
                )
            }.getOrNull(),
        )
        for (managerClass in managerClasses) {
            for ((name, params) in listOf(
                "onIconAdded" to 4, "onSetIcon" to 2, "onRemoveIcon" to 1,
            )) {
                val m = managerClass.declaredMethods.firstOrNull {
                    it.name == name && it.parameterTypes.size == params
                } ?: continue
                m.isAccessible = true
                hook(m) { chain ->
                    val result = chain.proceed()
                    // 1.4.9: capture the manager here too -- clones
                    // created before the first setBlockList had no
                    // manager, so dark-receiver registration
                    // silently no-oped and tint never inverted.
                    val mgr = chain.thisObject
                    if (mgr != null) {
                        if (mgr.javaClass.name ==
                            "com.android.systemui.statusbar.phone.MiuiLightDarkIconManager"
                        ) {
                            if (kgManagerRef?.get() !== mgr) {
                                kgManagerRef = WeakReference(mgr)
                            }
                        } else if (iconManagerRef?.get() !== mgr) {
                            iconManagerRef = WeakReference(mgr)
                        }
                    }
                    // 1.5.21: hasHyperTweakContainer() term --
                    // pure-HT left-move (own switch off) still
                    // needs the wakeup or the squeeze never
                    // triggers/releases at rest (review P1).
                    if (Prefs.privacyLeftMove || Prefs.privacyLockHide ||
                        Prefs.iosLocationArrow ||
                        hasHyperTweakContainer()
                    ) {
                        leftReconcileDirty = true
                        schedule("privacy-left-icon-event")
                        // 1.5.2: a keyguard icon event while locked/
                        // dozing must not resurrect a left clone;
                        // sweep now, frames may not run in AOD.
                        if (Prefs.privacyLockHide &&
                            mgr.javaClass.name ==
                            "com.android.systemui.statusbar.phone.MiuiLightDarkIconManager"
                        ) {
                            postMain {
                                runCatching {
                                    sweepKeyguardOrphans(force = true)
                                    applyMainContainerKeyguardGate(
                                        "kg-icon-event",
                                    )
                                    dumpLockState("kg-icon-event")
                                }
                            }
                        }
                    }
                    result
                }
            }
        }
    }

    /** Pristine system list plus migrated clone slots. */
    private fun mergedBlockList(
        pristineList: List<String>?,
        clones: Map<String, View>,
        active: Boolean,
    ): List<String> {
        val pristine = pristineList ?: return emptyList()
        if (!active || clones.isEmpty()) return pristine
        val merged = LinkedHashSet(pristine)
        merged.addAll(clones.keys)
        return merged.toList()
    }

    /** Re-apply merged list through the hook (main thread). */
    private fun reapplyBlockList(
        manager: Any? = iconManagerRef?.get(),
        pristine: List<String>? = pristineBlockList,
    ) {
        if (manager == null) return
        val method = setBlockListMethod ?: return
        if (pristine == null) return
        runCatching { method.invoke(manager, ArrayList(pristine)) }
            .onFailure {
                Log.w(Prefs.TAG, "privacy left move blocklist reapply failed", it)
            }
    }

    private fun syncLeftClones(
        right: ViewGroup,
        container: LinearLayout,
        clones: HashMap<String, View> = leftClones,
        suppressModeForLocation: Boolean = false,
        pristine: List<String>? = pristineBlockList,
        manager: Any? = iconManagerRef?.get(),
        onChanged: () -> Unit = { reapplyBlockList() },
    ) {
        // 1.4.8 per-icon toggles: only selected slots are ever
        // cloned/blocked. An off icon (e.g. alarm_clock) stays
        // in the right cluster under system hiding -- it can
        // never reappear beside the clock.
        val selected = Prefs.selectedLeftSlots()
        val selectedSet = selected.toSet()
        val originals = HashMap<String, View>()
        collectSlotViews(right, 0, originals, selectedSet)
        // 1.5.32: location logically active (right originals,
        // same proof as clone visibility) suppresses mode
        // clones on the main bar only; keyguard sync passes
        // suppressModeForLocation=false and is untouched.
        val suppressMode = suppressModeForLocation &&
            Prefs.locationSuppressMode &&
            (originals["location"]?.let { iconLogicallyVisible(it) } == true ||
                originals["gps"]?.let { iconLogicallyVisible(it) } == true)
        // Drop clones deselected or vanished from the right.
        val stale = clones.keys.filter {
            it !in originals || it !in selectedSet
        }
        for (slot in stale) {
            clones.remove(slot)?.let { clone ->
                unregisterDarkReceiver(clone, manager)
                (clone.parent as? ViewGroup)?.removeView(clone)
            }
        }
        var changed = stale.isNotEmpty()
        for (slot in selected) {
            val original = originals[slot] ?: continue
            var clone = clones[slot]
            if (clone == null) {
                clone = createLeftClone(container, slot) ?: continue
                clones[slot] = clone
                changed = true
                lastCloneTintColor = null
                lastKgCloneTintColor = null
                if (DEBUG_DIAG) Log.i(Prefs.TAG, "privacy left move cloned slot=$slot")
            }
            if (!updateLeftClone(clone, original, slot, pristine, suppressMode)) {
                // Clone path broken for this slot: drop it so it
                // is never blocked on the right (fail-open).
                clones.remove(slot)
                unregisterDarkReceiver(clone, manager)
                (clone.parent as? ViewGroup)?.removeView(clone)
                changed = true
                continue
            }
            // 1.4.9: register AFTER payload (dispatcher callback
            // is immediate; registering first let set() reset the
            // tint), and retry every reconcile until it lands.
            if (clone !in darkRegisteredClones) {
                registerDarkReceiver(clone, manager)
            }
        }
        // Stable display order = option order.
        val ordered = selected.mapNotNull { clones[it] }
        val current = (0 until container.childCount)
            .map { container.getChildAt(it) }
            .filter { it in ordered }
        if (current != ordered) {
            for (clone in ordered) {
                (clone.parent as? ViewGroup)?.removeView(clone)
            }
            for (clone in ordered) container.addView(clone)
        }
        if (changed) onChanged()
    }

    private fun collectSlotViews(
        view: View,
        depth: Int,
        out: MutableMap<String, View>,
        selected: Set<String>,
    ) {
        if (depth > MAX_DEPTH) return
        if (view.tag == OWN_LEFT_CONTAINER_TAG ||
            view.tag == LEFT_CONTAINER_TAG
        ) return
        val slot = slotOf(view)
        if (slot != null && slot in selected) {
            out.putIfAbsent(slot, view)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectSlotViews(view.getChildAt(i), depth + 1, out, selected)
            }
        }
    }

    private fun createLeftClone(
        container: LinearLayout,
        slot: String,
    ): View? {
        val ctor = iconViewCtor ?: run {
            val clazz = runCatching {
                Class.forName(
                    "com.android.systemui.statusbar.StatusBarIconView",
                    false, container.context.classLoader,
                )
            }.getOrNull() ?: return null
            clazz.declaredConstructors.firstOrNull {
                it.parameterTypes.size == 4 &&
                    it.parameterTypes[1] == String::class.java
            }?.apply { isAccessible = true }
                ?.also { iconViewCtor = it } ?: return null
        }
        val clone = runCatching {
            ctor.newInstance(container.context, slot, null, false)
        }.getOrNull() as? View ?: return null
        (clone as? ImageView)?.apply {
            setAdjustViewBounds(true)
            if (slot == "airplane") scaleType = ImageView.ScaleType.FIT_CENTER
        }
        clone.visibility = View.GONE
        container.addView(clone)
        return clone
    }

    private fun updateLeftClone(
        clone: View,
        original: View,
        slot: String,
        pristine: List<String>? = pristineBlockList,
        suppressMode: Boolean = false,
    ): Boolean {
        // Box matches the native view exactly (params copied).
        runCatching {
            val src = original.layoutParams
            if (src != null) {
                val cur = clone.layoutParams
                if (cur == null || cur.width != src.width ||
                    cur.height != src.height
                ) {
                    val copy = when (src) {
                        is ViewGroup.MarginLayoutParams ->
                            LinearLayout.LayoutParams(src)
                        else -> LinearLayout.LayoutParams(src)
                    }
                    copy.gravity = Gravity.CENTER_VERTICAL
                    clone.layoutParams = copy
                }
            }
        }
        // Payload mirrored from the native icon. 1.5.0: only
        // re-clone/re-set when the native icon instance actually
        // changed -- the old path re-set every reconcile (300ms),
        // reloading drawables and invalidating layout each time.
        val payloadSet = runCatching {
            val mIcon = hierarchyField(original.javaClass, "mIcon")
                ?.also { iconViewMIconField = it }
                ?: iconViewMIconField ?: return@runCatching false
            val icon = mIcon.get(original) ?: return@runCatching false
            if (cloneIconSource[clone] === icon) return@runCatching true
            val clonedIcon = runCatching {
                icon.javaClass.getMethod("clone").invoke(icon)
            }.getOrNull() ?: return@runCatching false
            val visibleField = iconPayloadVisibleField
                ?: hierarchyField(clonedIcon.javaClass, "visible")
                    ?.also { iconPayloadVisibleField = it }
                ?: return@runCatching false
            visibleField.setBoolean(clonedIcon, true)
            val setter = iconViewSetMethod ?: clone.javaClass.methods
                .firstOrNull {
                    it.name == "set" && it.parameterTypes.size == 1
                }?.also { iconViewSetMethod = it }
                ?: return@runCatching false
            setter.invoke(clone, clonedIcon)
            cloneIconSource[clone] = icon
            lastCloneTintColor = null
            lastKgCloneTintColor = null
            true
        }.getOrDefault(false)
        if (!payloadSet) return false
        // Visibility: logically active AND not system-hidden.
        // The pristine block list is the system's own hiding
        // (e.g. alarm_clock hidden in settings); our appended
        // slots must not resurrect it beside the clock.
        val logicallyVisible = iconLogicallyVisible(original)
        val systemHidden = pristine?.contains(slot) == true
        // 1.5.32: mode clone hidden while location shows;
        // animateCloneVisibility fades it out/in smoothly and
        // the squeeze width follows the fade target, so the
        // clock only ever squeezes for one icon.
        val modeSuppressed = suppressMode && slot in MODE_SLOTS
        val show = logicallyVisible && !systemHidden && !modeSuppressed
        if (DEBUG_DIAG && cloneFadeTargets[clone] != show) {
            Log.i(
                Prefs.TAG,
                "privacy left move clone slot=$slot show=$show " +
                    "logical=$logicallyVisible systemHidden=$systemHidden",
            )
        }
        animateCloneVisibility(clone, show)
        return true
    }

    private fun hierarchyField(clazz: Class<*>, name: String): Field? {
        var c: Class<*>? = clazz
        while (c != null) {
            runCatching {
                return c.getDeclaredField(name).apply { isAccessible = true }
            }
            c = c.superclass
        }
        return null
    }

    private fun darkDispatcher(manager: Any?): Any? {
        if (manager == null) return null
        val field = darkDispatcherField
            ?: hierarchyField(manager.javaClass, "mDarkIconDispatcher")
                ?.also { darkDispatcherField = it }
            ?: return null
        return runCatching { field.get(manager) }.getOrNull()
    }

    private fun registerDarkReceiver(
        clone: View,
        manager: Any? = iconManagerRef?.get(),
    ) {
        val dispatcher = darkDispatcher(manager) ?: return
        runCatching {
            val method = dispatcher.javaClass.methods.firstOrNull {
                it.name == "addDarkReceiver" &&
                    it.parameterTypes.size == 1 &&
                    it.parameterTypes[0].isAssignableFrom(clone.javaClass)
            } ?: dispatcher.javaClass.methods.firstOrNull {
                it.name == "addDarkReceiver" &&
                    it.parameterTypes.size == 1
            } ?: return
            method.invoke(dispatcher, clone)
            darkRegisteredClones.add(clone)
            // Dispatcher callback may have just tinted; force our
            // clock-colour sync to re-assert on the next frame.
            lastCloneTintColor = null
            lastKgCloneTintColor = null
        }
    }

    /**
     * 1.4.9 clone visibility fade (adapted from HyperTweak
     * LeftContainerHooker.animateCloneVisibility, GPL-3.0):
     * imageAlpha fade instead of abrupt GONE/VISIBLE pops when
     * an icon activates/deactivates beside the clock.
     */
    /** Width used only to anchor emergence translation. */
    private fun privacyRevealBoxWidthPx(view: View): Float {
        val lp = view.layoutParams
        val lpWidth = if (lp != null && lp.width > 0) lp.width else 0
        val fallback = (18f * view.resources.displayMetrics.density)
        return max(max(view.width, lpWidth).toFloat(), fallback)
    }

    /**
     * 1.5.33 shared reveal pose: at fraction 0 the icon sits
     * one box toward the clock (emerging from beside it, not
     * already at its final far position), small and invisible;
     * at 1 it is exactly native pose. The same fraction is the
     * squeeze-width contribution, so pose and clock travel are
     * synchronised by construction. RTL mirrors the emergence.
     */
    private fun applyPrivacyRevealPose(view: View, fraction: Float) {
        val f = fraction.coerceIn(0f, 1f)
        privacyRevealFractions[view] = f
        val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val exitPush = privacyExitCounterPx[view]
        if (exitPush != null) {
            // 1.5.35 exit: fade in place, no rightward slide.
            // Screen x = layout + container squeeze + own Tx.
            // As f falls the squeeze release carries the icon
            // right by (1-f)*box, and an entering mode icon
            // ahead of it already pushed its layout one box
            // right; counter-translate the larger of the two
            // so screen x stays put while alpha/scale settle.
            val release = (1f - f) * privacyRevealBoxWidthPx(view)
            val shift = max(exitPush, release)
            view.translationX = if (rtl) shift else -shift
            val scale = 0.92f + 0.08f * f
            view.scaleX = scale
            view.scaleY = scale
            return
        }
        val shift = (1f - f) * 0.45f * privacyRevealBoxWidthPx(view)
        view.translationX = if (rtl) shift else -shift
        val scale = 0.85f + 0.15f * f
        view.scaleX = scale
        view.scaleY = scale
    }

    /**
     * 1.5.36 arrow entry pose: fade + slight scale IN PLACE
     * at the final position beside the clock. Screen x =
     * layout + container squeeze + own Tx; as fraction grows
     * the squeeze carries the arrow toward the start edge by
     * the remaining travel, and a leaving mode icon ahead
     * still pushes its layout one box until it goes GONE.
     * Counter-translate both, so the arrow never slides in
     * from the right and never appears far from the clock --
     * the clock squeezes away from a stationary arrow.
     * Exit keeps the 1.5.35 in-place fade pose above.
     */
    private fun applyLocArrowEntryPose(view: View, fraction: Float) {
        val f = fraction.coerceIn(0f, 1f)
        privacyRevealFractions[view] = f
        val host = view.parent as? ViewGroup
        val arrowIndex = host?.indexOfChild(view) ?: -1
        var push = 0f
        if (host != null && arrowIndex > 0) {
            for (leaving in locArrowEntryLeavingViews) {
                if (leaving.visibility == View.VISIBLE &&
                    host.indexOfChild(leaving) in 0 until arrowIndex
                ) {
                    push += iconBoxWidthPx(leaving)
                }
            }
        }
        val arrowBox = iconBoxWidthPx(view)
        val finalBudget = locArrowEntryOtherBudgetPx + arrowBox
        val currentBudget = locArrowEntryOtherBudgetPx +
            (1f - f) * locArrowEntryModeBudgetPx + f * arrowBox
        val travel = min(finalBudget, locArrowEntryCapPx) -
            min(currentBudget, locArrowEntryCapPx)
        val magnitude = push + travel
        val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
        view.translationX = if (rtl) magnitude else -magnitude
        val scale = 0.85f + 0.15f * f
        view.scaleX = scale
        view.scaleY = scale
    }

    private fun clearLocArrowEntryCapture() {
        locArrowEntryLeavingViews = emptyList()
        locArrowEntryModeBudgetPx = 0f
        locArrowEntryOtherBudgetPx = 0f
        locArrowEntryCapPx = Float.MAX_VALUE
    }

    private fun clearPrivacyRevealPose(view: View) {
        privacyRevealFractions.remove(view)
        privacyExitCounterPx.remove(view)
        view.translationX = 0f
        view.scaleX = 1f
        view.scaleY = 1f
    }

    private fun animateCloneVisibility(clone: View, visible: Boolean) {
        val image = clone as? ImageView ?: run {
            clone.visibility = if (visible) View.VISIBLE else View.GONE
            cloneFadeTargets[clone] = visible
            privacyRevealFractions[clone] = if (visible) 1f else 0f
            return
        }
        if (cloneFadeTargets[clone] == visible &&
            cloneFadeAnimators[clone] == null
        ) {
            if (!visible) clone.visibility = View.GONE
            return
        }
        val initial = cloneFadeTargets[clone] == null
        cloneFadeAnimators.remove(clone)?.cancel()
        cloneFadeTargets[clone] = visible
        if (visible) {
            privacyExitCounterPx.remove(clone)
        } else {
            // Entering icons ahead in the row (mode restoring
            // as location leaves) push this clone's layout
            // right the moment they turn VISIBLE; record the
            // push so the exit pose can cancel it exactly.
            var push = 0f
            for (other in leftClones.values) {
                if (other !== clone &&
                    cloneFadeTargets[other] == true &&
                    cloneFadeAnimators[other] != null
                ) {
                    push = max(push, privacyRevealBoxWidthPx(other))
                }
            }
            privacyExitCounterPx[clone] = push
        }
        val from = privacyRevealFractions[clone]
            ?: if (initial && visible) 1f else 0f
        val to = if (visible) 1f else 0f
        if (initial && visible) {
            // First reconcile is state adoption, not an event:
            // land native instead of animating the whole row.
            applyPrivacyRevealPose(clone, 1f)
            image.imageAlpha = 255
            clone.visibility = View.VISIBLE
            return
        }
        clone.visibility = View.VISIBLE
        applyPrivacyRevealPose(clone, from)
        image.imageAlpha = (from * 255f).roundToInt()
        if (!ValueAnimator.areAnimatorsEnabled() || (!visible && initial)) {
            applyPrivacyRevealPose(clone, to)
            image.imageAlpha = if (visible) 255 else 0
            clone.visibility = if (visible) View.VISIBLE else View.GONE
            if (!visible) {
                privacyExitCounterPx.remove(clone)
                applyPrivacyRevealPose(clone, 0f)
            }
            geometryDirty = true
            schedule("privacy-reveal-instant")
            return
        }
        cloneFadeAnimators[clone] = ValueAnimator.ofFloat(from, to).apply {
            duration = PRIVACY_REVEAL_MS
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                applyPrivacyRevealPose(clone, f)
                image.imageAlpha = (f * 255f).roundToInt()
                // Re-aim squeeze at the 32ms geometry floor;
                // spring smooths the steps, no per-frame scan.
                geometryDirty = true
                schedule("privacy-reveal")
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (cloneFadeAnimators[clone] !== animation) return
                    cloneFadeAnimators.remove(clone)
                    applyPrivacyRevealPose(clone, to)
                    image.imageAlpha = if (visible) 255 else 0
                    if (cloneFadeTargets[clone] == false) {
                        clone.visibility = View.GONE
                        privacyExitCounterPx.remove(clone)
                        applyPrivacyRevealPose(clone, 0f)
                    }
                    geometryDirty = true
                    schedule("privacy-reveal-end")
                }
            })
            start()
        }
    }

    /**
     * 1.4.9 tint sync: clones must invert WITH the clock.
     * Dark-receiver registration alone proved unreliable (manager
     * captured late / payload re-set resetting tint -- device
     * video 2026-12-17: light background, black clock, white
     * mute clone invisible). The clock's currentTextColor is the
     * exact inversion state (same source the return entry
     * follows); push it to visible clones whenever it changes,
     * including mid-transition frames. Colour unchanged = one
     * int compare on the frame path, zero allocation.
     */
    private fun syncCloneTint() {
        // 1.5.25: arrow tint follows the clock like the clones.
        locArrowView?.let { arrow ->
            (clockRef?.get() as? TextView)?.currentTextColor?.let {
                arrow.arrowColor = it
            }
        }
        if (leftClones.isNotEmpty()) {
            val color = (clockRef?.get() as? TextView)?.currentTextColor
            if (color != null && color != lastCloneTintColor) {
                lastCloneTintColor = color
                for (clone in leftClones.values) {
                    (clone as? ImageView)?.setColorFilter(
                        color, PorterDuff.Mode.SRC_IN,
                    )
                }
            }
        }
        if (kgClones.isNotEmpty()) {
            val color = (kgClockRef?.get() as? TextView)?.currentTextColor
            if (color != null && color != lastKgCloneTintColor) {
                lastKgCloneTintColor = color
                for (clone in kgClones.values) {
                    (clone as? ImageView)?.setColorFilter(
                        color, PorterDuff.Mode.SRC_IN,
                    )
                }
            }
        }
    }

    private fun unregisterDarkReceiver(
        clone: View,
        manager: Any? = iconManagerRef?.get(),
    ) {
        darkRegisteredClones.remove(clone)
        cloneIconSource.remove(clone)
        cloneFadeAnimators.remove(clone)?.cancel()
        cloneFadeTargets.remove(clone)
        clearPrivacyRevealPose(clone)
        val dispatcher = darkDispatcher(manager) ?: return
        runCatching {
            dispatcher.javaClass.methods.firstOrNull {
                it.name == "removeDarkReceiver" &&
                    it.parameterTypes.size == 1
            }?.invoke(dispatcher, clone)
        }
    }

    private fun ensureLeftMoveContainer(
        clock: View,
        clockParent: ViewGroup,
    ): LinearLayout {
        leftMoveContainerRef?.get()?.let { existing ->
            if (existing.parent === clockParent) return existing
            (existing.parent as? ViewGroup)?.removeView(existing)
            val index = clockParent.indexOfChild(clock)
            clockParent.addView(existing, index + 1)
            return existing
        }
        for (i in 0 until clockParent.childCount) {
            val child = clockParent.getChildAt(i)
            if (child is LinearLayout && child.tag == OWN_LEFT_CONTAINER_TAG) {
                leftMoveContainerRef = WeakReference(child)
                return child
            }
        }
        val container = LinearLayout(clock.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = OWN_LEFT_CONTAINER_TAG
            layoutParams = if (clockParent is LinearLayout) {
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ).apply { gravity = Gravity.CENTER_VERTICAL }
            } else {
                ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
        }
        val index = clockParent.indexOfChild(clock)
        clockParent.addView(container, index + 1)
        leftMoveContainerRef = WeakReference(container)
        return container
    }

    /** Container displacement == clock displacement, every frame. */
    private fun syncLeftMoveTranslation() {
        val container = leftMoveContainerRef?.get()
        if (container != null &&
            abs(container.translationX - appliedClockOffset) > 0.01f
        ) {
            container.translationX = appliedClockOffset
        }
        // 1.5.11: frame/reconcile paths also re-assert the
        // vertical lift, so a container created or recreated
        // while the entry is already showing lands lifted
        // instead of waiting for the next progress change.
        syncPrivacyLiftY()
    }

    /**
     * 1.5.11: privacy icons rise with the clock. The return
     * entry squeezes the clock up by CLOCK_SHIFT_DP * progress
     * (ReturnSlotController.syncFrame); the left-moved icons
     * beside it used to stay at rest height, which looked
     * detached -- iOS lifts clock + privacy icons as one unit.
     * Both left-move containers in the MAIN status bar get the
     * exact same translationY component: our own clone
     * container and HyperTweak's tagged container (whichever
     * module moved the icons; normally only one exists).
     *
     * Ownership: nobody else writes these containers'
     * translationY -- ours is created here and only ever got
     * translationX/alpha/visibility, and HyperTweak's
     * LeftContainerHooker writes alpha/visibility/margin but
     * never translation (checked against its source), so its
     * 1.5s reconcile cannot fight this. Absolute write is
     * therefore exact and idempotent, including a container
     * appearing mid-animation. Progress 0 writes 0, restoring
     * rest height in the same frame the clock lands.
     *
     * Scope: cachedPrivacyContainers is scanned inside the
     * captured status bar only, so control-centre rows and
     * the keyguard clone container are never touched; while
     * locked the main container is GONE (1.5.3 gate) and the
     * lift value simply waits, consistent with the clock.
     * Island-hide alpha is independent and unchanged.
     *
     * Cost: at most two change-guarded float writes, no scan,
     * no allocation; called from progress callbacks and the
     * existing frame/reconcile sync points only.
     */
    private fun syncPrivacyLiftY() {
        val progress = returnLiftProgress.coerceIn(0f, 1f)
        val own = leftMoveContainerRef?.get()
        if (own != null) writePrivacyLiftY(own, progress)
        for (container in cachedPrivacyContainers) {
            if (container !== own) {
                writePrivacyLiftY(container, progress)
                // 1.5.21: HyperTweak's container also gets ONLY
                // the squeeze component on X, so its icons anchor
                // with the clock while squeezing without changing
                // its 1.5.13 resting place (it never followed the
                // margin components, and HyperTweak
                // never writes translation -- 1.5.11 source check
                // -- so this write cannot be fought). Squeeze 0
                // writes 0: exact native rest. Same loop as the
                // lift write: no extra frame-path iteration.
                if (container.tag == LEFT_CONTAINER_TAG &&
                    abs(container.translationX - squeezeOffsetPx) > 0.01f
                ) {
                    container.translationX = squeezeOffsetPx
                }
            }
        }
    }

    private fun writePrivacyLiftY(container: View, progress: Float) {
        val desired = -ReturnSlotController.CLOCK_SHIFT_DP *
            container.resources.displayMetrics.density * progress
        if (abs(container.translationY - desired) > 0.01f) {
            container.translationY = desired
        }
    }

    /**
     * 1.5.21 squeeze target, geometry path only (never frame
     * path): measure the visible left-moved icon width, cap it
     * by MAX_SQUEEZE_DP and by the space between the clock's
     * adopted base position and the minimum edge margin, and
     * sign it toward the start edge (LTR left, RTL right).
     *
     * Frozen measurement while the keyguard shows (main
     * container GONE would read width 0 and release the squeeze
     * behind the lockscreen) or while the island hides the
     * icons (releasing then would slide the clock right against
     * island avoidance -- the two animations fighting). The
     * space cap still applies while frozen, so an island
     * pushing the base left can only ever shrink the squeeze,
     * never push the clock past the minimum margin. Island
     * gone / unlocked: next geometry re-measures and corrects.
     *
     * Shade: geometry does not run while shadeShowing, so no
     * transient shade offset is ever measured or adopted.
     * Entry: cap-only refresh (measure=false) tracks the entry
     * extra squeeze in the clock base; X squeeze and Y lift
     * stay independent components.
     */
    private fun updateSqueezeTarget(measure: Boolean = true) {
        // Shade: system transiently moves the clock cluster;
        // recovering the native edge then would pollute the
        // space cap (review P2). No measure, no cap change.
        if (shadeShowing) return
        val bar = barRef?.get() ?: return
        val clock = clockRef?.get() ?: return
        if (!bar.isAttachedToWindow || bar.width <= 0 ||
            clock.width <= 0
        ) return
        val density = bar.resources.displayMetrics.density
        // 1.5.42: keyguard clock/bar geometry is transient;
        // cap recompute there released squeeze behind lock
        // (device video: unlock icon overlapped clock ~0.5s
        // while spring re-travelled). Freeze target whole.
        if (keyguardShowingNow()) {
            squeezeSnapOnUnlock = true
            return
        }
        val frozen =
            (Prefs.hidePrivacyWithIsland && privacyIslandPresent)
        if (measure && !frozen) {
            val measured = measureVisibleLeftIconWidthPx()
            // 1.5.43: unknown width (clone/container just
            // restored, layout not landed) is not zero width;
            // releasing on it slid the clock into the icon on
            // unlock. Keep the held width until a real measure.
            // 1.5.44: while an unlock snap is armed a transient
            // shrink (clone not yet re-synced) must not erase
            // the held width either; genuine icon-off while
            // locked corrects on the first post-adoption pass.
            if ((!squeezeWidthUnknown || measured >= squeezeHeldWidthPx) &&
                !(squeezeSnapOnUnlock && measured < squeezeHeldWidthPx)
            ) {
                squeezeHeldWidthPx = measured
            }
            // Clone created this cycle, layout width not known
            // yet: a few more geometry passes (layout lands
            // within a frame or two). Only when nothing measured
            // at all, and the counter is NOT reset on exhaustion
            // -- resetting re-armed 10 more dirty cycles forever
            // for a permanently zero-width child (review P2).
            if (squeezeWidthUnknown && squeezeMeasureRetries < 10) {
                squeezeMeasureRetries++
                geometryDirty = true
            } else if (!squeezeWidthUnknown) {
                squeezeMeasureRetries = 0
            }
        }
        bar.getLocationOnScreen(tmpLoc)
        val barLeft = tmpLoc[0].toFloat()
        val barRight = barLeft + bar.width
        clock.getLocationOnScreen(tmpLoc2)
        // Native clock edge, rounded like computeTargets (1.4.4
        // anti-tremble: fractional applied offset must not flip
        // the recovered edge by 1px between geometry cycles).
        val clockLeft0 =
            (tmpLoc2[0] - appliedClockOffset).roundToInt().toFloat()
        val rtl = bar.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val minMargin = CLOCK_MIN_MARGIN_DP * density
        val space = if (!rtl) {
            (clockLeft0 + cachedTargetClock) - (barLeft + minMargin)
        } else {
            (barRight - minMargin) -
                (clockLeft0 + clock.width + cachedTargetClock)
        }
        val magnitude = min(
            squeezeHeldWidthPx,
            min(MAX_SQUEEZE_DP * density, max(0f, space)),
        )
        val target = if (!rtl) -magnitude else magnitude
        // Deadband like adoptTargets: cap wobble during island
        // animation must not re-aim the spring every geometry
        // cycle. Full release to exactly 0 always adopts, so
        // no-icon rest is bit-identical to 1.5.13.
        // 1.5.43: during unlock adoption the target may only
        // grow, never shrink -- a transient post-unlock
        // measure/cap must not release the squeeze while the
        // container is already visible (device overlap).
        val adoptionHold = squeezeSnapOnUnlock &&
            abs(target) < abs(squeezeTargetPx)
        if (!adoptionHold &&
            (target == 0f || abs(target - squeezeTargetPx) > 1.5f)
        ) {
            squeezeTargetPx = target
        }
    }

    private var squeezeWidthUnknown = false

    /** Cached HyperTweak left container present (1.5.21 wakeup gate). */
    private fun hasHyperTweakContainer(): Boolean =
        cachedPrivacyContainers.any { it.tag == LEFT_CONTAINER_TAG }

    /**
     * Visible left-moved icon width from whichever module moved
     * them: our clones (logical show state, so the squeeze
     * travels with the 200ms clone fade instead of after it)
     * or HyperTweak's container children. Normally only one
     * path is populated (own left-move yields to a populated
     * HyperTweak container); own wins when both read non-zero.
     * Container margin (privacy margin slider) is the clock-to
     * -icon gap, not squeeze, and is excluded.
     */
    private fun measureVisibleLeftIconWidthPx(): Float {
        squeezeWidthUnknown = false
        var own = 0f
        for ((slot, clone) in leftClones) {
            val fraction = when {
                // Arrow replaces the location clone in the same
                // box; its intro fraction is the width budget,
                // so clock squeeze and arrow emergence are one
                // motion instead of box-first / squeeze-later.
                (slot == "location" || slot == "gps") &&
                    locArrowView != null &&
                    clone === locArrowSystemIcon ->
                    locArrowRevealFraction
                cloneFadeTargets[clone] == true ->
                    if (cloneFadeAnimators[clone] == null) 1f
                    else privacyRevealFractions[clone] ?: 1f
                else -> privacyRevealFractions[clone] ?: 0f
            }.coerceIn(0f, 1f)
            if (fraction > 0f) {
                // 1.5.38: while the arrow stands in for the
                // location clone its box may be wider than
                // the clone's (size slider); squeeze budget
                // follows the wider box so the clock makes
                // room for the whole glyph.
                val box = if (
                    (slot == "location" || slot == "gps") &&
                    locArrowView != null &&
                    clone === locArrowSystemIcon
                ) {
                    max(
                        iconBoxWidthPx(clone),
                        iconBoxWidthPx(locArrowView!!),
                    )
                } else {
                    iconBoxWidthPx(clone)
                }
                own += box * fraction
            }
        }
        if (own > 0f) return own
        // findPrivacyContainers (throttled scan), not the raw
        // cache: a HyperTweak teardown detaches its container,
        // and measuring the stale cached one would hold the
        // squeeze forever (review P1).
        val container = findPrivacyContainers()
            .firstOrNull { it.tag == LEFT_CONTAINER_TAG }
            as? ViewGroup ?: return 0f
        if (!container.isAttachedToWindow) return 0f
        var ht = 0f
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            // 1.5.25: while the arrow shows the HT location
            // clone is GONE and the arrow (same box) stands in
            // for it -- count the arrow, squeeze never jumps.
            // (Own path counts the clone fade target instead,
            // so the arrow is never double-counted there.)
            if (child.visibility == View.VISIBLE &&
                (child.tag != LOC_ARROW_TAG ||
                    locArrowView != null)
            ) {
                // Suppressed/restoring mode children stay in the
                // width budget at their reveal fraction (not
                // excluded-then-full-width), and the arrow does
                // the same; unmanaged HT icons count in full.
                val fraction = when {
                    child.tag == LOC_ARROW_TAG ->
                        locArrowRevealFraction
                    child in htSuppressedModeViews ||
                        htModeAnimators.containsKey(child) ->
                        privacyRevealFractions[child] ?: 0f
                    else -> 1f
                }.coerceIn(0f, 1f)
                if (fraction > 0f) {
                    ht += iconBoxWidthPx(child) * fraction
                }
            }
        }
        return ht
    }

    private fun iconBoxWidthPx(view: View): Float {
        val lp = view.layoutParams
        val lpWidth = if (lp != null && lp.width > 0) lp.width else 0
        val width = max(view.width, lpWidth)
        if (width == 0) squeezeWidthUnknown = true
        val margins = (lp as? ViewGroup.MarginLayoutParams)?.let {
            max(0, it.marginStart) + max(0, it.marginEnd)
        } ?: 0
        return (width + margins).toFloat()
    }


    // ---------------- 1.5.25 iOS location arrow ----------------

    /**
     * Locate the live left-moved location icon, own clone path
     * first, then HyperTweak's container. Returns host to icon,
     * or null when location is not active on the left (feature
     * inert -- right-cluster/native behaviour untouched).
     * During SHOWING our stored icon is GONE, so the own path
     * keys on the clone fade target (logical visibility) and
     * the HT path accepts the stored icon even while GONE.
     */
    /** Logical visibility proof shared by clone + suppress. */
    private fun iconLogicallyVisible(original: View): Boolean =
        runCatching {
            val m = isIconVisibleMethod ?: original.javaClass.methods
                .firstOrNull { it.name == "isIconVisible" }
                ?.also { isIconVisibleMethod = it }
            m?.invoke(original) as? Boolean
        }.getOrNull() ?: false

    /**
     * 1.5.32 HyperTweak path: while location is active on the
     * left, fade zen/volume/mute children of HyperTweak's
     * container out and GONE them; when location ends (or the
     * switch turns off) fade back only those still logically
     * active on the right originals, so a mode turned off
     * mid-location never resurrects. Reconcile-point only,
     * idempotent, fail-open: any doubt restores.
     */
    private fun updateModeSuppressionHt(locationActive: Boolean) {
        runCatching {
            if (locationActive) {
                htLocCounterView?.let {
                    it.translationX = 0f
                    htLocCounterView = null
                }
            }
            val suppress = locationActive && Prefs.locationSuppressMode
            val host = findPrivacyContainers()
                .firstOrNull { it.tag == LEFT_CONTAINER_TAG } as? ViewGroup
            if (suppress && host != null) {
                for (i in 0 until host.childCount) {
                    val child = host.getChildAt(i)
                    if (child.tag == LOC_ARROW_TAG) continue
                    val slot = slotOf(child) ?: continue
                    if (slot !in MODE_SLOTS) continue
                    if (child in htSuppressedModeViews &&
                        child.visibility == View.GONE
                    ) continue
                    htSuppressedModeViews.add(child)
                    fadeHtModeView(child, show = false)
                }
            } else if (htSuppressedModeViews.isNotEmpty()) {
                val views = htSuppressedModeViews.toList()
                htSuppressedModeViews.clear()
                for (view in views) {
                    val slot = slotOf(view)
                    val logical = slot?.let {
                        htSlotLogicallyActive(slotSetOf(it))
                    }
                    if (logical == false) {
                        htModeAnimators.remove(view)?.cancel()
                        applyPrivacyRevealPose(view, 0f)
                        view.alpha = 1f
                        view.visibility = View.GONE
                    } else {
                        fadeHtModeView(view, show = true)
                    }
                }
                geometryDirty = true
            }
        }.onFailure {
            Log.w(Prefs.TAG, "mode suppression update failed", it)
            restoreHtModeViews()
        }
    }

    private fun fadeHtModeView(view: View, show: Boolean) {
        htModeAnimators.remove(view)?.cancel()
        privacyExitCounterPx.remove(view)
        if (show) {
            // 1.5.35: restoring this mode child VISIBLE pushes
            // the still-fading HT location child one box right
            // in the LinearLayout. Counter-translate it by the
            // mode box so it finishes fading in place; cleared
            // when suppression re-engages or after the fade.
            runCatching {
                val host = view.parent as? ViewGroup
                if (host != null) {
                    for (i in 0 until host.childCount) {
                        val child = host.getChildAt(i)
                        if (child === view ||
                            child.tag == LOC_ARROW_TAG
                        ) continue
                        val slot = slotOf(child) ?: continue
                        if ((slot == "location" || slot == "gps") &&
                            child.visibility == View.VISIBLE
                        ) {
                            val rtl = child.layoutDirection ==
                                View.LAYOUT_DIRECTION_RTL
                            val box = privacyRevealBoxWidthPx(view)
                            child.translationX = if (rtl) box else -box
                            htLocCounterView = child
                            mainHandler.postDelayed({
                                if (htLocCounterView === child) {
                                    htLocCounterView = null
                                    if (child.visibility !=
                                        View.VISIBLE
                                    ) {
                                        child.translationX = 0f
                                    }
                                }
                            }, PRIVACY_REVEAL_MS + 80L)
                        }
                    }
                }
            }
        }
        val from = privacyRevealFractions[view]
            ?: if (view.visibility == View.VISIBLE) 1f else 0f
        val to = if (show) 1f else 0f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            applyPrivacyRevealPose(view, to)
            view.alpha = 1f
            view.visibility = if (show) View.VISIBLE else View.GONE
            geometryDirty = true
            schedule("mode-suppression-instant")
            return
        }
        // Restore is an expansion, not a pop: VISIBLE from
        // fraction ~0 beside the clock, alpha/scale/translation
        // and squeeze width all grow on the same 340ms curve.
        view.visibility = View.VISIBLE
        applyPrivacyRevealPose(view, from)
        view.alpha = from
        htModeAnimators[view] = ValueAnimator.ofFloat(from, to).apply {
            duration = PRIVACY_REVEAL_MS
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                applyPrivacyRevealPose(view, f)
                view.alpha = f
                geometryDirty = true
                schedule("mode-suppression-reveal")
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(
                    animation: android.animation.Animator,
                ) {
                    if (htModeAnimators[view] !== animation) return
                    htModeAnimators.remove(view)
                    applyPrivacyRevealPose(view, to)
                    view.alpha = 1f
                    if (!show) view.visibility = View.GONE
                    geometryDirty = true
                    schedule("mode-suppression-fade")
                }
            })
            start()
        }
        geometryDirty = true
        schedule("mode-suppression-reveal-start")
    }

    /** Fail-open restore of every HT mode view we hid. */
    private fun restoreHtModeViews() {
        runCatching {
            htLocCounterView?.let {
                it.translationX = 0f
                htLocCounterView = null
            }
            for (view in htSuppressedModeViews.toList()) {
                htModeAnimators.remove(view)?.cancel()
                clearPrivacyRevealPose(view)
                view.alpha = 1f
                view.visibility = View.VISIBLE
            }
            htSuppressedModeViews.clear()
        }
    }

    private fun findLocationLeftIcon(): Pair<ViewGroup, View>? {
        val ownHost = leftMoveContainerRef?.get()
        if (ownHost != null) {
            for (slot in arrayOf("location", "gps")) {
                val clone = leftClones[slot] ?: continue
                if (cloneFadeTargets[clone] == true) {
                    return ownHost to clone
                }
            }
        }
        val htHost = findPrivacyContainers()
            .firstOrNull { it.tag == LEFT_CONTAINER_TAG } as? ViewGroup
        if (htHost != null) {
            for (i in 0 until htHost.childCount) {
                val child = htHost.getChildAt(i)
                if (child.tag == LOC_ARROW_TAG) continue
                val slot = slotOf(child)
                if (slot == "location" || slot == "gps") {
                    // Logical activity from the right-cluster
                    // original: the HT clone stays VISIBLE
                    // through its fade-out, so visibility alone
                    // would keep DONE latched after location
                    // ends and the next session gets no arrow.
                    val logical = htLocationLogicallyActive()
                    val active = logical ?: (
                        child.visibility == View.VISIBLE ||
                            (locArrowState == LOC_ARROW_SHOWING &&
                                child === locArrowSystemIcon)
                        )
                    if (active) return htHost to child
                }
            }
        }
        return null
    }

    /** Logical visibility of the right-cluster location original. */
    private fun htLocationLogicallyActive(): Boolean? =
        htSlotLogicallyActive(LOCATION_SLOTS)

    private fun htSlotLogicallyActive(slots: Set<String>): Boolean? {
        if (rightRef?.get() == null) {
            barRef?.get()?.let { bar -> findRight(bar)?.let { setRight(it) } }
        }
        val right = rightRef?.get() as? ViewGroup ?: return null
        val originals = HashMap<String, View>()
        collectSlotViews(right, 0, originals, slots)
        val original = slots.firstNotNullOfOrNull { originals[it] }
            ?: return null
        return runCatching {
            val m = isIconVisibleMethod ?: original.javaClass.methods
                .firstOrNull { it.name == "isIconVisible" }
                ?.also { isIconVisibleMethod = it }
            m?.invoke(original) as? Boolean
        }.getOrNull()
    }

    /**
     * Reconcile the arrow state machine with current location
     * activity. Called from the privacy reconcile points only
     * (icon events / 1.2s cadence) -- never per frame.
     */
    private fun updateLocationArrow() {
        if (keyguardShowingNow()) return
        val found = findLocationLeftIcon()
        if (found == null) {
            if (locArrowState == LOC_ARROW_SHOWING &&
                locArrowView != null && !locArrowExiting &&
                ValueAnimator.areAnimatorsEnabled()
            ) {
                // 1.5.35: location ended during the arrow
                // phase -- fade the arrow in place (iOS),
                // mode icons restore alongside, squeeze
                // width follows the same fraction down.
                startLocationArrowExitFade()
            } else if (locArrowState != LOC_ARROW_IDLE &&
                !locArrowExiting
            ) {
                cancelLocationArrowIntro(restoreActive = false)
            }
            // 1.5.32: location gone -> mode icons fade back.
            updateModeSuppressionHt(locationActive = false)
            return
        }
        if (locArrowExiting) {
            cancelLocationArrowIntro(restoreActive = false)
        }
        // 1.5.32: location active -> suppress HT mode icons
        // (own-clone path handled in syncLeftClones).
        updateModeSuppressionHt(locationActive = true)
        val (host, icon) = found
        when (locArrowState) {
            LOC_ARROW_IDLE -> {
                when {
                    !Prefs.iosLocationArrow -> {
                        // Switch off: system icon as native.
                        locArrowState = LOC_ARROW_DONE
                        locArrowHost = host
                        locArrowSystemIcon = icon
                    }
                    else -> startLocationArrowIntro(host, icon)
                }
            }
            LOC_ARROW_SHOWING -> {
                if (!Prefs.iosLocationArrow) {
                    stopLocationArrowShowSystem(host, icon)
                } else if (icon !== locArrowSystemIcon ||
                    host !== locArrowHost
                ) {
                    // Icon/host recreated mid-intro (module
                    // reconcile): hide the new one, restore the
                    // old, keep the arrow and its timer.
                    restoreLocSystemIcon(active = false)
                    locArrowHost = host
                    locArrowSystemIcon = icon
                    hideLocSystemIcon(icon)
                    moveLocArrowTo(host, icon)
                } else {
                    // Re-assert the hide in case the owning
                    // module's reconcile rewrote visibility.
                    if (icon.visibility != View.GONE) {
                        icon.visibility = View.GONE
                    }
                }
            }
            else -> {
                // DONE: arrow fading out, or no-arrow steady
                // (system icon shown / switch off).
                if (locArrowView != null && !Prefs.iosLocationArrow) {
                    stopLocationArrowShowSystem(host, icon)
                } else if (locArrowView != null &&
                    (icon !== locArrowSystemIcon || host !== locArrowHost)
                ) {
                    restoreLocSystemIcon(active = false)
                    locArrowHost = host
                    locArrowSystemIcon = icon
                    hideLocSystemIcon(icon)
                    moveLocArrowTo(host, icon)
                } else {
                    if (locArrowView != null &&
                        icon.visibility != View.GONE
                    ) {
                        icon.visibility = View.GONE
                    }
                    locArrowHost = host
                    locArrowSystemIcon = icon
                }
            }
        }
    }

    private fun hideLocSystemIcon(icon: View) {
        locArrowSavedAlpha = icon.alpha
        // Own clone: cancel its fade-in so imageAlpha lands at
        // 255 for the swap; fade target stays true, so squeeze
        // measurement and animateCloneVisibility stay coherent.
        cloneFadeAnimators.remove(icon)?.cancel()
        // 1.5.34: cancelling the clone reveal froze its fraction
        // mid-animation; after the arrow swap the measure read
        // that stale fraction, squeeze stayed too small and the
        // system location icon overlapped the clock. The hidden
        // clone is logically fully shown: pin fraction 1.
        privacyRevealFractions[icon] = 1f
        icon.translationX = 0f; icon.scaleX = 1f; icon.scaleY = 1f
        (icon as? ImageView)?.imageAlpha = 255
        icon.visibility = View.GONE
    }

    private fun restoreLocSystemIcon(active: Boolean) {
        val icon = locArrowSystemIcon ?: return
        runCatching {
            icon.alpha = locArrowSavedAlpha
            if (active) {
                privacyRevealFractions[icon] = 1f
                icon.translationX = 0f
                icon.scaleX = 1f; icon.scaleY = 1f
                (icon as? ImageView)?.imageAlpha = 255
                icon.visibility = View.VISIBLE
            }
            // Inactive: leave visibility to the owning module
            // (its fade target is already false / GONE).
        }
    }

    private fun startLocationArrowIntro(
        host: ViewGroup,
        icon: View,
    ) {
        runCatching {
            val density = host.resources.displayMetrics.density
            val arrow = IosLocationArrowView(host.context).apply {
                tag = LOC_ARROW_TAG
                arrowColor = (clockRef?.get() as? TextView)
                    ?.currentTextColor ?: 0xFFFFFFFF.toInt()
                alpha = 0f
                scaleX = 0.85f
                scaleY = 0.85f
            }
            val src = icon.layoutParams
            // 1.5.38: box grows with the arrow size -- at
            // 18sp the glyph overflowed the native icon box
            // and clipped right/bottom. Native box is the
            // floor, so default 15sp geometry is unchanged
            // unless the glyph itself needs more.
            arrow.baseBoxWidthPx =
                if (src != null && src.width > 0) src.width
                else (20f * density).roundToInt()
            arrow.baseBoxHeightPx =
                if (src != null && src.height > 0) src.height
                else 0
            val lp = LinearLayout.LayoutParams(
                max(
                    arrow.baseBoxWidthPx,
                    arrow.requiredBoxWidthPx(),
                ),
                if (arrow.baseBoxHeightPx > 0) {
                    max(
                        arrow.baseBoxHeightPx,
                        arrow.requiredBoxHeightPx(),
                    )
                } else {
                    ViewGroup.LayoutParams.MATCH_PARENT
                },
            )
            // Release host clipping for the grown glyph;
            // other children keep their own boxes.
            host.clipChildren = false
            host.clipToPadding = false
            if (src is ViewGroup.MarginLayoutParams) {
                lp.marginStart = src.marginStart
                lp.marginEnd = src.marginEnd
                lp.topMargin = src.topMargin
                lp.bottomMargin = src.bottomMargin
            }
            lp.gravity = Gravity.CENTER_VERTICAL
            arrow.layoutParams = lp
            locArrowHost = host
            locArrowSystemIcon = icon
            locArrowView = arrow
            locArrowState = LOC_ARROW_SHOWING
            locArrowRevealFraction = 0f
            val generation = ++locArrowGeneration
            // 1.5.36: capture the entry geometry before the
            // arrow joins the row -- suppressed mode icons
            // ahead still occupying layout, the other icons'
            // squeeze budget, and the squeeze cap (space to
            // the minimum clock margin), so the entry pose can
            // pin the arrow to its final screen x.
            val iconIndex = host.indexOfChild(icon)
            val leaving = ArrayList<View>()
            if (Prefs.locationSuppressMode && iconIndex > 0) {
                for (i in 0 until iconIndex) {
                    val child = host.getChildAt(i)
                    if (child.visibility != View.VISIBLE) continue
                    val slot = slotOf(child) ?: continue
                    if (slot !in MODE_SLOTS) continue
                    if (cloneFadeTargets[child] == false ||
                        child in htSuppressedModeViews ||
                        htModeAnimators.containsKey(child)
                    ) {
                        leaving.add(child)
                    }
                }
            }
            locArrowEntryLeavingViews = leaving
            locArrowEntryModeBudgetPx =
                leaving.sumOf { iconBoxWidthPx(it).toDouble() }
                    .toFloat()
            locArrowEntryOtherBudgetPx = max(
                0f,
                squeezeHeldWidthPx - locArrowEntryModeBudgetPx,
            )
            locArrowEntryCapPx = runCatching {
                val bar = barRef?.get()
                val clock = clockRef?.get()
                if (bar == null || clock == null ||
                    !bar.isAttachedToWindow || clock.width <= 0
                ) {
                    Float.MAX_VALUE
                } else {
                    val loc = IntArray(2)
                    bar.getLocationOnScreen(loc)
                    val barLeft = loc[0].toFloat()
                    val barRight = barLeft + bar.width
                    clock.getLocationOnScreen(loc)
                    val clockLeft0 =
                        (loc[0] - appliedClockOffset).roundToInt()
                            .toFloat()
                    val rtl = bar.layoutDirection ==
                        View.LAYOUT_DIRECTION_RTL
                    val minMargin = CLOCK_MIN_MARGIN_DP * density
                    val space = if (!rtl) {
                        (clockLeft0 + cachedTargetClock) -
                            (barLeft + minMargin)
                    } else {
                        (barRight - minMargin) -
                            (clockLeft0 + clock.width +
                                cachedTargetClock)
                    }
                    min(
                        MAX_SQUEEZE_DP * density,
                        max(0f, space),
                    )
                }
            }.getOrDefault(Float.MAX_VALUE)
            hideLocSystemIcon(icon)
            val index = host.indexOfChild(icon)
            host.addView(arrow, if (index >= 0) index else host.childCount)
            // 1.5.36: pinned entry pose before first draw --
            // fraction 0 at the final screen x, invisible;
            // the animator below fades/scales it in place
            // while the clock squeezes away from it.
            applyLocArrowEntryPose(arrow, 0f)
            if (ValueAnimator.areAnimatorsEnabled()) {
                locArrowAnimator?.cancel()
                locArrowAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = PRIVACY_REVEAL_MS
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener {
                        val v = it.animatedValue as Float
                        locArrowRevealFraction = v
                        applyLocArrowEntryPose(arrow, v)
                        arrow.alpha = v
                        geometryDirty = true
                        schedule("ios-location-arrow-reveal")
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(
                            animation: android.animation.Animator,
                        ) {
                            if (locArrowAnimator !== animation) return
                            locArrowAnimator = null
                            locArrowRevealFraction = 1f
                            applyLocArrowEntryPose(arrow, 1f)
                            arrow.alpha = 1f
                            if (arrow.translationX == 0f) {
                                clearLocArrowEntryCapture()
                            } else {
                                // Leaving mode icon ends after
                                // us (restarted animator): keep
                                // the pin until it goes GONE,
                                // then land exactly native.
                                val gen = locArrowGeneration
                                mainHandler.postDelayed({
                                    if (gen == locArrowGeneration &&
                                        locArrowView === arrow &&
                                        !locArrowExiting
                                    ) {
                                        applyLocArrowEntryPose(
                                            arrow, 1f,
                                        )
                                        if (arrow.translationX ==
                                            0f
                                        ) {
                                            clearLocArrowEntryCapture()
                                        }
                                    }
                                }, PRIVACY_REVEAL_MS)
                            }
                            geometryDirty = true
                            schedule("ios-location-arrow-reveal-end")
                        }
                    })
                    start()
                }
            } else {
                locArrowRevealFraction = 1f
                applyLocArrowEntryPose(arrow, 1f)
                arrow.alpha = 1f
                clearLocArrowEntryCapture()
            }
            mainHandler.removeCallbacks(locArrowSwapRunnable)
            mainHandler.postDelayed(
                locArrowSwapRunnable, Prefs.iosLocationArrowDurationSec * 1_000L,
            )
            // Squeeze must include the arrow box from this
            // cycle (HT path measures it in place of the GONE
            // location clone).
            geometryDirty = true
            if (DEBUG_DIAG) {
                Log.i(
                    Prefs.TAG,
                    "ios location arrow showing host=${host.tag} " +
                        "gen=$generation",
                )
            }
        }.onFailure {
            // Fail-open: system icon straight back, no arrow.
            Log.w(Prefs.TAG, "ios location arrow start failed", it)
            cancelLocationArrowIntro(restoreActive = true)
            locArrowState = LOC_ARROW_DONE
        }
    }

    private fun moveLocArrowTo(host: ViewGroup, icon: View) {
        val arrow = locArrowView ?: return
        runCatching {
            (arrow.parent as? ViewGroup)?.removeView(arrow)
            val index = host.indexOfChild(icon)
            host.addView(arrow, if (index >= 0) index else host.childCount)
        }
    }

    /**
     * 2s elapsed: arrow fades out, then is removed and the
     * system location icon restored in the same box (atomic
     * swap, squeeze width unchanged) for the rest of the
     * session. State DONE first so reconcile points never
     * re-hide the restored icon; the fade-end swap is
     * generation-guarded against location ending mid-fade.
     */
    private fun finishLocationArrowIntro() {
        if (locArrowState != LOC_ARROW_SHOWING) return
        locArrowState = LOC_ARROW_DONE
        val arrow = locArrowView ?: run {
            restoreLocSystemIcon(active = true)
            return
        }
        val generation = locArrowGeneration
        fun swapToSystem() {
            if (generation != locArrowGeneration) return
            if (locArrowView !== arrow) return
            runCatching {
                (arrow.parent as? ViewGroup)?.removeView(arrow)
            }
            locArrowView = null
            locArrowRevealFraction = 0f
            restoreLocSystemIcon(active = true)
            geometryDirty = true
            schedule("ios-location-arrow-done")
        }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            swapToSystem()
            return
        }
        locArrowAnimator?.cancel()
        locArrowAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = LOC_ARROW_FADE_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val v = it.animatedValue as Float
                // Squeeze budget stays full through the swap:
                // arrow fraction is the budget, system icon
                // takes over at fraction 1 (see restore).
                locArrowRevealFraction = 1f
                arrow.alpha = v
                val scale = 0.85f + 0.15f * v
                arrow.scaleX = scale
                arrow.scaleY = scale
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(
                    animation: android.animation.Animator,
                ) {
                    swapToSystem()
                }
            })
            start()
        }
    }

    /**
     * Switch turned off mid-session: arrow removed, system
     * location icon shown for the rest of this session (state
     * DONE with no arrow, so toggling back on does not replay
     * until the next location session).
     */
    private fun stopLocationArrowShowSystem(host: ViewGroup, icon: View) {
        locArrowGeneration++
        clearLocArrowEntryCapture()
        mainHandler.removeCallbacks(locArrowSwapRunnable)
        locArrowAnimator?.cancel()
        locArrowAnimator = null
        runCatching {
            (locArrowView?.parent as? ViewGroup)?.removeView(locArrowView)
        }
        locArrowView = null
        locArrowRevealFraction = 0f
        restoreLocSystemIcon(active = true)
        locArrowHost = host
        locArrowSystemIcon = icon
        locArrowState = LOC_ARROW_DONE
        geometryDirty = true
        schedule("ios-location-arrow-off")
    }

    /**
     * 1.5.35: location ended while the arrow was showing.
     * Fade in place with the exit pose (counter-translation
     * cancels layout push + squeeze release), fraction drives
     * the squeeze budget down on the same curve, then remove.
     * Generation-guarded; reappearing location cancels via
     * cancelLocationArrowIntro in updateLocationArrow.
     */
    private fun startLocationArrowExitFade() {
        val arrow = locArrowView ?: return
        runCatching {
            locArrowExiting = true
            clearLocArrowEntryCapture()
            locArrowState = LOC_ARROW_IDLE
            val generation = ++locArrowGeneration
            mainHandler.removeCallbacks(locArrowSwapRunnable)
            locArrowAnimator?.cancel()
            var push = 0f
            for (other in leftClones.values) {
                if (cloneFadeTargets[other] == true &&
                    cloneFadeAnimators[other] != null
                ) {
                    push = max(push, privacyRevealBoxWidthPx(other))
                }
            }
            for (other in htSuppressedModeViews) {
                push = max(push, privacyRevealBoxWidthPx(other))
            }
            privacyExitCounterPx[arrow] = push
            val from = locArrowRevealFraction.coerceIn(0f, 1f)
            locArrowAnimator = ValueAnimator.ofFloat(from, 0f).apply {
                duration = PRIVACY_REVEAL_MS
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener {
                    val f = it.animatedValue as Float
                    locArrowRevealFraction = f
                    applyPrivacyRevealPose(arrow, f)
                    arrow.alpha = f
                    geometryDirty = true
                    schedule("ios-location-arrow-exit")
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(
                        animation: android.animation.Animator,
                    ) {
                        if (generation != locArrowGeneration) return
                        if (locArrowAnimator !== animation) return
                        locArrowAnimator = null
                        locArrowExiting = false
                        privacyExitCounterPx.remove(arrow)
                        runCatching {
                            (arrow.parent as? ViewGroup)
                                ?.removeView(arrow)
                        }
                        if (locArrowView === arrow) {
                            locArrowView = null
                        }
                        locArrowRevealFraction = 0f
                        locArrowHost = null
                        locArrowSystemIcon = null
                        geometryDirty = true
                        schedule("ios-location-arrow-exit-end")
                    }
                })
                start()
            }
        }.onFailure {
            Log.w(Prefs.TAG, "ios location arrow exit failed", it)
            cancelLocationArrowIntro(restoreActive = false)
        }
    }

    /**
     * Location ended / teardown / fail-open: arrow removed at
     * once, timer cancelled, state back to IDLE. The system
     * icon is only re-shown when [restoreActive] (it is still
     * logically active); otherwise its owner keeps it hidden.
     */
    private fun cancelLocationArrowIntro(restoreActive: Boolean) {
        locArrowGeneration++
        locArrowExiting = false
        clearLocArrowEntryCapture()
        locArrowView?.let { privacyExitCounterPx.remove(it) }
        mainHandler.removeCallbacks(locArrowSwapRunnable)
        locArrowAnimator?.cancel()
        locArrowAnimator = null
        runCatching {
            (locArrowView?.parent as? ViewGroup)?.removeView(locArrowView)
        }
        locArrowView = null
        locArrowRevealFraction = 0f
        restoreLocSystemIcon(active = restoreActive)
        locArrowHost = null
        locArrowSystemIcon = null
        locArrowState = LOC_ARROW_IDLE
    }

    /**
     * Fail-open / switch off / yield: clones removed, pristine
     * block list re-applied so right-cluster icons return.
     */
    private fun teardownLeftMove() {
        // 1.5.25: arrow hosted in our container dies with it;
        // an arrow on HyperTweak's container is untouched.
        if (locArrowHost != null &&
            locArrowHost === leftMoveContainerRef?.get()
        ) {
            cancelLocationArrowIntro(restoreActive = false)
        }
        val hadClones = leftClones.isNotEmpty()
        for ((_, clone) in leftClones) {
            unregisterDarkReceiver(clone)
            runCatching { (clone.parent as? ViewGroup)?.removeView(clone) }
        }
        leftClones.clear()
        leftMoveContainerRef?.get()?.let { container ->
            runCatching {
                container.translationX = 0f
                container.translationY = 0f
                container.alpha = 1f
                container.visibility = View.VISIBLE
                (container.parent as? ViewGroup)?.removeView(container)
            }
        }
        leftMoveContainerRef = null
        mainContainerKeyguardHidden = false
        leftMoveLogged = false
        leftMoveMissingLogged = false
        if (hadClones) {
            reapplyBlockList()
            Log.i(Prefs.TAG, "privacy left move teardown, blocklist restored")
        }
    }

    // ------------------------------------- keyguard left-move (1.4.8)

    /**
     * Lockscreen scope, adapted from HyperTweak LeftContainerHooker
     * (GPL-3.0): capture MiuiKeyguardStatusBarView via its
     * controller, render the same selected clones in a container
     * overlaying keyguard_left_frame right after the keyguard
     * clock (host views are never reparented), hide right
     * originals through the keyguard manager block list.
     * Fail-open: any missing piece leaves the lockscreen native.
     */
    private fun hookKeyguardLeftMove(classLoader: ClassLoader) {
        val controllerClass = Class.forName(
            "com.android.systemui.statusbar.phone.KeyguardStatusBarViewController",
            false, classLoader,
        )
        val attached = controllerClass.declaredMethods.firstOrNull {
            it.name == "onViewAttached" && it.parameterTypes.isEmpty()
        } ?: return
        attached.isAccessible = true
        hook(attached) { chain ->
            val result = chain.proceed()
            runCatching { captureKeyguard(chain.thisObject) }
                .onFailure {
                    Log.w(Prefs.TAG, "keyguard left capture failed", it)
                }
            geometryDirty = true
            leftReconcileDirty = true
            schedule("privacy-left-kg-attached")
            result
        }
        val detached = controllerClass.declaredMethods.firstOrNull {
            it.name == "onViewDetached" && it.parameterTypes.isEmpty()
        }
        if (detached != null) {
            detached.isAccessible = true
            hook(detached) { chain ->
                runCatching { teardownKeyguardLeftMove() }
                val result = chain.proceed()
                // 1.5.3: unlock detaches the keyguard layer;
                // restore the main container immediately.
                postMain {
                    runCatching {
                        cachedKeyguardShowingMs = 0L
                        applyMainContainerKeyguardGate("kg-ctrl-detach")
                        if (!keyguardShowingNow()) {
                            leftReconcileDirty = true
                            geometryDirty = true
                            schedule("kg-unlock")
                        }
                        dumpLockState("kg-ctrl-detach")
                    }
                }
                result
            }
        }
        // 1.5.2: capture EVERY MiuiKeyguardStatusBarView instance
        // at inflate/attach, not only via the controller. The
        // lockscreen and AOD may use different instances (or the
        // controller attaches before our hook installs); a clone
        // container in an uncaptured instance was invisible to
        // the old single-frame sweep.
        val viewClass = runCatching {
            Class.forName(
                "com.android.systemui.statusbar.phone.MiuiKeyguardStatusBarView",
                false, classLoader,
            )
        }.getOrNull() ?: return
        for (name in listOf("onFinishInflate", "onAttachedToWindow")) {
            val m = viewClass.declaredMethods.firstOrNull {
                it.name == name && it.parameterTypes.isEmpty()
            } ?: continue
            m.isAccessible = true
            hook(m) { chain ->
                val result = chain.proceed()
                runCatching {
                    (chain.thisObject as? ViewGroup)?.let {
                        captureKeyguardView(it)
                    }
                }.onFailure {
                    Log.w(Prefs.TAG, "keyguard view capture failed", it)
                }
                geometryDirty = true
                leftReconcileDirty = true
                schedule("privacy-left-kg-view")
                result
            }
        }
    }

    private fun captureKeyguard(controller: Any?) {
        if (controller == null) return
        val view = hierarchyField(controller.javaClass, "mView")
            ?.get(controller) as? ViewGroup ?: return
        captureKeyguardView(view)
    }

    private fun captureKeyguardView(view: ViewGroup) {
        if (view.javaClass.name !=
            "com.android.systemui.statusbar.phone.MiuiKeyguardStatusBarView"
        ) return
        // 1.5.2: remember every instance (lockscreen + AOD).
        kgRootRefs.removeAll { it.get() == null }
        if (kgRootRefs.none { it.get() === view }) {
            kgRootRefs.add(WeakReference(view))
        }
        // 1.5.3: attach/detach of any keyguard instance (lock,
        // unlock, AOD entry/exit) re-applies the main gate.
        if (kgAttachListened.add(view)) {
            runCatching {
                view.addOnAttachStateChangeListener(
                    object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) {
                            postMain {
                                runCatching {
                                    cachedKeyguardShowingMs = 0L
                                    applyMainContainerKeyguardGate(
                                        "kg-attach",
                                    )
                                    if (!kgClonesActive()) {
                                        sweepKeyguardOrphans(
                                            force = true,
                                        )
                                    }
                                    dumpLockState("kg-attach")
                                }
                            }
                        }

                        override fun onViewDetachedFromWindow(v: View) {
                            postMain {
                                runCatching {
                                    cachedKeyguardShowingMs = 0L
                                    applyMainContainerKeyguardGate(
                                        "kg-detach",
                                    )
                                    if (!keyguardShowingNow()) {
                                        leftReconcileDirty = true
                                        geometryDirty = true
                                        schedule("kg-unlock")
                                    }
                                    dumpLockState("kg-detach")
                                }
                            }
                        }
                    },
                )
            }
        }
        // 1.5.0: capture frame/clock FIRST. The old order returned
        // early when manager/group was not ready at attach time,
        // leaving kgFrameRef null forever -- orphan sweep then
        // silently no-oped and HOME-mode lockscreen clones stayed.
        fun id(name: String): Int =
            view.resources.getIdentifier(name, "id", "com.android.systemui")
        val frame = view.findViewById<View>(id("keyguard_left_frame"))
            as? ViewGroup
        val clock = view.findViewById<View>(id("keyguard_clock"))
        if (frame != null) kgFrameRef = WeakReference(frame)
        if (clock != null) kgClockRef = WeakReference(clock)
        val manager = hierarchyField(view.javaClass, "mTintedIconManager")
            ?.get(view)
        if (manager != null) {
            kgManagerRef = WeakReference(manager)
            val right = hierarchyField(manager.javaClass, "mGroup")
                ?.get(manager) as? ViewGroup
            if (right != null) kgRightRef = WeakReference(right)
        }
        // Strict scope: HOME/OFF (or lock-hide) never renders
        // keyguard clones. Deep sweep on capture across ALL known
        // keyguard roots, in case a container ended up outside
        // keyguard_left_frame or in another (AOD) instance.
        if (!kgClonesActive()) {
            sweepKeyguardOrphans(deepRoot = view)
            ensureKeyguardBlockList()
        } else {
            restoreKgLockHideAlpha()
        }
        // 1.5.3: capture implies lockscreen/AOD is (becoming)
        // visible; gate the main container right away.
        cachedKeyguardShowingMs = 0L
        applyMainContainerKeyguardGate("kg-capture")
        dumpLockState("kg-capture")
    }

    /**
     * 1.5.2: remove own-tagged containers from EVERY captured
     * keyguard root/frame (lockscreen + AOD instances), then, if
     * lock-hide is on, alpha-lock any remaining left-side
     * selected-slot icon view in those trees. Device proof the
     * residue is ours: disabling the module removes the mute
     * beside the carrier. The old sweep searched only the single
     * kgFrameRef instance and ran only on geometry frames, which
     * do not run while locked/dozing.
     */
    private fun sweepKeyguardOrphans(
        deepRoot: View? = null,
        force: Boolean = false,
    ) {
        if (kgClonesActive()) return
        // Geometry-path calls are throttled (deep tree walk must
        // not ride the animation loop); capture/settings/icon
        // events force an immediate sweep.
        val nowMs = SystemClock.uptimeMillis()
        if (!force && deepRoot == null &&
            nowMs - lastKgSweepMs < 1000L
        ) {
            return
        }
        // 1.5.13: forced sweeps (visibility/icon events, shade
        // pulls fire several) also get a floor; a skipped force
        // re-runs once trailing so lock-hide still lands.
        if (force && deepRoot == null &&
            nowMs - lastKgSweepMs < 250L
        ) {
            if (!kgSweepTrailingPosted) {
                kgSweepTrailingPosted = true
                mainHandler.postDelayed({
                    kgSweepTrailingPosted = false
                    sweepKeyguardOrphans(force = true)
                }, 260L)
            }
            return
        }
        lastKgSweepMs = nowMs
        var removed = false
        // Known container wherever it ended up parented.
        kgContainerRef?.get()?.let { container ->
            if (container.parent != null) {
                runCatching {
                    // 1.5.3: GONE first, then remove -- no frame
                    // may draw it between sweep and detach.
                    container.visibility = View.GONE
                    (container.parent as? ViewGroup)?.removeView(container)
                }
                removed = true
            }
        }
        val roots = LinkedHashSet<View>()
        deepRoot?.let { roots.add(it) }
        kgRootRefs.removeAll { it.get() == null }
        for (ref in kgRootRefs) ref.get()?.let { roots.add(it) }
        kgFrameRef?.get()?.let { roots.add(it) }
        for (root in roots) {
            val orphans = mutableListOf<View>()
            collectByTag(root, OWN_LEFT_CONTAINER_TAG, 0, orphans)
            for (orphan in orphans) {
                runCatching {
                    orphan.visibility = View.GONE
                    (orphan.parent as? ViewGroup)?.removeView(orphan)
                }
                if (orphan.parent == null) removed = true
            }
        }
        if (removed) {
            kgClones.clear()
            kgContainerRef = null
            kgLogged = false
            // Right originals back: pristine list only (lock-hide
            // re-blocks selected slots via ensureKeyguardBlockList).
            reapplyBlockList(kgManagerRef?.get(), kgPristineBlockList)
            Log.i(
                Prefs.TAG,
                "privacy left move keyguard orphan swept " +
                    "(scope=${Prefs.privacyLeftMode} " +
                    "lockHide=${Prefs.privacyLockHide} roots=${roots.size})",
            )
        }
        if (Prefs.privacyLockHide) {
            applyKgLockHideAlpha(roots)
        } else {
            restoreKgLockHideAlpha()
        }
        // 1.5.3: the residue may not be in a keyguard tree at
        // all (main-bar show-through); gate + dump every sweep.
        applyMainContainerKeyguardGate("sweep")
        dumpLockState("sweep")
    }

    private fun collectByTag(
        view: View,
        tag: String,
        depth: Int,
        out: MutableList<View>,
    ) {
        if (view.tag == tag) {
            out.add(view)
            return
        }
        if (view !is ViewGroup || depth >= 12) return
        for (i in 0 until view.childCount) {
            collectByTag(view.getChildAt(i), tag, depth + 1, out)
        }
    }

    /**
     * Lock-hide left-side guarantee: any selected-slot icon view
     * inside a keyguard tree but outside the right cluster (own
     * clone that escaped removal, HyperTweak clone container, or
     * a native left copy beside the carrier / in AOD) is
     * alpha-locked to 0. Views are never removed unless ours;
     * alpha is restored when lock-hide turns off. Event-driven
     * only (capture/settings/icon events/geometry reconcile),
     * never on the animation frame path.
     */
    private fun applyKgLockHideAlpha(roots: Set<View>) {
        val selected = Prefs.selectedLeftSlots().toSet()
        if (selected.isEmpty()) return
        val right = kgRightRef?.get()
        var locked = 0
        for (root in roots) {
            val hits = mutableListOf<View>()
            collectKgLeftIcons(root, right, selected, 0, hits)
            for (hit in hits) {
                if (hit !in kgAlphaLockedViews) {
                    kgAlphaSaved[hit] = hit.alpha
                    kgAlphaLockedViews.add(hit)
                    locked++
                }
                if (hit.alpha != 0f) setPrivacyAlpha(hit, 0f)
            }
        }
        if (locked > 0) {
            refreshPrivacyLockActive()
            Log.i(
                Prefs.TAG,
                "privacy lock hide left alpha-locked=$locked " +
                    "total=${kgAlphaLockedViews.size}",
            )
        }
    }

    private fun collectKgLeftIcons(
        view: View,
        right: View?,
        selected: Set<String>,
        depth: Int,
        out: MutableList<View>,
    ) {
        if (view === right) return
        // HyperTweak's container: hide whole, never remove it.
        if (view.tag == LEFT_CONTAINER_TAG) {
            out.add(view)
            return
        }
        val slot = slotOf(view)
        if (slot != null && slot in selected) {
            out.add(view)
            return
        }
        if (view !is ViewGroup || depth >= 12) return
        for (i in 0 until view.childCount) {
            collectKgLeftIcons(
                view.getChildAt(i), right, selected, depth + 1, out,
            )
        }
    }

    private fun restoreKgLockHideAlpha() {
        if (kgAlphaLockedViews.isEmpty()) return
        val views = kgAlphaLockedViews.toList()
        kgAlphaLockedViews.clear()
        refreshPrivacyLockActive()
        for (view in views) {
            runCatching {
                setPrivacyAlpha(view, kgAlphaSaved[view] ?: 1f)
            }
        }
        kgAlphaSaved.clear()
    }

    private fun updateKeyguardLeftMove() {
        if (!kgClonesActive()) {
            if (kgClones.isNotEmpty() || kgContainerRef?.get() != null) {
                teardownKeyguardLeftMove()
            }
            sweepKeyguardOrphans()
            ensureKeyguardBlockList()
            return
        }
        val frame = kgFrameRef?.get() ?: return
        val clock = kgClockRef?.get() ?: return
        val right = kgRightRef?.get() ?: return
        if (!frame.isAttachedToWindow) return
        val nowMs = SystemClock.uptimeMillis()
        if (lastKgReconcileMs != 0L && !leftReconcileDirty &&
            nowMs - lastKgReconcileMs < LEFT_MOVE_RECONCILE_MS
        ) {
            return
        }
        // Yield to a populated HyperTweak keyguard container.
        val ht = findByTag(frame, LEFT_CONTAINER_TAG, 0)
        if (ht is ViewGroup && ht.childCount > 0) {
            if (kgClones.isNotEmpty() || kgContainerRef?.get() != null) {
                teardownKeyguardLeftMove()
            }
            return
        }
        lastKgReconcileMs = nowMs
        restoreKgLockHideAlpha()
        val container = ensureKeyguardContainer(frame, clock)
        syncLeftClones(
            right, container,
            clones = kgClones,
            pristine = kgPristineBlockList,
            manager = kgManagerRef?.get(),
            onChanged = {
                reapplyBlockList(kgManagerRef?.get(), kgPristineBlockList)
            },
        )
        syncCloneTint()
        // Lock-hide just turned off: desired list shrinks back
        // to clone slots even if no clone changed this pass.
        ensureKeyguardBlockList()
        if (!kgLogged && kgClones.isNotEmpty()) {
            kgLogged = true
            Log.i(
                Prefs.TAG,
                "privacy left move keyguard clones " +
                    "slots=${kgClones.keys.sorted()}",
            )
        }
    }

    private fun ensureKeyguardContainer(
        frame: ViewGroup,
        clock: View,
    ): LinearLayout {
        val density = frame.resources.displayMetrics.density
        val marginStart = clock.left + clock.width +
            (Prefs.privacyLeftMarginDp * density).roundToInt()
        kgContainerRef?.get()?.let { existing ->
            if (existing.parent === frame) {
                (existing.layoutParams as? ViewGroup.MarginLayoutParams)
                    ?.let { lp ->
                        if (lp.marginStart != marginStart) {
                            lp.marginStart = marginStart
                            existing.layoutParams = lp
                        }
                    }
                return existing
            }
            (existing.parent as? ViewGroup)?.removeView(existing)
        }
        val container = LinearLayout(frame.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = OWN_LEFT_CONTAINER_TAG
            layoutParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START or Gravity.CENTER_VERTICAL,
            ).apply { this.marginStart = marginStart }
        }
        frame.addView(container)
        kgContainerRef = WeakReference(container)
        return container
    }

    private fun teardownKeyguardLeftMove() {
        val hadClones = kgClones.isNotEmpty()
        for ((_, clone) in kgClones) {
            unregisterDarkReceiver(clone, kgManagerRef?.get())
            runCatching { (clone.parent as? ViewGroup)?.removeView(clone) }
        }
        kgClones.clear()
        kgContainerRef?.get()?.let { container ->
            runCatching { (container.parent as? ViewGroup)?.removeView(container) }
        }
        kgContainerRef = null
        kgLogged = false
        sweepKeyguardOrphans()
        if (hadClones) {
            reapplyBlockList(kgManagerRef?.get(), kgPristineBlockList)
            Log.i(Prefs.TAG, "privacy left move keyguard teardown")
        }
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
        if (!hide) { privacyLockHide = false; refreshPrivacyLockActive() }
        // 1.4.5: fade BOTH left-move containers (HyperTweak's and
        // our own) so island hide works whichever module moved
        // the icons; normally only one exists.
        val containers = findPrivacyContainers()
        val previous = privacyContainerRefs.mapNotNull { it.get() }
        if (previous.size != containers.size ||
            previous.zip(containers).any { (a, b) -> a !== b }
        ) {
            privacyAnimator?.cancel()
            privacyAnimator = null
            for (old in previous) {
                if (containers.none { it === old }) {
                    runCatching { setPrivacyAlpha(old, 1f) }
                    // 1.5.22: a container leaving the cached set
                    // must not keep our squeeze/lift components
                    // (review P2-3); restore lists no longer
                    // cover it once replaced.
                    if (old.tag == LEFT_CONTAINER_TAG) {
                        if (old.translationX != 0f) old.translationX = 0f
                        if (old.translationY != 0f) old.translationY = 0f
                    }
                }
            }
            privacyContainerRefs = containers.map { WeakReference(it) }
            privacyTargetAlpha = -1f // force apply on the new set
            if (containers.isNotEmpty() && !privacyLoggedContainer) {
                privacyLoggedContainer = true
                Log.i(
                    Prefs.TAG,
                    "privacy hide containers=" +
                        containers.joinToString { "${it.tag}:${privacyContainerSlots(it)}" },
                )
            }
        }
        if (containers.isNotEmpty()) {
            // 1.5.9: pre-draw guard only while actually hiding.
            // It was attached permanently, so every status-bar
            // draw paid a callback even with icons shown.
            if (hide) {
                for (container in containers) attachPrivacyGuard(container)
            } else if (privacyGuardListeners.isNotEmpty()) {
                detachPrivacyGuards()
            }
            if (hide) {
                privacyAnimatedAlpha = min(
                    privacyAnimatedAlpha,
                    containers.minOf { it.alpha },
                )
                privacyLockHide = true
                refreshPrivacyLockActive()
            }
            if (privacyTargetAlpha != target ||
                (privacyAnimator == null &&
                    containers.any { abs(it.alpha - target) > 0.01f })
            ) {
                privacyTargetAlpha = target
                animatePrivacyAlpha(containers, target)
            }
        } else if (previous.isNotEmpty()) {
            // Containers vanished: nothing to restore, drop refs.
            privacyAnimator?.cancel()
            privacyAnimator = null
            detachPrivacyGuards()
            privacyLockHide = false
            refreshPrivacyLockActive()
            privacyContainerRefs = emptyList()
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
                { geometryDirty = true; schedule("privacy-state") },
                MARGIN_STATE_DEBOUNCE_MS + 20L,
            )
        } else if (now - pendingPrivacySinceMs >= MARGIN_STATE_DEBOUNCE_MS) {
            privacyIslandPresent = rawPresent
            pendingPrivacyPresent = null
            if (DEBUG_DIAG) Log.i(Prefs.TAG, "privacy hide islandPresent=$privacyIslandPresent")
        }
        return privacyIslandPresent
    }

    private fun findPrivacyContainers(): List<View> {
        // 1.4.6: reuse attached cached containers; full tag scan
        // at most every 500ms instead of every frame.
        // 1.5.9: the cached list is returned as-is -- the old
        // mapNotNull+filter rebuilt two lists on every call,
        // and this is called from both privacy updates and the
        // keyguard gate on the geometry path.
        val nowMs = SystemClock.uptimeMillis()
        val cached = cachedPrivacyContainers
        if (cached.isNotEmpty() &&
            nowMs - lastPrivacyScanMs < PRIVACY_SCAN_MS &&
            cached.all { it.isAttachedToWindow }
        ) {
            return cached
        }
        // 1.5.5: empty cache previously bypassed the throttle,
        // so with no left-move container the whole status bar
        // was tag-scanned on every 64ms geometry refresh.
        // Empty-result scans now throttle to 500ms (a container
        // appearing is picked up within half a second).
        if (cached.isEmpty() && lastPrivacyScanMs != 0L &&
            nowMs - lastPrivacyScanMs < 500L
        ) {
            return cached
        }
        lastPrivacyScanMs = nowMs
        val bar = barRef?.get() ?: return cached
        val found = mutableListOf<View>()
        // Two fixed tags, unrolled (no listOf allocation).
        for (pass in 0..1) {
            val tag = if (pass == 0) LEFT_CONTAINER_TAG
                else OWN_LEFT_CONTAINER_TAG
            // Fast path: sibling of the clock in the left container.
            var hit: View? = null
            val clockParent = clockRef?.get()?.parent as? ViewGroup
            if (clockParent != null) {
                for (i in 0 until clockParent.childCount) {
                    val child = clockParent.getChildAt(i)
                    if (child.tag == tag) { hit = child; break }
                }
            }
            if (hit == null) hit = findByTag(bar, tag, 0)
            if (hit != null && found.none { it === hit }) found.add(hit)
        }
        cachedPrivacyContainers = found
        return found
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

    private val slotMethods = HashMap<Class<*>, Method?>()

    private fun slotOf(view: View): String? {
        // 1.5.13: HashMap.getOrPut recomputes when the cached
        // value is null, so every non-icon view class re-ran the
        // reflective getSlot walk (interfaces + superclasses,
        // throwing per level) on EVERY keyguard sweep. Device
        // log 2026-12-20: six MIUIScout main-thread warnings,
        // 2.5-5.0s messages, all stacked in slotOf via
        // collectKgLeftIcons. Cache nulls explicitly.
        if (slotMethods.containsKey(view.javaClass)) {
            val cached = slotMethods[view.javaClass] ?: return null
            return runCatching { cached.invoke(view) as? String }
                .getOrNull()
        }
        val getter = slotMethods.getOrPut(view.javaClass) {
            var c: Class<*>? = view.javaClass
            var found: Method? = null
            while (c != null && found == null) {
                val current = c
                found = current.interfaces.firstNotNullOfOrNull { iface ->
                    runCatching { iface.getMethod("getSlot") }.getOrNull()
                } ?: runCatching { current.getMethod("getSlot") }.getOrNull()
                c = c.superclass
            }
            found
        } ?: return null
        return runCatching { getter.invoke(view) as? String }.getOrNull()
    }

    private fun animatePrivacyAlpha(containers: List<View>, target: Float) {
        privacyAnimator?.cancel()
        val start = containers.minOfOrNull { it.alpha } ?: target
        if (!ValueAnimator.areAnimatorsEnabled() ||
            containers.all { abs(it.alpha - target) < 0.01f }
        ) {
            privacyAnimatedAlpha = target
            for (container in containers) setPrivacyAlpha(container, target)
            privacyAnimator = null
            return
        }
        privacyAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = PRIVACY_FADE_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val value = it.animatedValue as Float
                privacyAnimatedAlpha = value
                for (container in containers) setPrivacyAlpha(container, value)
            }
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
        if (privacyGuardListeners.containsKey(container)) return
        // New container: fresh guard budget (matches pre-1.4.5
        // single-container behaviour where attach reset these).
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
        privacyGuardListeners[container] = listener
        runCatching { container.viewTreeObserver.addOnPreDrawListener(listener) }
    }

    private fun detachPrivacyGuards() {
        for ((view, listener) in privacyGuardListeners.entries.toList()) {
            runCatching {
                if (view.viewTreeObserver.isAlive) {
                    view.viewTreeObserver.removeOnPreDrawListener(listener)
                }
            }
        }
        privacyGuardListeners.clear()
        privacyGuardDisabled = false
        privacyGuardCorrections = 0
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
        // 1.4.6: slot traversal throttled like the left-move
        // reconcile; guards keep already-hidden icons hidden.
        val nowMs = SystemClock.uptimeMillis()
        if (ccHiddenAlphas.isNotEmpty() &&
            nowMs - lastCcPrivacyMs < LEFT_MOVE_RECONCILE_MS
        ) {
            return
        }
        lastCcPrivacyMs = nowMs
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
            privacyLockActive = true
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
        refreshPrivacyLockActive()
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
        // 1.5.24 fail-open: never leave the system location
        // icon hidden behind a dead arrow.
        runCatching { cancelLocationArrowIntro(restoreActive = true) }
        runCatching {
            privacyAnimator?.cancel()
            privacyAnimator = null
            privacyTargetAlpha = 1f
            privacyLockHide = false
            privacyLockActive = false
            privacyAnimatedAlpha = 1f
            detachPrivacyGuards()
            for (ref in privacyContainerRefs) ref.get()?.let {
                setPrivacyAlpha(it, 1f)
                // 1.5.11: fail-open also drops the clock-lift
                // component (covers HyperTweak's container,
                // which teardownLeftMove does not own).
                if (it.translationY != 0f) it.translationY = 0f
                // 1.5.21: and the squeeze X component (this list
                // plus restoreImmediate's cache list = union).
                if (it.tag == LEFT_CONTAINER_TAG &&
                    it.translationX != 0f
                ) {
                    it.translationX = 0f
                }
            }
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
        private const val KEYGUARD_VIEW_CLASS =
            "com.android.systemui.statusbar.phone.MiuiKeyguardStatusBarView"
        private const val SHADE_WINDOW_CLASS =
            "com.android.systemui.shade.NotificationShadeWindowView"
        private val TOUCH_OBSERVE_CLASSES = setOf(
            ISLAND_ROOT_CLASS, CONTENT_VIEW_CLASS, STATUS_BAR_CLASS,
        )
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
        // 1.5.21 privacy squeeze cap: about two icons' worth.
        // iOS squeezes for one location arrow; beyond this the
        // clock would travel implausibly far for a full icon row.
        private const val MAX_SQUEEZE_DP = 40f
        // 1.4.9 critically-damped base-offset spring: omega=20
        // rad/s (stiffness omega^2, damping 2*omega), no overshoot.
        private const val SMOOTH_STIFFNESS = 400f
        private const val SMOOTH_DAMPING = 40f
        // 1.5.7 right-cluster spring: back to omega=20 critically
        // damped, identical to the clock, so both sides move in
        // normalised sync without the omega=26 fling. Velocity
        // capped; large one-frame target jumps shed most of the
        // inherited velocity. Still no overshoot by construction.
        private const val RIGHT_STIFFNESS = 400f
        private const val RIGHT_DAMPING = 40f
        private const val RIGHT_MAX_VEL_DP_PER_SEC = 380f
        private const val RIGHT_JUMP_SHED_DP = 40f
        private const val RIGHT_JUMP_VEL_KEEP = 0.3f
        private const val MARGIN_STATE_DEBOUNCE_MS = 80L
        private const val GEOMETRY_HOLD_MS = 400L
        private const val OUTLIER_TOLERANCE_DP = 48f
        // HyperTweak LeftContainerHooker.CONTAINER_TAG (verified in
        // hypertweak-src): the left-moved icon container after the
        // clock. Exact tag match only -- never guess siblings.
        private const val LEFT_CONTAINER_TAG = "hypertweak_left_container"
        // 1.4.5 our own left-move container (see updatePrivacyLeftMove).
        private const val OWN_LEFT_CONTAINER_TAG = "hypertlovez_left_container"
        private const val PRIVACY_FADE_MS = 200L
        // 1.5.33 unified privacy reveal/expansion duration.
        private const val PRIVACY_REVEAL_MS = 340L
        // 1.5.25 iOS location arrow timing/state.
        private const val LOC_ARROW_IDLE = 0
        private const val LOC_ARROW_SHOWING = 1
        private const val LOC_ARROW_DONE = 2
        // User scheme: plain arrow ~2s, then system icon.
        private const val LOC_ARROW_FADE_MS = 200L
        private const val LOC_ARROW_TAG = "hypertlovez_ios_location_arrow"
        // 1.5.32 mode-class slots suppressed while location shows.
        private val MODE_SLOTS = setOf("zen", "volume", "mute")
        private val LOCATION_SLOTS = setOf("location", "gps")
        private val SINGLE_SLOT_SETS = MODE_SLOTS.associateWith { setOf(it) }
        private fun slotSetOf(slot: String): Set<String> =
            SINGLE_SLOT_SETS[slot] ?: setOf(slot)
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
        // 1.4.4 anti-tremble target deadband (see onFrame).
        private const val TARGET_DEADBAND_PX = 1.25f
        // 1.5.0 extreme smoothness throttles: geometry refresh
        // decoupled from frames, reconcile event-driven with a
        // long coalescing window, diagnostics off by default.
        private const val DEBUG_DIAG = false
        private const val GEOMETRY_REFRESH_MS = 64L
        private const val GEOMETRY_REFRESH_FAST_MS = 32L
        private const val DISCOVERY_MS = 1000L
        private const val LEFT_MOVE_RECONCILE_MS = 1200L
        private const val ISLAND_LOG_MIN_MS = 500L
        private const val PRIVACY_SCAN_MS = 2000L
        private const val STABLE_FRAMES = 3
        private const val MAX_LOOP_MS = 6000L
        // 1.5.45 post-unlock clock guard window.
        private const val UNLOCK_GUARD_MS = 1500L
        private const val WINDOW_COMMIT_MIN_MS = 32L
        private const val WINDOW_COMMIT_MIN_PX = 2
        private val RELEVANT_ACTIONS = setOf(
            "action_back_add_island",
            "action_back_remove_island",
            "action_back_island_width_changed",
            "action_big_island_width_changed",
            "action_island_data_changed",
            "action_location_changed_for_heads_up",
            "action_immerse_island_state_changed",
            "action_big_island_ticker_data_changed",
            // action_island_anim_state_changed is handled in
            // onIslandBundle with a coalesced trailing refresh
            // (1.5.13), deliberately not an immediate dirty here.
        )
    }
}
