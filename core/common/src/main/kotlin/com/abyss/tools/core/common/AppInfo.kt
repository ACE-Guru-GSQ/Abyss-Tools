package com.abyss.tools.core.common

/**
 * App 版本单一事实源（v0.6.0 起全仓唯一持有处）：app/build.gradle.kts
 * 经正则从本文件推导 versionName/versionCode，发布流水线（release.yml）
 * 与 tools/validate_manifests.py 同源校验 —— 升版只改这里 + 打 tag。
 */
object AppInfo {
    const val VERSION_NAME: String = "0.11.27"
    const val VERSION_CODE: Int = 101
    const val CHANNEL: String = "stable"
    const val BUILD_TYPE: String = "release"
    // SDK 档位与 app/build.gradle.kts 的 minSdk/targetSdk 同值（CORE-002 FR-005
    // 门禁校验）：曾出现 MIN_SDK=28 而 gradle minSdk=26 的漂移。改档位须整组联动。
    const val MIN_SDK: Int = 26
    const val TARGET_SDK: Int = 28

    val version: SemVer
        get() = requireNotNull(SemVer.parse(VERSION_NAME)) {
            "AppInfo.VERSION_NAME 必须是合法 SemVer：$VERSION_NAME"
        }
}
