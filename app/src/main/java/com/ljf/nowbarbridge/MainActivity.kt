package com.ljf.nowbarbridge

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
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

        val prefs = getSharedPreferences(BridgeListener.PREFS, MODE_PRIVATE)

        val swRecord = Switch(this).apply {
            text = "记录通知样本（用来设计规则）"
            isChecked = prefs.getBoolean(BridgeListener.KEY_RECORD, true)
            setOnCheckedChangeListener { _, v ->
                prefs.edit().putBoolean(BridgeListener.KEY_RECORD, v).apply()
            }
        }

        val swForward = Switch(this).apply {
            text = "转发到实时窗（默认关，避免抢占）"
            isChecked = prefs.getBoolean(BridgeListener.KEY_FORWARD, false)
            setOnCheckedChangeListener { _, v ->
                prefs.edit().putBoolean(BridgeListener.KEY_FORWARD, v).apply()
            }
        }

        val tvCount = TextView(this).apply {
            text = "已记录：${countLines()} 条"
            setPadding(48, 24, 48, 24)
        }

        val btnClear = Button(this).apply {
            text = "清空记录"
            setOnClickListener {
                BridgeListener.logFileOf(this@MainActivity).delete()
                tvCount.text = "已记录：0 条"
            }
        }

        val btnPerm = Button(this).apply {
            text = "打开通知使用权设置"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(swRecord)
            addView(swForward)
            addView(tvCount)
            addView(btnClear)
            addView(status)
            addView(btnPost)
            addView(btnCancel)
            addView(btnPerm)
        })
    }

    private fun countLines(): Int {
        val f = BridgeListener.logFileOf(this)
        if (!f.exists()) return 0
        return try {
            f.readLines().size
        } catch (_: Exception) {
            0
        }
    }

    private fun isListenerEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        return flat?.contains(packageName) == true
    }

    private fun buildStatusText(): String {
        val sb = StringBuilder()
        sb.appendLine("NowBarBridge 0.4.0")
        sb.appendLine("SDK_INT = ${Build.VERSION.SDK_INT}")
        sb.appendLine("设备 = ${Build.MODEL}")
        sb.appendLine()
        sb.appendLine("通知使用权：" + if (isListenerEnabled()) "已授权 ✅" else "未授权 ❌")
        sb.appendLine()
        sb.appendLine("授权后，其他 App 的通知会自动转发到实时窗。")
        sb.appendLine("上面两个按钮是手动测试用的。")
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

        val builderTop = Notification.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("NowBarBridge 测试")
            .setOngoing(true)

        if (Build.VERSION.SDK_INT >= 36) {
            val n: Notification = builderTop
                .setContentText("这条通知应该出现在实时窗")
                .setShortCriticalText("测试中")
                .setRequestPromotedOngoing(true)
                .build()
            nm.notify(notifyId, n)
            status.text = "已发送（API 36 实时窗路径）"
        } else {
            val n: Notification = builderTop
                .setContentText("设备低于 Android 16，只能发普通常驻通知")
                .build()
            nm.notify(notifyId, n)
            status.text = "已发送（普通常驻通知，SDK ${Build.VERSION.SDK_INT}）"
        }
    }
}
