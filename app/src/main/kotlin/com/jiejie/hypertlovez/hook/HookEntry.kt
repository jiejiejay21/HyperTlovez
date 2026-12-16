package com.jiejie.hypertlovez.hook

import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * HyperTlovez entry point. Scope is SystemUI only; every other process is
 * ignored. All failures are logged and swallowed -- a module problem must
 * never take SystemUI down with it.
 */
class HookEntry : XposedModule() {

    private var processName: String = ""
    private var feature: StatusBarReturn? = null
    private var islandFeature: ThreeIslandCenter? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        processName = param.processName
        Log.i(
            Prefs.TAG,
            "module loaded process=$processName isSystemServer=${param.isSystemServer}",
        )
        if (param.isSystemServer) return
        runCatching { Prefs.attach(getRemotePreferences(Prefs.REMOTE_NAME)) }
            .onFailure { Log.w(Prefs.TAG, "remote prefs unavailable at load", it) }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        runCatching {
            if (param.packageName != SYSTEM_UI_PACKAGE) return
            if (processName != SYSTEM_UI_PACKAGE) {
                Log.i(Prefs.TAG, "skip non-main SystemUI process $processName")
                return
            }
            if (feature != null) return
            // Retry remote prefs in case they were not ready at load time.
            runCatching { Prefs.attach(getRemotePreferences(Prefs.REMOTE_NAME)) }
            Log.i(
                Prefs.TAG,
                "installing status bar return enabled=${Prefs.enabled} offsetYDp=${Prefs.offsetYDp}",
            )
            // Three-island centering is isolated: even if its install
            // fails, status-bar return below still installs normally.
            islandFeature = ThreeIslandCenter(this).also { island ->
                runCatching { island.install(param.classLoader) }
                    .onFailure { Log.w(Prefs.TAG, "three island install failed", it) }
            }
            feature = StatusBarReturn(this) { controller ->
                runCatching { islandFeature?.onReturnController(controller) }
            }.also { it.install(param.classLoader) }
        }.onFailure { Log.w(Prefs.TAG, "package ready handling failed", it) }
    }

    companion object {
        const val SYSTEM_UI_PACKAGE = "com.android.systemui"
    }
}
