package com.jiejie.hypertlovez.hook

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

/**
 * 「状态栏返回」: when the foreground app changes A -> B, show a clickable
 * "◀ A" entry next to the status bar clock; tapping it brings A's task back
 * to the front. Everything runs inside the SystemUI process.
 *
 * Detection has two paths:
 *  - generic: MIUI's top-activity observer reports foreground changes;
 *    any package change creates an entry (launcher tasks are filtered by
 *    activity type, so going home clears the entry and never becomes a
 *    source);
 *  - notification: a notification click records source/target precisely
 *    and the entry appears once the PendingIntent actually fired and the
 *    target app reached the foreground (3s record expiry, checked lazily
 *    by timestamp on later events -- no timers, no polling).
 *
 * After a tap-return, a 5s suppression window prevents the return trip
 * itself from being detected as a new A -> B jump.
 *
 * Fail-open: every hook callback is wrapped; any failure hides the entry
 * and disables the feature until the setting is toggled. SystemUI must
 * never crash because of this module.
 */
class StatusBarReturn(
    private val api: XposedInterface,
    private val onControllerChanged: ((ReturnSlotController) -> Unit)? = null,
) {

    private data class TaskRef(val id: Int, val pkg: String)

    private data class PendingLaunch(
        val source: TaskRef,
        val targetPkgs: Set<String>,
        val pendingIntent: PendingIntent,
        var sent: Boolean = false,
        var expiryUptimeMs: Long,
    )

    private data class Target(
        val source: TaskRef,
        var dest: TaskRef,
        var label: String,
        val shownAtUptimeMs: Long,
    )

    /**
     * Foreground resolution result, revised in 1.0.3 after the entry
     * vanished the instant a notification jump landed in B.
     *
     * [Home] is only a *focused* launcher task: per the user's logic
     * that (and tapping the entry) is what ends the return state.
     * [Transient] covers everything else that is not a focused
     * standard app -- SystemUI shade, shell, recents, permission UI,
     * or a snapshot with nothing focused. Those are transition states
     * during A -> B (banner collapse, shade closing, task switch), so
     * the entry must HOLD through them, never clear.
     *
     * 1.0.2 collapsed Home and Transient into "NonApp, clear now" and
     * also trusted the observer hint without requiring focus, so a
     * SystemUI/shell snapshot right after B focused cleared the entry
     * before the user could tap it. 1.0.1 had the opposite bug
     * (falling back to the most recent app, never clearing on home).
     * The discriminator that satisfies both is focus + launcher:
     * only a focused standard app is [App], only a focused launcher
     * is [Home], everything else holds.
     */
    private sealed interface ForegroundState {
        data class App(val task: TaskRef) : ForegroundState
        data object Home : ForegroundState
        data object Transient : ForegroundState
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val controllers: MutableSet<ReturnSlotController> =
        Collections.newSetFromMap(WeakHashMap())
    private val labelCache = HashMap<String, String>()

    @Volatile
    private var disabled = false

    // State machine fields; only touched on the main thread.
    private var lastForeground: TaskRef? = null
    private var target: Target? = null
    private var pendingLaunch: PendingLaunch? = null
    private var suppressSource: TaskRef? = null
    private var suppressUntilUptimeMs: Long = 0L

    @Volatile
    private var appContext: Context? = null

    // Detection throttling: updateTopActivity can fire in bursts during
    // transitions; coalesce to at most one processed change per interval
    // (trailing edge keeps the latest hint). Reflection handles for the
    // running-tasks query are cached after first resolution.
    private var lastTrackMs = 0L
    private var pendingHint: Any? = null
    private var trailingScheduled = false
    private val trailingTrack = Runnable {
        trailingScheduled = false
        val hint = pendingHint
        pendingHint = null
        trackTaskChangeNow(hint)
    }
    private var settleScheduled = false
    private val settleTrack = Runnable {
        settleScheduled = false
        trackTaskChangeNow(null, isSettle = true)
    }
    private var cachedWrapperMethod: Method? = null
    private var cachedWrapperInstance: Any? = null

    // State-level circuit breaker: pathological show/hide churn disables
    // the feature instead of churning SystemUI layout.
    private val transitionTimes = ArrayDeque<Long>()

    fun install(classLoader: ClassLoader) {
        appContext = runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val app = activityThread.getMethod("currentApplication").invoke(null)
            (app as? Context)?.applicationContext
        }.getOrNull()
        Prefs.onChanged = { postMain { onSettingsChanged() } }
        installFeature("status bar view") { hookStatusBarView(classLoader) }
        installFeature("top activity observer") { hookTopActivity(classLoader) }
        installFeature("notification click") { hookNotificationClick(classLoader) }
        installFeature("pending intent send") { hookPendingIntentSend() }
        installFeature("clock color") { hookClockColor() }
    }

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

    // ---------------------------------------------------------------- hooks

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
                if (bar != null) postMain { attachSlot(bar) }
            }.onFailure { Log.w(Prefs.TAG, "attach slot failed", it) }
            result
        }
    }

    private fun hookTopActivity(classLoader: ClassLoader) {
        val clazz = Class.forName(
            "com.miui.systemui.functions.MiuiTopActivityObserver",
            false, classLoader,
        )
        // Verified against MiuiSystemUI 17.03.260226.r (HyperOS
        // 4.0.7.0): updateTopActivity has TWO overloads,
        // (boolean) and (boolean, ActivityManager.RunningTaskInfo).
        // 1.0.0 hooked whichever reflection returned first, so the
        // args[1] task hint existed only by luck. Hook both; the
        // 40ms coalescing in trackTaskChange absorbs double calls.
        val methods = clazz.declaredMethods.filter { it.name == "updateTopActivity" }
        if (methods.isEmpty()) throw NoSuchMethodException("updateTopActivity")
        for (method in methods) {
            hook(method) { chain ->
                val result = chain.proceed()
                val hint = chain.args.getOrNull(1)
                postMain { trackTaskChange(hint) }
                result
            }
        }
        Log.i(Prefs.TAG, "updateTopActivity overloads hooked: ${methods.size}")
    }

    private fun hookNotificationClick(classLoader: ClassLoader) {
        // Verified against MiuiSystemUI 17.03.260226.r: the adapter
        // lives in ...notification.collection (onEntryClicked takes
        // ExpandableNotificationRow). 1.0.0 guessed two wrong package
        // names, so the notification path never installed and entries
        // in notification-jump scenarios came from the generic path.
        val candidates = listOf(
            "com.android.systemui.statusbar.notification.collection.NotificationEntryAdapter",
            "com.android.systemui.statusbar.notification.collection.render.NotificationEntryAdapter",
            "com.android.systemui.statusbar.notification.NotificationEntryAdapter",
        )
        var lastError: Throwable? = null
        for (name in candidates) {
            try {
                val clazz = Class.forName(name, false, classLoader)
                val method = clazz.declaredMethods.firstOrNull { it.name == "onEntryClicked" }
                    ?: throw NoSuchMethodException("onEntryClicked in $name")
                hook(method) { chain ->
                    runCatching { recordNotificationClick(chain.args.getOrNull(0)) }
                        .onFailure { Log.w(Prefs.TAG, "notification record failed", it) }
                    chain.proceed()
                }
                return
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw lastError ?: ClassNotFoundException("NotificationEntryAdapter")
    }

    private fun hookPendingIntentSend() {
        val methods = PendingIntent::class.java.declaredMethods
            .filter { it.name == "sendAndReturnResult" }
        if (methods.isEmpty()) throw NoSuchMethodException("sendAndReturnResult")
        for (method in methods) {
            hook(method) { chain ->
                val result = chain.proceed()
                runCatching {
                    val pending = pendingLaunch
                    if (pending != null && chain.thisObject === pending.pendingIntent) {
                        val code = (result as? Int) ?: 0
                        if (code >= 0) {
                            pending.sent = true
                            pending.expiryUptimeMs =
                                SystemClock.uptimeMillis() + LAUNCH_TIMEOUT_MS
                            postMain { trackTaskChange(null) }
                        }
                    }
                }.onFailure { Log.w(Prefs.TAG, "pending intent observe failed", it) }
                result
            }
        }
    }

    /**
     * Entry color must follow status-bar appearance inversion with the
     * clock. 1.0.1 only re-read clock.currentTextColor during the
     * enter/exit animation, so switching QQ (dark icons) -> desktop
     * (light icons) left a black entry on the dark wallpaper (video
     * 2026-12-15 03:00). Hook TextView.setTextColor and refresh only
     * when the receiver is one of our clocks (identity check, cheap).
     */
    private fun hookClockColor() {
        val clazz = android.widget.TextView::class.java
        val methods = clazz.declaredMethods.filter {
            it.name == "setTextColor" && it.parameterCount == 1
        }
        if (methods.isEmpty()) throw NoSuchMethodException("setTextColor")
        for (method in methods) {
            hook(method) { chain ->
                val result = chain.proceed()
                val view = chain.thisObject as? View
                if (view != null && controllers.any { it.clockMatches(view) }) {
                    postMain {
                        for (controller in controllers.toList()) {
                            if (controller.clockMatches(view)) controller.refreshStyle()
                        }
                    }
                }
                result
            }
        }
    }

    // ------------------------------------------------------------- slot glue

    private fun attachSlot(bar: View) {
        appContext = bar.context.applicationContext
        val controller = ReturnSlotController.attach(
            bar,
            onClick = { returnToSource() },
            onDetached = {
                controllers.remove(it)
                runCatching { onControllerChanged?.invoke(it) }
            },
        ) ?: return
        controller.onProgressChanged = { changed ->
            runCatching { onControllerChanged?.invoke(changed) }
        }
        controllers.add(controller)
        runCatching { onControllerChanged?.invoke(controller) }
        target?.let { controller.show(it.label, Prefs.offsetYDp) }
    }

    private fun showEntry(label: String) {
        if (!noteTransition("show")) return
        for (controller in controllers.toList()) {
            controller.show(label, Prefs.offsetYDp)
        }
    }

    private fun hideEntry(animate: Boolean = true) {
        if (!disabled) noteTransition("hide")
        for (controller in controllers.toList()) {
            controller.hide(animate)
        }
    }

    private fun onSettingsChanged() {
        if (!Prefs.enabled) {
            target = null
            pendingLaunch = null
            hideEntry()
        } else {
            disabled = false
            // 1.3.6: full-name toggle applies instantly, even while
            // the entry is already showing.
            target?.let { current ->
                val label = displayLabel(current.source.pkg)
                if (label != current.label) {
                    current.label = label
                    showEntry(label)
                }
            }
            for (controller in controllers.toList()) controller.refreshOffset()
        }
    }

    // --------------------------------------------------------- state machine

    private fun trackTaskChange(hintTaskInfo: Any?) {
        val now = SystemClock.uptimeMillis()
        if (now - lastTrackMs < TRACK_MIN_INTERVAL_MS) {
            pendingHint = hintTaskInfo
            if (!trailingScheduled) {
                trailingScheduled = true
                mainHandler.postDelayed(trailingTrack, TRACK_MIN_INTERVAL_MS)
            }
            return
        }
        trackTaskChangeNow(hintTaskInfo)
    }

    private fun trackTaskChangeNow(hintTaskInfo: Any?, isSettle: Boolean = false) {
        lastTrackMs = SystemClock.uptimeMillis()
        if (disabled) return
        runCatching {
            val now = SystemClock.uptimeMillis()
            when (val state = foregroundState(hintTaskInfo)) {
                ForegroundState.Transient -> {
                    // Hold: shade/shell/recents/no-focus snapshots are
                    // part of the A -> B transition (and of pulling the
                    // shade down while in B). Clearing here was the
                    // 1.0.2 "entry disappears on arrival" bug. One
                    // delayed settle re-query confirms the landing
                    // state; it is not polling -- at most one extra
                    // query per burst of observer events.
                    if (!isSettle) scheduleSettle()
                    return
                }
                ForegroundState.Home -> {
                    // User rule 1: back on the desktop -> entry gone,
                    // clock restored (hideEntry animates both).
                    if (target != null && !inShowGrace(now)) {
                        clearTarget("home")
                    } else if (target != null) {
                        scheduleSettle()
                        return
                    }
                    pendingLaunch = null
                    lastForeground = null
                    return
                }
                is ForegroundState.App -> onForegroundApp(state.task, now)
            }
        }.onFailure { failFeature(it) }
    }

    private fun scheduleSettle() {
        if (settleScheduled) return
        settleScheduled = true
        mainHandler.postDelayed(settleTrack, SETTLE_DELAY_MS)
    }

    /** True briefly after show, while transition residue may still report stale tasks. */
    private fun inShowGrace(now: Long): Boolean {
        val shownAt = target?.shownAtUptimeMs ?: return false
        return now - shownAt < SHOW_GRACE_MS
    }

    private fun clearTarget(reason: String) {
        val existing = target ?: return
        Log.i(
            Prefs.TAG,
            "return entry clear reason=$reason " +
                "source=${existing.source.pkg} dest=${existing.dest.pkg}",
        )
        target = null
        hideEntry()
    }

    private fun onForegroundApp(current: TaskRef, now: Long) {
        if (!Prefs.enabled) {
            if (target != null) clearTarget("settings-off")
            pendingLaunch = null
            lastForeground = current
            return
        }

        pendingLaunch?.let { if (now > it.expiryUptimeMs) pendingLaunch = null }

        // Suppression after a tap-return: only track, never create.
        val suppress = suppressSource
        if (suppress != null) {
            lastForeground = current
            if (current.pkg == suppress.pkg || now >= suppressUntilUptimeMs) {
                suppressSource = null
                Log.i(Prefs.TAG, "return suppression ended at ${current.pkg}")
            }
            return
        }

        // Notification path: precise source recorded at click time.
        // Once the PendingIntent fired and a *different* app is
        // focused, that app is the destination even if its package
        // was not in the recorded target set (creator/sbn package can
        // differ from the activity that actually opens); waiting for
        // an exact match would lose the entry entirely.
        val pending = pendingLaunch
        if (pending != null && pending.sent) {
            if (current.pkg != pending.source.pkg) {
                if (current.pkg !in pending.targetPkgs) {
                    Log.i(
                        Prefs.TAG,
                        "notification dest mismatch ${pending.targetPkgs} -> ${current.pkg}",
                    )
                }
                pendingLaunch = null
                setTarget(pending.source, current)
                lastForeground = current
                refreshStyles()
                return
            }
            // Still in source: jump has not landed yet, keep waiting
            // until the record expires.
            lastForeground = current
            return
        }

        val existing = target
        if (existing != null) {
            when {
                // Still in destination. Identity is by package, not
                // task id: B may switch tasks internally (chat window
                // in its own task), which 1.0.2 read as "left dest"
                // and cleared. Adopt the new task id and hold.
                current.pkg == existing.dest.pkg -> {
                    if (current.id != existing.dest.id) {
                        Log.i(
                            Prefs.TAG,
                            "return entry hold dest task ${existing.dest.id} -> ${current.id}",
                        )
                        existing.dest = current
                    }
                    lastForeground = current
                    refreshStyles()
                    return
                }
                // User rule 2 covers tapping the entry; manually
                // navigating back to A ends the state the same way.
                current.pkg == existing.source.pkg -> {
                    if (inShowGrace(now)) {
                        scheduleSettle()
                        return
                    }
                    clearTarget("source-foreground")
                    lastForeground = current
                    return
                }
                // A -> B -> C: entry now returns to B (HarmonyBar's
                // generic path does the same: hide old, show new).
                // Clock stays shifted; only the label changes.
                else -> {
                    if (inShowGrace(now)) {
                        scheduleSettle()
                        return
                    }
                    Log.i(
                        Prefs.TAG,
                        "return entry clear reason=third-app " +
                            "source=${existing.source.pkg} dest=${existing.dest.pkg} " +
                            "current=${current.pkg}",
                    )
                    setTarget(existing.dest, current)
                    lastForeground = current
                    refreshStyles()
                    return
                }
            }
        }

        // Generic path: any A -> B package change.
        val last = lastForeground
        if (last != null && last.pkg != current.pkg) {
            pendingLaunch = null
            setTarget(last, current)
        }
        lastForeground = current
        refreshStyles()
    }

    private fun refreshStyles() {
        // Foreground change can flip status-bar appearance
        // (dark/light icons); re-read clock color/alpha now.
        for (controller in controllers.toList()) controller.refreshStyle()
    }

    private fun setTarget(source: TaskRef, dest: TaskRef) {
        val label = displayLabel(source.pkg)
        target = Target(source, dest, label, SystemClock.uptimeMillis())
        Log.i(Prefs.TAG, "return entry show ${source.pkg} -> ${dest.pkg}")
        showEntry(label)
    }

    /**
     * Circuit breaker: if detection flaps show/hide at pathological
     * rates, disable the feature (fail-open) rather than churn SystemUI.
     * Returns false when the breaker tripped.
     */
    private fun noteTransition(kind: String): Boolean {
        val now = SystemClock.uptimeMillis()
        transitionTimes.addLast(now)
        while (transitionTimes.isNotEmpty() &&
            now - transitionTimes.first() > BREAKER_WINDOW_MS
        ) {
            transitionTimes.removeFirst()
        }
        if (transitionTimes.size > BREAKER_MAX_TRANSITIONS) {
            Log.w(
                Prefs.TAG,
                "circuit breaker: ${transitionTimes.size} $kind transitions " +
                    "in ${BREAKER_WINDOW_MS}ms, disabling feature",
            )
            failFeature(IllegalStateException("transition churn"))
            return false
        }
        return true
    }

    private fun returnToSource() {
        // Full click-path logging: 1.0.0 silently returned on several
        // branches, making "tap did nothing" impossible to diagnose.
        if (disabled) {
            Log.w(Prefs.TAG, "return click ignored: feature disabled")
            return
        }
        runCatching {
            val current = target ?: run {
                Log.w(Prefs.TAG, "return click ignored: no target")
                return
            }
            val context = appContext ?: run {
                Log.w(Prefs.TAG, "return click ignored: no context")
                return
            }
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            if (keyguard?.isKeyguardLocked == true) {
                Log.w(Prefs.TAG, "return click ignored: keyguard locked")
                return
            }
            Log.i(
                Prefs.TAG,
                "return entry clear reason=return-click " +
                    "source=${current.source.pkg} dest=${current.dest.pkg}",
            )
            target = null
            hideEntry()
            suppressSource = current.source
            suppressUntilUptimeMs = SystemClock.uptimeMillis() + RETURN_TIMEOUT_MS
            // We are leaving dest for source; record dest so the
            // suppression-end state cannot create a reverse entry.
            lastForeground = current.dest
            val am = context.getSystemService(ActivityManager::class.java)
            if (am == null) {
                Log.w(Prefs.TAG, "return click failed: no ActivityManager")
                return
            }
            Log.i(
                Prefs.TAG,
                "return click: moveTaskToFront pkg=${current.source.pkg} " +
                    "task=${current.source.id}",
            )
            // Tap confirmation (1.0.8): only here, where the return is
            // truly firing. Haptics is fail-open and asynchronous; it
            // cannot block or break the move below. Ignored taps
            // (disabled/no target/keyguard/drag) never reach this line.
            if (Prefs.hapticEnabled) Haptics.tap(context, Prefs.hapticStrength)
            am.moveTaskToFront(current.source.id, 0)
            Log.i(Prefs.TAG, "return moveTaskToFront done task=${current.source.id}")
        }.onFailure {
            Log.w(Prefs.TAG, "returnToSource failed", it)
        }
    }

    private fun recordNotificationClick(row: Any?) {
        if (disabled || !Prefs.enabled || row == null) return
        val context = appContext ?: return
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true) return

        val notification = notificationOf(row) ?: return
        val pendingIntent = notification.contentIntent ?: notification.fullScreenIntent
            ?: return
        if (!runCatching { pendingIntent.isActivity }.getOrDefault(false)) return

        val source = when (val state = foregroundState(null)) {
            is ForegroundState.App -> state.task
            ForegroundState.Transient -> lastForeground ?: return
            ForegroundState.Home -> return
        }
        val targetPkgs = buildSet {
            runCatching { pendingIntent.creatorPackage }.getOrNull()?.let { add(it) }
            sbnPackageOf(row)?.let { add(it) }
        }
        if (targetPkgs.isEmpty()) return
        if (targetPkgs.all { it == source.pkg }) return

        pendingLaunch = PendingLaunch(
            source = source,
            targetPkgs = targetPkgs,
            pendingIntent = pendingIntent,
            expiryUptimeMs = SystemClock.uptimeMillis() + LAUNCH_TIMEOUT_MS,
        )
        Log.i(Prefs.TAG, "notification launch recorded ${source.pkg} -> $targetPkgs")
    }

    private fun failFeature(t: Throwable) {
        if (!disabled) {
            disabled = true
            Log.w(Prefs.TAG, "status bar return disabled after failure", t)
        }
        target = null
        pendingLaunch = null
        runCatching { hideEntry(animate = false) }
    }

    // ------------------------------------------------------- foreground task

    /**
     * Resolve foreground state. HarmonyBar's foregroundTask takes only
     * the isFocused standard task from getRunningTasks and returns
     * null otherwise -- it never treats a non-focused snapshot as a
     * foreground change. 1.0.2 deviated twice: it trusted the
     * observer hint without requiring focus, and it reported NonApp
     * when the *top* list entry was SystemUI/shell even if B was the
     * focused task deeper in the list. During a notification jump
     * (shade collapsing, SystemUI task on top) either one produced a
     * clear right after show. Here only focused tasks decide:
     * focused standard app -> App, focused launcher -> Home, and
     * everything else (including an unfocused hint) -> Transient,
     * which holds the entry. An unfocused hint falls through to the
     * running-tasks query so a focused B is still found.
     */
    private fun foregroundState(hintTaskInfo: Any?): ForegroundState {
        if (hintTaskInfo != null && isFocused(hintTaskInfo)) {
            return classifyFocused(hintTaskInfo)
        }
        val fromWrapper = queryRunningTasks()
        if (fromWrapper != null && fromWrapper !is ForegroundState.Transient) {
            return fromWrapper
        }
        val context = appContext ?: return ForegroundState.Transient
        val am = context.getSystemService(ActivityManager::class.java)
            ?: return ForegroundState.Transient
        val tasks = runCatching { am.getRunningTasks(5) }.getOrNull()
            ?: return ForegroundState.Transient
        val fromPublic = classifyTaskList(tasks)
        return if (fromPublic !is ForegroundState.Transient) fromPublic
        else fromWrapper ?: ForegroundState.Transient
    }

    private fun queryRunningTasks(): ForegroundState? {
        val context = appContext ?: return null
        return runCatching {
            var method = cachedWrapperMethod
            var instance = cachedWrapperInstance
            if (method == null || instance == null) {
                val wrapperClass = Class.forName(
                    "com.android.systemui.shared.system.ActivityManagerWrapper",
                    false, context.classLoader,
                )
                instance = wrapperClass.getDeclaredField("sInstance")
                    .apply { isAccessible = true }.get(null) ?: return null
                method = wrapperClass.methods.firstOrNull {
                    it.name == "getRunningTasks" && it.parameterCount == 1
                } ?: wrapperClass.declaredMethods.firstOrNull {
                    it.name == "getRunningTasks" && it.parameterCount == 1
                } ?: return null
                method.isAccessible = true
                cachedWrapperMethod = method
                cachedWrapperInstance = instance
            }
            // Verified against MiuiSystemUI 17.03.260226.r:
            // ActivityManagerWrapper.getRunningTasks(int) returns
            // RunningTaskInfo[] (array), not a List.
            val raw = method.invoke(instance, 10) ?: return null
            val list: List<*> = when (raw) {
                is Array<*> -> raw.asList()
                is List<*> -> raw
                else -> return null
            }
            classifyTaskList(list)
        }.getOrNull()
    }

    private fun classifyTaskList(list: List<*>): ForegroundState {
        // Only the focused task speaks for the foreground. A
        // SystemUI/shell task sitting on top of the list while B is
        // focused (shade collapsing over B) must not clear the entry.
        for (info in list) {
            if (info != null && isFocused(info)) return classifyFocused(info)
        }
        return ForegroundState.Transient
    }

    private fun classifyFocused(info: Any): ForegroundState {
        val raw = rawTask(info) ?: return ForegroundState.Transient
        if (isHome(raw)) return ForegroundState.Home
        if (isTransientPackage(raw)) return ForegroundState.Transient
        return ForegroundState.App(TaskRef(raw.id, raw.pkg))
    }

    private fun isHome(raw: RawTask): Boolean {
        if (raw.pkg in LAUNCHER_PACKAGES) return true
        return raw.activityType == ACTIVITY_TYPE_HOME
    }

    private fun isTransientPackage(raw: RawTask): Boolean {
        if (raw.pkg in TRANSIENT_PACKAGES) return true
        // ACTIVITY_TYPE_STANDARD == 1; recents/assistant/other types
        // are transition surfaces, never source or destination.
        if (raw.activityType != null && raw.activityType != ACTIVITY_TYPE_STANDARD) {
            return true
        }
        return false
    }

    private data class RawTask(val id: Int, val pkg: String, val activityType: Int?)

    private fun rawTask(info: Any): RawTask? {
        return runCatching {
            val clazz = info.javaClass
            val taskId = readIntField(info, clazz, "taskId")
                ?: readIntField(info, clazz, "id")
                ?: return null
            if (taskId < 0) return null
            val topActivity = readField(info, clazz, "topActivity")
                as? android.content.ComponentName ?: return null
            val pkg = topActivity.packageName ?: return null
            RawTask(taskId, pkg, callIntMethod(info, clazz, "getActivityType"))
        }.getOrNull()
    }

    private fun isFocused(info: Any): Boolean {
        val clazz = info.javaClass
        readField(info, clazz, "isFocused")?.let { return it as? Boolean == true }
        return runCatching {
            val m = clazz.getMethod("isFocused")
            m.invoke(info) as? Boolean == true
        }.getOrDefault(false)
    }

    private fun readField(target: Any, clazz: Class<*>, name: String): Any? {
        var current: Class<*>? = clazz
        while (current != null) {
            try {
                val field = current.getDeclaredField(name)
                field.isAccessible = true
                return field.get(target)
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return null
    }

    private fun readIntField(target: Any, clazz: Class<*>, name: String): Int? =
        (readField(target, clazz, name) as? Number)?.toInt()

    private fun callIntMethod(target: Any, clazz: Class<*>, name: String): Int? =
        runCatching {
            var current: Class<*>? = clazz
            while (current != null) {
                try {
                    val method = current.getDeclaredMethod(name)
                    method.isAccessible = true
                    return (method.invoke(target) as? Number)?.toInt()
                } catch (_: NoSuchMethodException) {
                    current = current.superclass
                }
            }
            null
        }.getOrNull()

    // ------------------------------------------------------------ row access

    private fun notificationOf(row: Any): Notification? {
        val sbn = sbnOf(row) ?: return null
        return runCatching {
            sbn.javaClass.getMethod("getNotification").invoke(sbn) as? Notification
        }.getOrNull() ?: (readField(sbn, sbn.javaClass, "notification") as? Notification)
    }

    private fun sbnPackageOf(row: Any): String? {
        val sbn = sbnOf(row) ?: return null
        return runCatching {
            sbn.javaClass.getMethod("getPackageName").invoke(sbn) as? String
        }.getOrNull()
    }

    private fun sbnOf(row: Any): Any? {
        val entry = callNoArg(row, "getEntry") ?: readField(row, row.javaClass, "mEntry")
            ?: readField(row, row.javaClass, "entry") ?: return null
        return callNoArg(entry, "getSbn") ?: readField(entry, entry.javaClass, "mSbn")
            ?: readField(entry, entry.javaClass, "sbn")
    }

    private fun callNoArg(target: Any, name: String): Any? = runCatching {
        var current: Class<*>? = target.javaClass
        while (current != null) {
            try {
                val method = current.getDeclaredMethod(name)
                method.isAccessible = true
                return method.invoke(target)
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            }
        }
        null
    }.getOrNull()

    /**
     * Display label rule: names up to 3 characters show in full; longer
     * names show the first 3 characters plus "…" (e.g. 腾讯会议 ->
     * 腾讯会…). Counting is by Unicode code point so surrogate pairs
     * (emoji, rare CJK) are never split. Together with the entry
     * maxWidth this keeps long names from widening the entry.
     */
    /** 1.3.6: complete app name when the switch is on. */
    private fun displayLabel(pkg: String): String =
        if (Prefs.showFullLabel) appLabel(pkg) else truncateLabel(appLabel(pkg))

    private fun truncateLabel(label: String): String {
        val count = label.codePointCount(0, label.length)
        if (count <= MAX_LABEL_CHARS) return label
        val end = label.offsetByCodePoints(0, MAX_LABEL_CHARS)
        return label.substring(0, end) + "…"
    }

    private fun appLabel(pkg: String): String {
        labelCache[pkg]?.let { return it }
        val context = appContext ?: return pkg
        val label = runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)
        labelCache[pkg] = label
        return label
    }

    private fun postMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCatching { block() }.onFailure { Log.w(Prefs.TAG, "main task failed", it) }
        } else {
            mainHandler.post {
                runCatching { block() }.onFailure { Log.w(Prefs.TAG, "main task failed", it) }
            }
        }
    }

    companion object {
        // Default priority, same as HarmonyBar/HyperTweak. 1.0.0 used
        // 10000 hoping for precedence, but hook priority only orders the
        // intercept chain -- it cannot govern view layout, PreDraw
        // order, or clock attribute ownership, and it made our
        // notification-click recording run before other modules could
        // reroute the click. Coexistence comes from geometry and
        // non-fighting sync, not from priority. PROTECTIVE stays.
        const val HOOK_PRIORITY = 50
        const val LAUNCH_TIMEOUT_MS = 3000L
        const val RETURN_TIMEOUT_MS = 5000L
        const val TRACK_MIN_INTERVAL_MS = 40L
        // One delayed re-query after a transient snapshot / inside
        // the show grace, to confirm the landing state. Not polling.
        const val SETTLE_DELAY_MS = 350L
        // After show, stale transition events (source still reported
        // focused, shade task on top) must not clear the entry before
        // the user can tap it; the settle re-query decides after.
        const val SHOW_GRACE_MS = 700L
        const val BREAKER_WINDOW_MS = 2000L
        const val BREAKER_MAX_TRANSITIONS = 24
        const val MAX_LABEL_CHARS = 3
        const val ACTIVITY_TYPE_STANDARD = 1
        const val ACTIVITY_TYPE_HOME = 2
        val LAUNCHER_PACKAGES = setOf(
            "com.miui.home",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher",
        )
        // Focused tasks from these packages are transition surfaces:
        // hold the entry, never become source/destination, and never
        // clear it (1.0.2 cleared on SystemUI/shell snapshots during
        // the notification-jump transition).
        val TRANSIENT_PACKAGES = setOf(
            "com.android.systemui",
            "com.android.shell",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.intentresolver",
        )
    }
}
