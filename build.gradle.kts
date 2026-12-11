plugins {
    // AGP 9 内置 Kotlin 支持，不能再单独应用 org.jetbrains.kotlin.android（会冲突）
    id("com.android.application") version "9.5.3" apply false
}
