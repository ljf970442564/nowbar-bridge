package com.ljf.nowbarbridge

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private val channelId = "nowbar_bridge_live"
    private val notifyId = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val status = TextView(this).apply {
            text = buildStatusText()
            textSize = 15f
            setPadding(48, 72, 48, 24)
        }

        val btnPost = Button(this).apply {
            text = "发一条实时窗通知"
            setOnClickListener { postLiveUpdate(status) }
        }

        val btnCancel = Button(this).apply {
            text = "撤掉"
            setOnClickListener {
                getSystemService(NotificationManager::class.java).cancel(notifyId)
                status.text = "已撤销"
            }
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status)
            addView(btnPost)
            addView(btnCancel)
        })
    }

    private fun buildStatusText(): String {
        val sb = StringBuilder()
        sb.appendLine("NowBarBridge 0.2.0")
        sb.appendLine("SDK_INT = ${Build.VERSION.SDK_INT}")
        sb.appendLine("设备 = ${Build.MODEL}")
        sb.appendLine()
        sb.appendLine("点按钮往实时窗发一条通知。")
        sb.appendLine("如果顶栏出现胶囊、锁屏能看到进度，说明链路通了。")
        return sb.toString()
    }

    @Suppress("NewApi")
    private fun postLiveUpdate(status: TextView) {
        val nm = getSystemService(NotificationManager::class.java)

        val channel = NotificationChannel(
            channelId,
            "实时窗活动",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "NowBarBridge 测试通道"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)

        if (Build.VERSION.SDK_INT >= 36) {
            val n: Notification = Notification.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("NowBarBridge 测试")
                .setContentText("这条通知应该出现在实时窗")
                .setOngoing(true)
                .setShortCriticalText("测试中")
                .setRequestPromotedOngoing(true)
                .build()
            nm.notify(notifyId, n)
            status.text = "已发送（API 36 实时窗路径）"
        } else {
            val n: Notification = Notification.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("NowBarBridge 测试")
                .setContentText("设备低于 Android 16，只能发普通常驻通知")
                .setOngoing(true)
                .build()
            nm.notify(notifyId, n)
            status.text = "已发送（普通常驻通知，SDK ${Build.VERSION.SDK_INT}）"
        }
    }
}
