package com.ljf.nowbarbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

import org.json.JSONObject

import java.io.File

/**
 * 监听全系统通知，把符合条件的转发成 Android 16 的 Live Update（promoted ongoing），
 * 让内容出现在三星实时窗里。
 *
 * 当前阶段是最小可用版本：除自身和系统 UI 外全部转发，用来验证自动链路。
 * 规则表（白名单 / 匹配条件）在下一阶段接入。
 */
class BridgeListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val sbnObj = sbn ?: return
        val pkg = sbnObj.packageName ?: return
        // 自己发出去的转发通知会被自己再收到一次，直接忽略，否则会把自己写的判定结果冲掉
        if (pkg == SELF_PKG) return
        val n = sbnObj.notification ?: return
        val extras = n.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()

        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        // 记录模式：同包同标题默认 60 秒只记一条，否则 Karing 这类每秒刷新的包会写爆文件
        if (prefs.getBoolean(KEY_RECORD, true) && shouldRecord(pkg, title)) {
            record(sbnObj, title, text)
        }

        // 转发模式：默认关闭，避免和其他实时窗应用抢同一个位置
        if (Build.VERSION.SDK_INT < 36) return
        if (!prefs.getBoolean(KEY_FORWARD, false)) return
        if (title.isEmpty() && text.isEmpty()) return

        // 源通知本身已经是实时窗（promoted ongoing）：不接管，让它自己上岛。
        // 系统直接渲染原生实时窗的效果永远比我们二次转发好，抢过来只会互相顶掉。
        if (isPromotedOngoing(n)) {
            rememberDecision(prefs, pkg, title, RuleEngine.Decision(false, "源通知已是实时窗，不接管"))
            return
        }

        // 每个 App 的手动开关优先于规则：存在这个键就以它为准
        val override = if (prefs.contains(OVERRIDE_PREFIX + pkg)) {
            prefs.getBoolean(OVERRIDE_PREFIX + pkg, true)
        } else {
            null
        }

        // 判定顺序：手动开关 → 规则排除 → 白名单强制 → 语义闸 → 放行。
        // 「语义闸」是必要条件而不是补充条件：不在白名单的 App 只要正在下载/导航/通话，
        // 也应该自动上岛。反过来，同一个 App 里的聊天消息进不来。
        RuleEngine.ensureLoaded(this)
        val decision = when {
            override == false -> RuleEngine.Decision(false, "手动关闭")
            override == true -> RuleEngine.Decision(true, "手动开启")
            else -> {
                val skip = RuleEngine.skipReason(pkg, title, text)
                when {
                    skip != null -> RuleEngine.Decision(false, skip)
                    RuleEngine.isForceForward(pkg) -> RuleEngine.Decision(true, "白名单强制放行")
                    isPromotable(n, title, text) -> RuleEngine.Decision(true, "自动：进行中或高价值信息")
                    else -> RuleEngine.Decision(false, "不是进行中、也不是高价值信息")
                }
            }
        }
        rememberDecision(prefs, pkg, title, decision)
        if (decision.forward) forward(sbnObj, pkg, title, text)
    }

    /**
     * 实时窗该显示什么，两层判据满足其一即可：
     *   1. 进行中 —— 常驻通知、带进度、或者系统标了通话/导航/交通/服务/秒表
     *   2. 高价值单条 —— 验证码、取件码、车牌、检票口这些「值得不打开 App 就看到」的信息
     *
     * 微信的一句「嗯」两层都不满足，就不会上岛了；验证码会。
     */
    private fun isPromotable(n: Notification, title: String, text: String): Boolean {
        if (RuleEngine.matchesValue(title, text)) return true
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return true
        val e = n.extras
        if (e != null && e.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0) return true
        return n.category in ONGOING_CATEGORIES
    }

    /**
     * 原通知被撤掉（用户滑走、App 自己取消）时，把对应的胶囊一起收掉。
     * 三星对 promoted ongoing 通知的主动 cancel 不可靠，这条联动是最自然的收尾路径：
     * 外卖送达、原通知消失 → 胶囊也跟着消失。
     */
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val obj = sbn ?: return
        val pkg = obj.packageName ?: return
        if (pkg == SELF_PKG) return
        if (pkg != lastForwardedPkg) return
        lastForwardedPkg = null
        cancelForwarded(this)
    }

    /** 源通知是否已经带 promoted 标记（即源 App 自己就在用实时窗） */
    @Suppress("NewApi")
    private fun isPromotedOngoing(n: Notification): Boolean =
        Build.VERSION.SDK_INT >= 36 && (n.flags and Notification.FLAG_PROMOTED_ONGOING) != 0

    /** 记录限流：同一 key 在窗口内只放行一次 */
    private fun shouldRecord(pkg: String, title: String): Boolean {
        val key = "$pkg|$title"
        val now = System.currentTimeMillis()
        synchronized(recentRecords) {
            val last = recentRecords[key] ?: 0L
            if (now - last < RECORD_WINDOW_MS) return false
            recentRecords[key] = now
            if (recentRecords.size > 512) {
                val cutoff = now - RECORD_WINDOW_MS
                recentRecords.entries.removeAll { it.value < cutoff }
            }
        }
        return true
    }

    /** 把最近一次判定结果存下来，供界面显示，排查规则用 */
    private fun rememberDecision(
        prefs: android.content.SharedPreferences,
        pkg: String,
        title: String,
        decision: RuleEngine.Decision
    ) {
        prefs.edit()
            .putString(KEY_LAST_PKG, pkg)
            .putString(KEY_LAST_TITLE, title.take(60))
            .putString(KEY_LAST_RESULT, (if (decision.forward) "转发 · " else "不转发 · ") + decision.reason)
            .putLong(KEY_LAST_TS, System.currentTimeMillis())
            .apply()
    }

    private fun record(sbn: StatusBarNotification, title: String, text: String) {
        val n = sbn.notification ?: return
        val e = n.extras ?: return

        // 给界面维护一份「见过哪些 App」的索引，界面按最近活跃排序用它
        PackageIndex.record(applicationContext, sbn.packageName ?: "", title)

        val json = JSONObject()
        json.put("ts", System.currentTimeMillis())
        json.put("pkg", sbn.packageName ?: "")
        json.put("id", sbn.id)
        json.put("channel", n.channelId ?: "")
        json.put("category", n.category ?: "")
        json.put("title", title)
        json.put("text", text)
        json.put("bigText", e.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: "")
        json.put("subText", e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() ?: "")
        json.put("progressMax", e.getInt(Notification.EXTRA_PROGRESS_MAX, 0))
        json.put("progress", e.getInt(Notification.EXTRA_PROGRESS, 0))
        json.put("ongoing", (n.flags and Notification.FLAG_ONGOING_EVENT) != 0)

        try {
            logFile().appendText(json.toString() + "\n")
        } catch (_: Exception) {
            // 记录失败不影响其他逻辑
        }
    }

    companion object {
        const val CHANNEL_ID = "nowbar_bridge_forward"
        const val NOTIFY_ID = 2001
        const val SELF_PKG = "com.ljf.nowbarbridge"
        const val PREFS = "bridge"
        const val KEY_RECORD = "record_enabled"
        const val KEY_FORWARD = "forward_enabled"
        const val OVERRIDE_PREFIX = "app_"
        const val KEY_LAST_PKG = "last_pkg"
        const val KEY_LAST_TITLE = "last_title"
        const val KEY_LAST_RESULT = "last_result"
        const val KEY_LAST_TS = "last_ts"
        const val LOG_NAME = "notifications.jsonl"
        const val RECORD_WINDOW_MS = 60_000L
        const val TIMEOUT_MS = 30 * 60 * 1000L

        /** API 36.1 的胶囊短文本字段；用字符串 key 取，避免依赖编译期常量 */
        const val KEY_SHORT_CRITICAL_TEXT = "android.shortCriticalText"

        /**
         * 胶囊短文本的抽取规则，按顺序取第一个命中：时间 > 距离 > 状态词。
         * 时间排第一是因为外卖/打车/下载都在用「还剩多久」表达进度，信息量最高。
         */
        private val SHORT_RULES = listOf(
            Regex("""\d+\s*小时(?:\s*\d+\s*分)?|\d+\s*分钟|\d+\s*秒钟?"""),
            Regex("""\d+(?:\.\d+)?\s*(?:公里|千米|米)"""),
            Regex("""配送中|派送中|送达中|取餐中|制作中|备餐中|通话中|播放中|导航中|行驶中|下载中|安装中|排队中|检票中|候车中|等待中|登机中""")
        )

        private val recentRecords = HashMap<String, Long>()

        /** 系统认为「正在进行」的通知类别 */
        private val ONGOING_CATEGORIES = setOf(
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_STOPWATCH
        )

        /** 当前正在转发谁的通知；原通知被撤时用来判断要不要收掉胶囊 */
        @Volatile
        var lastForwardedPkg: String? = null

        fun logFileOf(ctx: Context): File = File(ctx.filesDir, LOG_NAME)

        /**
         * 撤掉转发出去的那条通知。
         *
         * 直接 cancel 在三星上不一定有效：promoted ongoing 通知由 SystemUI 的实时窗容器管理，
         * 单靠 cancel(id) 有时会留下一具"僵尸"记录，通知栏和实时窗里还在。
         * 所以先用一条同 id 的普通通知把它顶掉（去掉 promoted / ongoing 属性、1 毫秒后自动过期），
         * 再补一次 cancel。两步任意一步生效都能清掉。
         */
        fun cancelForwarded(ctx: Context) {
            val app = ctx.applicationContext
            val nm = app.getSystemService(NotificationManager::class.java) ?: return
            runCatching {
                val builder = Notification.Builder(app, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle("")
                    .setOngoing(false)
                    .setAutoCancel(true)
                    .setTimeoutAfter(1)
                if (Build.VERSION.SDK_INT >= 36) {
                    builder.setRequestPromotedOngoing(false)
                }
                nm.notify(NOTIFY_ID, builder.build())
            }
            nm.cancel(NOTIFY_ID)
        }
    }

    private fun logFile(): File = logFileOf(applicationContext)

    /**
     * 应用图标缓存。
     * 只缓存一份 Bitmap：实时窗胶囊自己会把 smallIcon 渲染成左侧的大图标，
     * 再额外 setLargeIcon 就会变成左右各一个同样的图标。
     */
    private val iconCache = HashMap<String, Icon?>()

    private fun iconOf(pkg: String): Icon? {
        synchronized(iconCache) {
            if (iconCache.containsKey(pkg)) return iconCache[pkg]
        }
        val result = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            val d = packageManager.getApplicationIcon(ai)
            val w = d.intrinsicWidth.takeIf { it > 0 } ?: 96
            val h = d.intrinsicHeight.takeIf { it > 0 } ?: 96
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            d.setBounds(0, 0, canvas.width, canvas.height)
            d.draw(canvas)
            Icon.createWithBitmap(bmp)
        }.getOrNull()
        synchronized(iconCache) { iconCache[pkg] = result }
        return result
    }

    @Suppress("NewApi")
    private fun forward(sbn: StatusBarNotification, pkg: String, title: String, text: String) {
        val n = sbn.notification ?: return
        val e = n.extras ?: return
        val nm = getSystemService(NotificationManager::class.java) ?: return

        val ch = NotificationChannel(
            CHANNEL_ID,
            "转发到实时窗",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "把其他应用的通知转发到实时窗"
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)

        // 胶囊上的空间很小：标题只留原文，「是哪个应用」已经由图标说明了，
        // 再拼一个「· com.tencent.mm」只会把正文挤掉
        val contentTitle = if (title.isEmpty()) pkg else title
        val contentText = if (text.isEmpty()) title else text

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(contentTitle)
            .setContentText(contentText)
            .setOngoing(true)
            .setShortCriticalText(shortTextOf(e, title, text).toString())
            .setRequestPromotedOngoing(true)
            // 兜底过期：三星上主动撤销不一定生效，别让胶囊永久占着实时窗
            .setTimeoutAfter(TIMEOUT_MS)

        // 尽量沿用源通知的语义字段：副标题、时间、颜色、分类、进度、第一个按钮。
        // 原生 App 的实时窗之所以"看着对"，就是因为它把这些字段都填了，而不是只填标题正文。
        e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.takeIf { it.isNotEmpty() }?.let { builder.setSubText(it.toString()) }
        if (n.`when` > 0L) builder.setWhen(n.`when`)
        if (n.color != 0) builder.setColor(n.color)
        n.category?.let { builder.setCategory(it) }

        val max = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val cur = e.getInt(Notification.EXTRA_PROGRESS, 0)
        if (max > 0) builder.setProgress(max, cur.coerceIn(0, max), false)

        n.actions?.firstOrNull()?.let { a ->
            runCatching {
                builder.addAction(Notification.Action.Builder(a.icon, a.title, a.actionIntent).build())
            }
        }

        // 只设 smallIcon：胶囊会把它渲染成左侧的应用图标。
        // 之前同时设了 largeIcon，结果左右各出现一个同样的图标。
        val appIcon = iconOf(pkg)
        builder.setSmallIcon(appIcon ?: Icon.createWithResource(this, android.R.drawable.stat_notify_sync))

        // 直接复用原通知的点击意图：点胶囊就跳到那个 App 的具体页面
        if (n.contentIntent != null) {
            builder.setContentIntent(n.contentIntent)
        }

        nm.notify(NOTIFY_ID, builder.build())
        lastForwardedPkg = pkg
    }

    /**
     * 胶囊上那行短文本，按优先级取：
     *   1. 源通知自己带的胶囊短文本（原生 App 才会填）
     *   2. 从正文/标题里按模式抽出关键值 —— 「预计 12 分钟送达」→「12 分钟」，
     *      直接截前十个字只会得到「预计 12 分…」这种半截话
     *   3. 最后才退回截断
     *
     * key 用字符串而不是常量 —— 这个字段是 API 36.1 才有的，取不到也不该影响编译。
     */
    private fun shortTextOf(e: Bundle, title: String, text: String): String {
        runCatching {
            val raw = e.getCharSequence(KEY_SHORT_CRITICAL_TEXT)
            if (!raw.isNullOrEmpty()) return raw.toString()
        }
        shortFrom(text)?.let { return it }
        shortFrom(title)?.let { return it }
        return when {
            text.isNotEmpty() && text.length <= 10 -> text
            text.length > 10 -> text.take(10)
            title.isNotEmpty() -> title.take(10)
            else -> "通知"
        }
    }

    /** 从一段文字里抽出最有信息量的短片段；抽不到返回 null */
    private fun shortFrom(source: CharSequence): String? {
        if (source.isEmpty()) return null
        val s = source.toString()
        for (rule in SHORT_RULES) {
            val m = rule.find(s) ?: continue
            val hit = m.value.replace(" ", "").trim()
            if (hit.isNotEmpty() && hit.length <= 12) return hit
        }
        return null
    }
}
