// 根构建脚本：Android Gradle 插件（内置 Kotlin 编译）+ Compose 编译器插件
plugins {
    id("com.android.application") version "9.2.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}
