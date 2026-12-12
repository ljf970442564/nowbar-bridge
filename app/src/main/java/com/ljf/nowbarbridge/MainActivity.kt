package com.ljf.nowbarbridge

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat

/**
 * 界面壳：只负责把 [MainStore] 的状态交给 Compose 画出来，并转发用户的动作。
 * 所有状态变化都在 [MainStore] 里，这里不持有任何业务逻辑。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 强制 edge-to-edge（targetSdk 35+）后，内容画在状态栏底下，
        // 而系统栏图标默认是浅色，白底上会看不见 —— 显式要求深色图标。
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        MainStore.refresh(this)

        setContent {
            MaterialTheme {
                val state by MainStore.state.collectAsState()

                LaunchedEffect(Unit) {
                    MainStore.refresh(this@MainActivity)
                }

                // 选一个外部规则文件绑定下来，之后改那个文件切回来就生效
                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) MainStore.importRules(this@MainActivity, uri)
                }

                MainScreen(
                    state = state,
                    onForwardChanged = { MainStore.setForward(this@MainActivity, it) },
                    onRecordChanged = { MainStore.setRecord(this@MainActivity, it) },
                    onAppChanged = { pkg, on -> MainStore.setApp(this@MainActivity, pkg, on) },
                    onClearLog = { MainStore.clearLog(this@MainActivity) },
                    onExportRules = { MainStore.exportRules(this@MainActivity) },
                    onImportRules = {
                        importLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                    },
                    onNotificationAccess = {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 绑过规则文件的话，先把外部改动同步进来，再刷新界面
        MainStore.refreshFromBoundUri(this)
        MainStore.refresh(this)
    }
}
