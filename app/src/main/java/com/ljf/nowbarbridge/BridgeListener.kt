package com.ljf.nowbarbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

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
        if (Build.VERSION.SDK_INT < 36) return

        val pkg = sbnObj.packageName ?: return
        if (pkg in SKIP_PKGS) return

        val n = sbnObj.notification ?: return
        val extras = n.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()

        // 没有标题也没有正文的通知没有展示价值，跳过
        if (title.isEmpty() && text.isEmpty()) return

        forward(pkg, title, text)
    }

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
