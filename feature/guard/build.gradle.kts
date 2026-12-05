import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// 深渊护盾模块（病毒拦截 / 锁机自救）：与 feature:disguise / feature:island
// 模板同构，差异说明：
//  1) 依赖 core:shell —— 处置动作（force-stop / uninstall / clear）走
//     Shizuku adb shell 通道；
//  2) 依赖 core:designsystem —— 复用 SectionHeader / StatusChip / AbyssIcons；
//  3) 有单测：GuardCommands / GuardRisk 为纯 Kotlin 编排，可零 Android 依赖单测。
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.abyss.tools.feature.guard"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:shell"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
