package com.jiejie.hypertlovez.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.jiejie.hypertlovez.hook.Prefs

/**
 * Dialer secret-code entry (1.4.5): *#*#HYPERTLOVEZ#*#* on the
 * phone keypad (letters map to 49737856839) opens the settings
 * even while the launcher icon is hidden. The LSPosed module
 * list entry (MODULE_SETTINGS on MainActivity) remains the
 * guaranteed path if an OEM dialer does not dispatch secret
 * codes to third-party receivers.
 */
class SecretCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        runCatching {
            val open = Intent(context, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP,
                )
            }
            context.startActivity(open)
            Log.i(Prefs.TAG, "secret code entry opened settings")
        }.onFailure { Log.w(Prefs.TAG, "secret code entry failed", it) }
    }
}
