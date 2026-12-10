# nowbar-bridge

Samsung One UI 实时窗（Now Bar）桥接。把普通通知转成 Android 16 的 Live Updates，让它出现在三星实时窗里。

## 当前状态

- **0.2.0** —— 实时窗链路**已验证通过**（手机上点按钮，顶栏出现胶囊）
- 目前只有一个测试按钮，还没有通知监听和规则表

## 技术要点（踩过的坑，别重犯）

### 1. promoted 接口是 API 36.1，不是 36

`setShortCriticalText()` 和 `setRequestPromotedOngoing()` 是 **Android 16 QPR1（API 36.1）** 才有的。用 compileSdk 36 编译会直接 `Unresolved reference`。

需要三者同时满足：

| 项 | 值 |
|---|---|
| AGP | **8.10.0**（8.9 不支持 `compileSdkMinor`） |
| Gradle | **8.13** |
| SDK 平台 | `platforms;android-36.1` |

`app/build.gradle.kts`：

```kotlin
compileSdk = 36
compileSdkMinor = 1
```

⚠️ **不要用 `compileSdkExtension = 1`** —— 它会去找 `platforms;android-36-ext1`，那个包在 Google 的仓库里**不存在**（只有 ext18 / ext19）。

### 2. 不要用 androidx.core

`androidx.core:core-ktx:1.19.1` 要求 **compileSdk 37**，`1.16.0` 又没有上面两个方法。直接写原生 `Notification.Builder` 最省事，零依赖。

### 3. 权限

```xml
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.POST_PROMOTED_NOTIFICATIONS" />
```

后者是非运行时权限，但必须声明，否则系统不认。

### 4. GitHub Actions 上不要用 setup-android

`android-actions/setup-android@v3` 内部执行 `sdkmanager tools`，而 Google 早把 `tools` 从 SDK 仓库删了 ⇒ 必然失败。runner 本身预装了完整 SDK（含 `android-36.1`），删掉这一步直接用即可。

### 5. debug 签名每次构建都不一样

Actions 每次跑都是全新环境，自动生成的 debug keystore 自然不同 ⇒ `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。更新时必须先 `adb uninstall`。（TODO：把 keystore 固定在仓库 secrets 里）

### 6. 三星「应用分身」会收到一份副本

`adb install` 会把包分发给所有 running user，其中包括 `User 96`（DUAL_APP 应用分身）和 `User 150`（Secure Folder）。结果是桌面上出现两个图标。装完要清理：

```bash
adb shell pm uninstall --user 96 <package>
```

或者改用只装主用户的方式：

```bash
adb push app-debug.apk /data/local/tmp/x.apk
adb shell pm install --user 0 -r /data/local/tmp/x.apk
```

## 下一步

1. `NotificationListenerService` 监听全系统通知
2. 规则表（`assets/rules.json`，外置可编辑）内置国内 App 白名单与匹配规则
3. 总开关 + 分应用开关
4. 固定签名，让更新能覆盖安装

## 构建

推送到 main 即自动构建，产物在 Actions 的 `nowbar-bridge-debug` artifact 里。
