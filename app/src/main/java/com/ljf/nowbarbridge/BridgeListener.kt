package com.ljf.nowbarbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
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

    companion object {
        const val CHANNEL_ID = "nowbar_bridge_forward"
        const val NOTIFY_ID = 2001
        const val SELF_PKG = "com.ljf.nowbarbridge"
        private val SKIP_PKGS = setOf(
            SELF_PKG,
            "android",
            "com.android.systemui",
            "com.android.settings"
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val sbnObj = sbn ?: return
        val pkg = sbnObj.packageName ?: return
        if (pkg == SELF_PKG) return

        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        // 记录模式：把通知样本写进私有目录，供后续设计规则使用
        if (prefs.getBoolean(KEY_RECORD, true)) {
            record(sbnObj)
        }

        // 转发模式：默认关闭，避免和其他实时窗应用抢同一个位置
        if (Build.VERSION.SDK_INT < 36) return
        if (!prefs.getBoolean(KEY_FORWARD, false)) return
        if (pkg in SKIP_PKGS) return

        val n = sbnObj.notification ?: return
        val extras = n.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()

        if (title.isEmpty() && text.isEmpty()) return

        forward(pkg, title, text)
    }

    private fun record(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        val e = n.extras ?: return

        val json = JSONObject()
        json.put("ts", System.currentTimeMillis())
        json.put("pkg", sbn.packageName ?: "")
        json.put("id", sbn.id)
        json.put("channel", n.channelId ?: "")
        json.put("category", n.category ?: "")
        json.put("title", e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "")
        json.put("text", e.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "")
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
        const val LOG_NAME = "notifications.jsonl"

        fun logFileOf(ctx: Context): File = File(ctx.filesDir, LOG_NAME)

        private val SKIP_PKGS = setOf(
            SELF_PKG,
            "android",
            "com.android.systemui",
            "com.android.settings"
        )
    }

    private fun logFile(): File = logFileOf(applicationContext)

    @Suppress("NewApi")
    private fun forward(pkg: String, title: String, text: String) {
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

        // 胶囊上的短文本：优先用正文，太长就截断
        val short = when {
            text.isNotEmpty() && text.length <= 10 -> text
            text.length > 10 -> text.take(10)
            title.isNotEmpty() -> title.take(10)
            else -> "通知"
        }

        val contentTitle = if (title.isEmpty()) pkg else "$title · $pkg"
        val contentText = if (text.isEmpty()) title else text

        val out: Notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(contentTitle)
            .setContentText(contentText)
            .setOngoing(true)
            .setShortCriticalText(short)
            .setRequestPromotedOngoing(true)
            .build()

        nm.notify(NOTIFY_ID, out)
    }
}
