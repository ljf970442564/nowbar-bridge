package com.ljf.onex

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 一屏放完，不做多页面：状态 → 两个总开关 → 允许上岛的 App 列表 → 底部动作。
 * 列表里的开关是「这个 App 允不允许上岛」，与 rules.json 的判定合并成最终结果。
 */
@Composable
fun MainScreen(
    state: UiState,
    onForwardChanged: (Boolean) -> Unit,
    onRecordChanged: (Boolean) -> Unit,
    onAppCycle: (String) -> Unit,
    onClearLog: () -> Unit,
    onExportRules: () -> Unit,
    onImportRules: () -> Unit,
    onNotificationAccess: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // targetSdk 35+ 起系统强制 edge-to-edge，内容会画到状态栏/导航栏底下，
                // 所以这里要让出系统栏的位置，否则标题会被状态栏压住
                .systemBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = "onex",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = statusLine(state),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!state.listenerGranted) {
                Spacer(Modifier.height(10.dp))
                WarningCard(
                    title = "还没有通知使用权",
                    body = "没有它读不到别的 App 的通知，现在什么都转发不了。",
                    action = "去开启",
                    onAction = onNotificationAccess
                )
            }

            Spacer(Modifier.height(12.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    SwitchRow(
                        title = "转发到实时窗",
                        subtitle = if (state.forwardOn) "已开启 · 命中的通知会顶到实时窗" else "已关闭 · 只记录不转发",
                        checked = state.forwardOn,
                        onCheckedChange = onForwardChanged
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    SwitchRow(
                        title = "记录通知样本",
                        subtitle = "已记录 " + humanSize(state.logBytes) + " · 用来判断哪些 App 值得上岛",
                        checked = state.recordOn,
                        onCheckedChange = onRecordChanged
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "允许上岛的 App",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (state.apps.isEmpty()) "" else "${state.apps.count { it.allowed }} / ${state.apps.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(6.dp))

            if (state.apps.isEmpty()) {
                EmptyHint(state.recordOn)
            } else {
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(items = state.apps, key = { it.pkg }) { row ->
                        AppRowItem(row = row, onCycle = { onAppCycle(row.pkg) })
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                }
            }

            if (state.apps.isNotEmpty()) Spacer(Modifier.height(4.dp))
            if (state.lastResult.isNotEmpty()) {
                Text(
                    text = "最近一次判断：" + state.lastResult,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
            }

            if (state.message.isNotEmpty()) {
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onExportRules, modifier = Modifier.weight(1f)) {
                    Text("导出规则", style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(onClick = onImportRules, modifier = Modifier.weight(1f)) {
                    Text("导入/绑定规则", style = MaterialTheme.typography.labelLarge)
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = onClearLog, modifier = Modifier.fillMaxWidth()) {
                Text("清空记录", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun statusLine(state: UiState): String {
    val listener = if (state.listenerGranted) "通知使用权已授权" else "通知使用权未授权"
    val rule = if (state.ruleVersion > 0) "规则 v${state.ruleVersion}（${state.ruleSource}）" else "规则未加载"
    return "$listener · $rule"
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AppRowItem(row: AppRow, onCycle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = row.lastTitle.ifBlank { row.pkg } + " · " + ago(row.lastTs) + " · " + row.count + " 条",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = switchLabel(row),
                style = MaterialTheme.typography.labelSmall,
                color = if (row.switch == AppSwitch.FOLLOW) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        }
        Switch(
            checked = row.switch == AppSwitch.FORCE_ON,
            onCheckedChange = { onCycle() },
            // 「跟随规则」的开关做成灰的：一眼能看出这是规则在管，不是你自己关的
            colors = if (row.switch == AppSwitch.FOLLOW) {
                SwitchDefaults.colors(
                    uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                    uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant
                )
            } else {
                SwitchDefaults.colors()
            }
        )
    }
}

/** 三态各说一句人话，省得再去猜开关代表什么 */
private fun switchLabel(row: AppRow): String = when (row.switch) {
    AppSwitch.FOLLOW -> if (row.allowed) "跟随规则 · 规则允许" else "跟随规则 · 规则会拦"
    AppSwitch.FORCE_ON -> "手动 · 强制上岛"
    AppSwitch.FORCE_OFF -> "手动 · 强制不上岛"
}

@Composable
private fun EmptyHint(recordOn: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (recordOn) "还没有收到过通知" else "记录已关闭，先打开上面的「记录通知样本」",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "等有 App 发过通知，这里就会按最近活跃排出来",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun WarningCard(title: String, body: String, action: String, onAction: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            TextButton(onClick = onAction, modifier = Modifier.padding(top = 2.dp)) {
                Text(action)
            }
        }
    }
}

private fun humanSize(bytes: Long): String {
    if (bytes <= 0) return "0 字节"
    val kb = bytes / 1024.0
    return if (kb < 1024) String.format("%.0f KB", kb) else String.format("%.1f MB", kb / 1024)
}

private fun ago(ts: Long): String {
    if (ts <= 0) return "未知"
    val diff = System.currentTimeMillis() - ts
    val min = diff / 60000
    return when {
        min < 1 -> "刚刚"
        min < 60 -> "${min} 分钟前"
        min < 60 * 24 -> "${min / 60} 小时前"
        else -> "${min / (60 * 24)} 天前"
    }
}
