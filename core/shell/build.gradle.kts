import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.abyss.tools.core.shell"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Shizuku：api = 客户端接口（binder / newProcess / 授权）；provider = 宿主侧
    // ShizukuProvider 实现类。注意 13.1.5 的 AAR 清单只带 V3_SUPPORT
    // meta-data 与 API_V23 权限，**不含** provider 声明 —— 必须由 :app 的
    // AndroidManifest.xml 显式注册（见其中 v0.7.0 P0 注释）；漏了就永远收不到
    // binder。Merged Manifest 里应只有一条 ${applicationId}.shizuku。
    api(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    // v0.11.0：ConcurrentShellGateway 并发闸门语义需要协程测试（runTest / async）。
    testImplementation(libs.kotlinx.coroutines.test)
}
