package com.ljf.nowbarbridge

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * 界面状态。一个数据类容纳整屏需要的东西，改成单向数据流：
 * 界面只读 [state]，所有改动都通过 [MainStore] 的方法，改完 [refresh]。
 */
data class AppRow(
    val pkg: String,
    val label: String,
    val lastTitle: String,
    val lastTs: Long,
    val count: Int,
    val enabled: Boolean,
    val manual: Boolean
)

data class UiState(
    val loaded: Boolean = false,
    val forwardOn: Boolean = false,
    val recordOn: Boolean = true,
    val listenerGranted: Boolean = false,
    val logBytes: Long = 0,
    val ruleSource: String = "",
    val ruleVersion: Int = 0,
    val lastResult: String = "",
    val apps: List<AppRow> = emptyList()
)

object MainStore {

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        PackageIndex.flush(app)

        val prefs = app.getSharedPreferences(BridgeListener.PREFS, Context.MODE_PRIVATE)
        val forwardOn = prefs.getBoolean(BridgeListener.KEY_FORWARD, false)
        val recordOn = prefs.getBoolean(BridgeListener.KEY_RECORD, true)
        val lastResult = prefs.getString(BridgeListener.KEY_LAST_RESULT, "") ?: ""

        RuleEngine.ensureLoaded(app)

        val pm = app.packageManager
        val rows = PackageIndex.entries(app).map { e ->
            val manual = prefs.contains(BridgeListener.OVERRIDE_PREFIX + e.pkg)
            val override = if (manual) prefs.getBoolean(BridgeListener.OVERRIDE_PREFIX + e.pkg, true) else null
            val allowed = RuleEngine.decide(app, e.pkg, e.lastTitle, "", override).forward
            AppRow(
                pkg = e.pkg,
                label = labelOf(pm, e.pkg),
                lastTitle = e.title,
                lastTs = e.ts,
                count = e.count,
                enabled = allowed,
                manual = manual
            )
        }

        _state.value = UiState(
            loaded = true,
            forwardOn = forwardOn,
            recordOn = recordOn,
            listenerGranted = isListenerGranted(app),
            logBytes = logSize(app),
            ruleSource = RuleEngine.sourceLabel(),
            ruleVersion = RuleEngine.ruleVersion(),
            lastResult = lastResult,
            apps = rows
        )
    }

    fun setForward(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(BridgeListener.KEY_FORWARD, on).apply()
        if (!on) {
            // 关掉就把已经挂在实时窗里的那条撤掉
            runCatching {
                ctx.getSystemService(android.app.NotificationManager::class.java)
                    ?.cancel(BridgeListener.NOTIFY_ID)
            }
        }
        refresh(ctx)
    }

    fun setRecord(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(BridgeListener.KEY_RECORD, on).apply()
        refresh(ctx)
    }

    /** 每 App 的手动开关：显式写 true/false，覆盖规则判定 */
    fun setApp(ctx: Context, pkg: String, on: Boolean) {
        prefs(ctx).edit().putBoolean(BridgeListener.OVERRIDE_PREFIX + pkg, on).apply()
        refresh(ctx)
    }

    /** 把某个 App 恢复成「由规则决定」 */
    fun clearAppOverride(ctx: Context, pkg: String) {
        prefs(ctx).edit().remove(BridgeListener.OVERRIDE_PREFIX + pkg).apply()
        refresh(ctx)
    }

    fun clearLog(ctx: Context) {
        runCatching { BridgeListener.logFileOf(ctx).delete() }
        refresh(ctx)
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(BridgeListener.PREFS, Context.MODE_PRIVATE)

    private fun labelOf(pm: PackageManager, pkg: String): String = runCatching {
        val info = pm.getApplicationInfo(pkg, 0)
        pm.getApplicationLabel(info).toString()
    }.getOrDefault(pkg)

    private fun isListenerGranted(ctx: Context): Boolean = runCatching {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")
        flat?.contains(ctx.packageName) == true
    }.getOrDefault(false)

    private fun logSize(ctx: Context): Long = runCatching {
        val f: File = BridgeListener.logFileOf(ctx)
        if (f.exists()) f.length() else 0L
    }.getOrDefault(0L)
}
