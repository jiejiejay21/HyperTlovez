package com.jiejie.hypertlovez.hook

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 「点击震动」: one short, light tap confirmation when the return entry
 * is tapped and the return actually fires.
 *
 * Isolation contract (1.0.8): this object is the only haptic code in the
 * module. Its single hook-side call site is the success path of
 * StatusBarReturn.returnToSource(), immediately before moveTaskToFront.
 * Everything here is fail-open: any failure (no vibrator, missing
 * permission, service error) is swallowed after one log line and can
 * never block, delay, or break the return itself. Vibrator.vibrate is
 * an asynchronous binder call; nothing here waits or sleeps.
 *
 * Why Vibrator instead of View.performHapticFeedback: the strength
 * slider needs amplitude/duration control, which performHapticFeedback
 * constants cannot provide, and its effect also depends on the host
 * window's haptic settings. Permission-wise the hook runs inside the
 * SystemUI process, and the device's MiuiSystemUI (17.03.260226.r)
 * declares android.permission.VIBRATE, so the vibrator service check
 * passes for that uid. The module manifest also declares VIBRATE so
 * the settings-page trial tap works in our own process.
 *
 * Independent channel (1.0.9): 1.0.8 called vibrate(effect) with no
 * attributes, and on-device testing showed HyperOS gates that default
 * (unknown/touch-class) vibration behind the system「触感反馈」switch:
 * system haptics off -> no module tap, on -> tap. The user keeps
 * system haptics off and wants this feedback controlled by the module
 * switch alone, so the vibration now carries explicit
 * VibrationAttributes USAGE_ALARM — the channel the vibrator service
 * must not silence with the touch-haptics toggle or the ringer mode.
 * Trade-off, accepted deliberately: like iOS tap haptics, the tick
 * also fires in silent/DND mode; it is a 10-32ms user-initiated
 * confirmation while actively tapping, and the module switch remains
 * the single off switch. USAGE_NOTIFICATION was rejected because it
 * follows the ringer mode (silent -> no feedback), and USAGE_MEDIA
 * because OEMs may scale/gate it with media-vibration settings.
 */
object Haptics {

    // Strength档位 1..5 -> (durationMs, amplitude). Deliberately
    // restrained: even the strongest档 is a short tick, not a buzz.
    private val PROFILES = arrayOf(
        longArrayOf(10, 45),
        longArrayOf(14, 75),
        longArrayOf(18, 110),
        longArrayOf(24, 160),
        longArrayOf(32, 220),
    )

    // Rapid repeated taps must not stack vibrations; a new oneShot
    // would replace the old one in the vibrator service anyway, this
    // just avoids needless binder calls.
    private const val MIN_INTERVAL_MS = 80L

    @Volatile
    private var lastVibrateUptimeMs = 0L

    // Independent vibration channel (see class doc): not gated by the
    // system touch-haptics switch or ringer mode; module switch only.
    private val ATTRIBUTES =
        VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)

    private val failureLogged = AtomicBoolean(false)

    /**
     * Fire one light tap at [strength] (1..5, coerced). Safe to call
     * from any thread; never throws.
     */
    fun tap(context: Context?, strength: Int) {
        val ctx = context ?: return
        val now = SystemClock.uptimeMillis()
        if (now - lastVibrateUptimeMs < MIN_INTERVAL_MS) return
        lastVibrateUptimeMs = now
        runCatching {
            val vibrator = vibratorOf(ctx) ?: return
            if (!vibrator.hasVibrator()) return
            val profile = PROFILES[
                (strength - Prefs.MIN_HAPTIC_STRENGTH)
                    .coerceIn(0, PROFILES.lastIndex)
            ]
            vibrator.vibrate(
                VibrationEffect.createOneShot(
                    profile[0],
                    profile[1].toInt(),
                ),
                ATTRIBUTES,
            )
        }.onFailure {
            // Log once per process: a persistent failure (e.g. no
            // permission) must not spam the log on every tap.
            if (failureLogged.compareAndSet(false, true)) {
                Log.w(Prefs.TAG, "haptic tap failed (further failures silent)", it)
            }
        }
    }

    private fun vibratorOf(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
}
