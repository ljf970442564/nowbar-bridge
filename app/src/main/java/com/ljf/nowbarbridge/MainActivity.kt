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

    private lateinit var tvCount: TextView
    private lateinit var tvLast: TextView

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
                // 关掉转发就把已经发出去的那条撤掉，否则它会一直挂在实时窗里
                if (!v) {
                    getSystemService(NotificationManager::class.java).cancel(BridgeListener.NOTIFY_ID)
                }
            }
        }

        tvCount = TextView(this).apply {
            text = "已记录：" + logSizeText()
            setPadding(48, 24, 48, 8)
        }

        tvLast = TextView(this).apply {
            text = lastDecisionText()
            textSize = 13f
            setPadding(48, 0, 48, 24)
        }

        val btnClear = Button(this).apply {
            text = "清空记录"
            setOnClickListener {
                BridgeListener.logFileOf(this@MainActivity).delete()
                tvCount.text = "已记录：0 字节"
            }
        }

        val btnRules = Button(this).apply {
            text = "生成可编辑的规则文件"
            setOnClickListener {
                val f = RuleEngine.materializeUserCopy(this@MainActivity)
                tvLast.text = if (f == null) {
                    "规则文件生成失败"
                } else {
                    "规则文件：${f.absolutePath}\n改完保存即可生效"
                }
            }
        }

        val btnDismiss = Button(this).apply {
            text = "撤掉实时窗里转发的那条"
            setOnClickListener {
                getSystemService(NotificationManager::class.java).cancel(BridgeListener.NOTIFY_ID)
                tvLast.text = "已撤掉转发的实时窗通知"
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
            addView(tvLast)
            addView(btnClear)
            addView(btnRules)
            addView(status)
            addView(btnPost)
            addView(btnCancel)
            addView(btnDismiss)
            addView(btnPerm)
        })
    }

    private fun logSizeText(): String {
        val f = BridgeListener.logFileOf(this)
        if (!f.exists()) return "0 字节"
        val kb = f.length() / 1024.0
        return if (kb < 1024) String.format("%.0f KB", kb) else String.format("%.1f MB", kb / 1024)
    }

    private fun lastDecisionText(): String {
        val p = getSharedPreferences(BridgeListener.PREFS, MODE_PRIVATE)
        val pkg = p.getString(BridgeListener.KEY_LAST_PKG, null) ?: return "最近判定：暂无（还没收到通知）"
        val title = p.getString(BridgeListener.KEY_LAST_TITLE, "") ?: ""
        val result = p.getString(BridgeListener.KEY_LAST_RESULT, "") ?: ""
        return "最近判定：$pkg\n　$title → $result"
    }

    override fun onResume() {
        super.onResume()
        if (::tvCount.isInitialized) tvCount.text = "已记录：" + logSizeText()
        if (::tvLast.isInitialized) tvLast.text = lastDecisionText()
    }

    private fun isListenerEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        return flat?.contains(packageName) == true
    }

    private fun buildStatusText(): String {
        val sb = StringBuilder()
        sb.appendLine("NowBarBridge 0.5.0")
        RuleEngine.ensureLoaded(this)
        sb.appendLine("规则：${RuleEngine.sourceLabel()} v${RuleEngine.ruleVersion()}")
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
