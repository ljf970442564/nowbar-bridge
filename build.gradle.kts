plugins {
    // AGP 9 内置 Kotlin 支持，不能再单独应用 org.jetbrains.kotlin.android（会冲突）
    id("com.android.application") version "9.5.3" apply false
    // Kotlin 2.0 起，启用 Compose 必须显式应用 Compose Compiler 插件
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20" apply false
}
