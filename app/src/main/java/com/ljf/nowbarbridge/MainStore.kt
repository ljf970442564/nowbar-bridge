package com.ljf.nowbarbridge

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import org.json.JSONObject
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
    val apps: List<AppRow> = emptyList(),
    val message: String = ""
)

object MainStore {

    private const val KEY_RULE_URI = "rule_uri"

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        PackageIndex.flush(app)

        val prefs = app.getSharedPreferences(BridgeListener.PREFS, Context.MODE_PRIVATE)
        val forwardOn = prefs.getBoolean(BridgeListener.KEY_FORWARD, false)
        // 转发关着的时候，顺手把可能残留的那条撤掉：ongoing 通知不会自己消失，
        // 关掉开关、或者清过数据再打开界面，都应该让它走。
        if (!forwardOn) {
            runCatching { BridgeListener.cancelForwarded(app) }
        }
        val recordOn = prefs.getBoolean(BridgeListener.KEY_RECORD, true)
        val lastResult = prefs.getString(BridgeListener.KEY_LAST_RESULT, "") ?: ""

        RuleEngine.ensureLoaded(app)

        val pm = app.packageManager
        val rows = PackageIndex.entries(app).mapNotNull { e ->
            // 包已经被卸载：查不到应用信息就跳过，并顺手从索引里删掉，
            // 否则界面上会一直留着一个显示成包名的死条目
            if (runCatching { pm.getApplicationInfo(e.pkg, 0) }.isFailure) {
                PackageIndex.remove(app, e.pkg)
                return@mapNotNull null
            }
            val manual = prefs.contains(BridgeListener.OVERRIDE_PREFIX + e.pkg)
            val override = if (manual) prefs.getBoolean(BridgeListener.OVERRIDE_PREFIX + e.pkg, true) else null
            val allowed = override ?: RuleEngine.isAllowedByRules(e.pkg, e.title, "")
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
            apps = rows,
            message = _state.value.message
        )
    }

    fun setForward(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(BridgeListener.KEY_FORWARD, on).apply()
        if (!on) {
            // 关掉就把已经挂在实时窗里的那条撤掉
            runCatching { BridgeListener.cancelForwarded(ctx.applicationContext) }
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

    /**
     * 把规则文件导出到「下载」，用户能用文件管理器打开改，改完再导入。
     * Android 10+ 走 MediaStore，不需要存储权限；更低版本只能报路径。
     */
    fun exportRules(ctx: Context) {
        val app = ctx.applicationContext
        val f = RuleEngine.materializeUserCopy(app)
        if (f == null) {
            setMessage("生成规则文件失败")
            return
        }
        val text = runCatching { f.readText() }.getOrNull()
        if (text == null) {
            setMessage("读取规则文件失败")
            return
        }
        if (Build.VERSION.SDK_INT < 29) {
            setMessage("规则文件：${f.absolutePath}")
            return
        }
        val msg = runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "nowbar-rules.json")
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching "导出失败：系统没给出文件位置"
            ctx.contentResolver.openOutputStream(uri)?.use { os -> os.write(text.toByteArray()) }
            "已导出到 下载/nowbar-rules.json"
        }.getOrDefault("导出失败")
        setMessage(msg)
    }

    fun clearMessage(ctx: Context) {
        setMessage("")
    }

    /**
     * 绑定一个外部规则文件（系统文件选择器选出来），之后每次打开界面都会重读一次：
     * 用任何编辑器改完那个文件，切回 App 就生效，不需要重新安装。
     */
    fun importRules(ctx: Context, uri: Uri) {
        val app = ctx.applicationContext
        val text = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull()
        if (text.isNullOrBlank()) {
            setMessage("读不到这个文件的内容")
            return
        }
        if (runCatching { JSONObject(text) }.isFailure) {
            setMessage("不是合法的 JSON，没有导入")
            return
        }
        runCatching { RuleEngine.userFileOf(app).writeText(text) }
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            prefs(app).edit().putString(KEY_RULE_URI, uri.toString()).apply()
        }
        RuleEngine.forceReload(app)
        refresh(app)
        setMessage("规则已导入，之后改这个文件切回来就生效")
    }

    /** 已绑定规则文件时，检查内容有没有被外部改过；改过就同步进来 */
    fun refreshFromBoundUri(ctx: Context) {
        val app = ctx.applicationContext
        val saved = prefs(app).getString(KEY_RULE_URI, null) ?: return
        val uri = runCatching { Uri.parse(saved) }.getOrNull() ?: return
        val text = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull()
        if (text.isNullOrBlank()) return
        val current = runCatching { RuleEngine.userFileOf(app).readText() }.getOrNull()
        if (current == text) return
        if (runCatching { JSONObject(text) }.isFailure) return
        runCatching { RuleEngine.userFileOf(app).writeText(text) }
        RuleEngine.forceReload(app)
    }

    private fun setMessage(msg: String) {
        _state.value = _state.value.copy(message = msg)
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
