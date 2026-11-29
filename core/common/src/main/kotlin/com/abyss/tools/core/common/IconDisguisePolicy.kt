package com.abyss.tools.core.common

/**
 * N-ICON-001 图标伪装策略（medium 模式 · 纯 JVM 可单测）。
 *
 * 场景化自动切换：无障碍服务感知到前台包名 ∈ [triggerPackages] 时，
 * 桌面图标切换到 [targetIcon]（如隐眼）；离开触发集后恢复用户偏好档。
 * 判定全部纯函数（[effectiveIcon]），Android 侧只做事件接线。
 *
 * 纪律：触发包名只作字符串集合比较，不读窗口内容、不读屏 ——
 * 与 `AbyssAccessibilityService` 的「只提供原语」声明一致。
 */
data class IconDisguisePolicy(
    val enabled: Boolean = false,
    /** 前台进入这些包 → 切换目标图标。 */
    val triggerPackages: Set<String> = emptySet(),
    /** 触发时切换到的图标档。 */
    val targetIcon: LauncherIcon = LauncherIcon.BLUE,
) {

    companion object {

        /**
         * 解析持久化形态（packages 逗号分隔）：去空白、去空项、去重、
         * 非法字符拒绝（包名仅允许 [A-Za-z0-9._]）；fail-closed ——
         * 输入为 null / 空串 → 空集（策略等于关闭）。
         */
        fun parsePackages(raw: String?): Set<String> {
            if (raw.isNullOrBlank()) return emptySet()
            return raw.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() && PACKAGE_RE.matches(it) }
                .toSet()
        }
    }

    /** 持久化形态（顺序稳定，round-trip 一致）。 */
    fun packagesStorageValue(): String = triggerPackages.sorted().joinToString(",")

    /**
     * 纯函数判定：触发态用 [targetIcon]，非触发态用用户偏好 [preferred]。
     * 未启用 / 无触发集 → 恒 preferred（策略空转）。
     */
    fun effectiveIcon(foreground: String?, preferred: LauncherIcon): LauncherIcon =
        if (enabled && foreground != null && foreground in triggerPackages) targetIcon else preferred
}

private val PACKAGE_RE = Regex("^[A-Za-z][A-Za-z0-9._]*$")
