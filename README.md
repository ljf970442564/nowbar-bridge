# nowbar-bridge

把普通通知转成 Android 16 的 Live Updates，让它出现在三星 One UI 的实时窗（Now Bar）里。

纯原生实现，零第三方依赖；界面用 Compose。

---

## 当前状态：0.6.14

| 能力 | 说明 |
|---|---|
| 通知监听 | `NotificationListenerService` 拦全系统通知 |
| 判定 | 三层：**进行中** / **高价值单条** / **白名单强制**，其余默认放行 |
| 规则 | 外置 `rules.json`，可导出到「下载」、可绑定外部文件、改完热加载 |
| 界面 | 总开关 + 每 App 开关 + 最近一次判定 + 应用列表（按最近活跃排序） |
| 转发 | 继承源通知的图标、点击意图、进度、副标题、时间、颜色、分类、第一个按钮 |
| 与原生共存 | 源通知本身已是实时窗（`FLAG_PROMOTED_ONGOING`）时**不接管**，让原生自己渲染 |
| 兜底 | 源通知消失时联动收胶囊；30 分钟超时；关闭转发时尝试撤销 |

### 判定顺序（0.6.14 起）

```
① 每 App 手动开关：关 → 不上岛；开 → 上岛（跳过后面全部）
② 规则排除：skipPackages / skipKeywords 命中 → 不上岛
③ 白名单强制：forwardPackages 命中 → 上岛（跳过语义闸）
④ 语义闸：满足其一才继续
     · 常驻（FLAG_ONGOING_EVENT）
     · 带进度（EXTRA_PROGRESS_MAX > 0）
     · category ∈ {call, navigation, transport, progress, service, stopwatch}
     · 命中 valuePatterns（验证码、取件码、车牌、检票口、登机口……）
⑤ 其余 → 放行
```

**关键点**：语义闸是**必要条件**而不是附加条件。早先版本把规则放在前面，结果「不在白名单的 App 即使正在下载也不上岛」（Komi Store 就是踩这个）。现在的写法让任何 App 的进行中活动都能上岛，而同一个 App 里的聊天消息进不来。

### 规则文件

`assets/rules.json` 是内置默认值；`files/rules.json` 是用户副本，存在时优先。

```json
{
  "version": 1,
  "forwardPackages": ["com.tencent.mm"],
  "skipPackages": ["android", "com.android.systemui"],
  "forwardKeywords": ["配送中", "已接单"],
  "skipKeywords": ["充电中", "正在下载"],
  "valuePatterns": ["验证码[^0-9]{0,6}\\d{4,8}", "检票口\\s*[0-9A-Z]+"]
}
```

- 改完**不需要重装**：按文件修改时间热加载
- 界面「导出规则」→ 写入 `下载/nowbar-rules.json`
- 界面「导入/绑定规则」→ 系统文件选择器选一次，之后每次 `onResume` 自动比对内容，改了同步进来
- 导入前会校验 JSON 合法性，不合法就跳过，不会把 App 搞崩

---

## 构建与发布

推送 `main` 即触发 Actions：AGP 9.5.3 / Gradle 9.9.3 / JDK 21 / compileSdk 37.1。

产物两处：

```
release（推荐）：https://github.com/ljf970442564/nowbar-bridge/releases/latest/download/app-debug.apk
artifact（需 token）：Actions → nowbar-bridge-debug
```

release 的 tag 用版本号（`v0.6.14`）；**不要写死成 `latest`** —— 否则 Komi / Obtainium 这类更新器只会显示 `latest → latest`，看不出从哪个版本升到哪个版本。

签名固定在仓库 secrets 里（`KEYSTORE_B64` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD`），所以后续版本可以**覆盖安装**，不需要卸载，数据保留。

---

## 踩过的坑（按遇到的顺序）

### 版本链（2026-12-12 实测）

Compose BOM 2026.12（Material 3 1.5）**强制要求 AGP 9.1+**，进而要求 Gradle 9.x 和 JDK 21：

| 项 | 值 | 说明 |
|---|---|---|
| AGP | 9.5.3 | 8.x 会报 `requires Android Gradle plugin 9.1.0 or higher` |
| Gradle | 9.9.3 | AGP 9 需要 Gradle 9.x |
| JDK | 21 | AGP 9 的下限 |
| compileSdk | 37 + `compileSdkMinor = 1` | 平台包 `platforms;android-37.1` |
| Compose BOM | 2026.12.00 | |

### AGP 9 内置 Kotlin，不能再单独应用 kotlin.android

```kotlin
// ❌ 报 "Failed to apply plugin 'com.jetbrains.kotlin.android'"，提示：
//    Solution: Remove the 'org.jetbrains.kotlin.android' plugin
id("org.jetbrains.kotlin.android")
```

但 **Compose 编译器插件仍然必须显式应用**（Kotlin 2.0 起的硬要求），否则报：

```
Starting in Kotlin 2.0, the Compose Compiler Gradle plugin is required when compose is enabled
```

结论：只保留 `id("com.android.application")` + `id("org.jetbrains.kotlin.plugin.compose")`。

### `setShortCriticalText` / `setSubText` 只收 String

在这个 SDK 上两个方法都只接受 `String?`，传 `CharSequence` 直接编译失败：

```
e: Argument type mismatch: actual type is 'CharSequence', but 'String?' was expected
```

弹胶囊短文本用 `.toString()` 兜一层。另外 `setShortCriticalText` 是 **API 36.1** 的，需要 `compileSdk = 36/37 + compileSdkMinor = 1`，而 `compileSdkExtension = 1` 会去找不存在的 `platforms;android-36-ext1`（只有 ext18 / ext19），别用它。

### 三星的 promoted ongoing 通知，应用侧撤不掉

一旦被系统提升成实时窗胶囊，以下手段**全部无效**（实测）：

| 手段 | 结果 |
|---|---|
| `NotificationManager.cancel(id)` | 胶囊还在 |
| 先发同 id 普通通知顶掉，再 cancel | 还在 |
| `adb shell cmd notification ...` | 没有 cancel 子命令（只有 post/get/snooze/list） |
| 只有**卸载重装**或**重启手机**能清掉 | ✅ |

所以现在的策略不是「撤」，而是让它**自然消失**：源通知消失时联动取消 + `setTimeoutAfter(30 分钟)` 兜底。

### targetSdk 35+ 强制 edge-to-edge

内容会画到状态栏底下，标题被压住。两层都要处理：

```kotlin
Modifier.systemBarsPadding()                       // 让出系统栏高度
WindowCompat.getInsetsController(...)              // 系统栏图标改深色，白底上才看得见
    .isAppearanceLightStatusBars = true
```

### Android 11+ 包可见性：第三方应用名查不到

不声明 `QUERY_ALL_PACKAGES` 时，`PackageManager` 只看得到系统应用，用户自己装的 App 一律 `NameNotFoundException`，界面上只能显示包名（Spotify、连接至 Windows 都踩过）。

```xml
<uses-permission android:name="android.permission.QUERY_ALL_PACKAGES" />
```

注意：**显示成包名还有另一个原因**——包已经被卸载，而索引里还留着旧条目。所以取名字失败时要顺手把死包从索引里删掉。

### 图标：只设 smallIcon，别同时设 largeIcon

两个字段都塞同一个应用图标，胶囊上会**左右各出现一个**同样的图标。只留 `setSmallIcon` 即可。

### CI 插件解析会间歇性失败

```
Plugin [id: 'org.jetbrains.kotlin.plugin.compose', version: '2.2.20'] was not found
Searched in: Google / MavenRepo / Gradle Central Plugin Repository
```

同一个版本、同一份配置，**四次里只成一次**；而 Maven Central 上该版本一直存在。属 runner 侧网络抖动，不是代码问题。

两个应对：
1. `settings.gradle.kts` 的 `pluginManagement` 多挂镜像源（阿里云两个），五源取其一，实测加上后一次通过
2. 遇到这个报错**直接重跑**比查代码快

另外 GitHub 侧也有抖动：`git push` 会报 `OpenSSL SSL_read: unexpected eof`，重试即可；`gh run download` 会报 `unexpected EOF`，改用 `gh api .../artifacts/<id>/zip > x.zip` 更稳（artifact 下载走另一条 CDN，这条线路只有 5–13 KB/s，12 MB 要十几分钟）。

### git 在 Actions 上生成 debug 签名 ≠ 固定签名

旧版本每次构建签名都不同，更新必须 `adb uninstall`，记录全丢。现在用仓库 secrets 里的固定 keystore，**覆盖安装**即可，这是能不能持续迭代的关键。

### 三星「应用分身」会收到一份副本

`adb install` 会把包分发给所有 running user，包括 `User 96`（DUAL_APP）和 `User 150`（Secure Folder），桌面出现两个图标。装完清理，或者一开始就只装主用户：

```bash
adb push app-debug.apk /data/local/tmp/x.apk
adb shell pm install --user 0 -r /data/local/tmp/x.apk
adb shell pm uninstall --user 96 <package>      # 万一已经分发了
```

### 不要用 `android-actions/setup-android`

它内部执行 `sdkmanager tools`，而 Google 早把 `tools` 从 SDK 仓库删了，必然失败。runner 预装了完整 SDK，删掉这一步直接用。

### Gradle wrapper 要在空目录生成

在项目目录里跑 `gradle wrapper` 会先配置 build 脚本、把 AGP 拉起来，而宿主自带 gradle 版本未必够（runner 上是 9.9.3，搭配 AGP 8.x 会炸）。正确做法是在 `/tmp` 里生成再拷回来，且那个空目录里得先有一个 `settings.gradle`，否则报 `Directory does not contain a Gradle build`。

### PowerShell 解析 `adb devices` 的坑

只有一台设备时，`Where-Object` 返回的是**字符串不是数组**，`$hit[0]` 取到的是第一个字符（`a`），于是得到 `device 'a' not found`。写成 `@($hit)[0]` 强制数组。

---

## 下一步

1. **场景模板**：每个场景一套匹配规则 + 配色 + 超时 + 点击目标，界面上逐场景开关（对齐「实时窗增强」那类工具的体验）
2. 每场景命中统计，用来判断哪些场景真有用
3. `setStyle`（BigText / Metric）的继承
