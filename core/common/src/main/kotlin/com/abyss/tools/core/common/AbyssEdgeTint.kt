package com.abyss.tools.core.common

/**
 * 边缘光色温档位（液态玻璃精调，v0.11.22）。
 *
 * 纯 JVM 枚举：偏好只存字符串（[storageValue]），不存 ordinal / 类名，
 * 与 [AbyssIndicatorStyle] 同一纪律；坏值 fail-closed 回退 [DEFAULT]。
 */
enum class AbyssEdgeTint(val storageValue: String) {
    /** 冷白：iOS 液态玻璃默认的冷调高光。 */
    COLD("cold"),

    /** 暖金：偏暖的阳光高光，适合 OLED 暖色壁纸。 */
    WARM("warm"),

    /** 极光：偏青蓝的冷调高光，深色模式下更醒目。 */
    AURORA("aurora"),

    ;

    companion object {
        val DEFAULT = COLD

        fun from(raw: String?): AbyssEdgeTint = when (raw) {
            COLD.storageValue -> COLD
            WARM.storageValue -> WARM
            AURORA.storageValue -> AURORA
            else -> DEFAULT
        }
    }
}
