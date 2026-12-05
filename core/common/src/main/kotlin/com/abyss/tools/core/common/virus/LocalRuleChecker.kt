package com.abyss.tools.core.common.virus

/**
 * 本地启发式特征规则（N-VIR-002，priority=20）。
 *
 * 纯 JVM：基于包名模式/签名指纹/大小等静态信号给出 SUSPICIOUS 判定。
 * 这里不做任何 APK 解析，所有输入都由调用方在 ScanSubject 中准备好。
 *
 * 规则集通过 [addRule] 动态注册（支持后续规则热更新），内置一组常见高风险特征。
 */
class LocalRuleChecker : VerdictChecker {
    override val priority: Int = PRIORITY
    override val name: String = "local-rules"

    /** 一条本地规则：id + 人话语义 + 严重度 + 判定函数。 */
    data class Rule(
        val id: String,
        val label: String,
        val severity: Verdict,
        val match: (ScanSubject) -> Boolean,
    )

    private val rules = java.util.concurrent.CopyOnWriteArrayList<Rule>()

    init {
        // 内置基础规则：检测空包名 + 过大 APK + 空签名（对应"未知来源未签名包"启发式）
        addRule(Rule(
            id = "pkg-empty",
            label = "包名为空或非标准 APK 结构，可能为伪装安装包",
            severity = Verdict.SUSPICIOUS,
        ) { it.packageName.isBlank() && it.apkPath.endsWith(".apk", ignoreCase = true) })

        addRule(Rule(
            id = "apk-unsigned",
            label = "APK 无有效签名（可能为篡改重打包）",
            severity = Verdict.SUSPICIOUS,
        ) { it.signerSha256.isBlank() && it.apkPath.endsWith(".apk", ignoreCase = true) })

        addRule(Rule(
            id = "apk-over-200mb-unnamed",
            label = "200MB 以上无包名 APK，异常特征组合",
            severity = Verdict.SUSPICIOUS,
        ) { it.fileSizeBytes > 200L * 1024 * 1024 && it.packageName.isBlank() })

        // 权限组合启发式（v0.11.22）：锁机类恶意软件最典型的三件套 ——
        // 无障碍（模拟点击 / 读屏）+ 悬浮窗（盖住系统 UI）+ 设备管理器
        // （锁屏 / 改密码）。三者同时出现时按 MALICIOUS 处理，命中即短路。
        addRule(Rule(
            id = "perm-lockscreen-combo",
            label = "同时申请无障碍、悬浮窗与设备管理器（锁机典型组合）",
            severity = Verdict.MALICIOUS,
        ) { subject ->
            val p = subject.requestedPermissions
            PERM_ACCESSIBILITY in p && PERM_OVERLAY in p && PERM_DEVICE_ADMIN in p
        })

        // 悬浮窗 + 静默安装：可覆盖安装更多应用，配合无障碍可绕过确认。
        addRule(Rule(
            id = "perm-overlay-install",
            label = "悬浮窗叠加静默安装（可覆盖安装更多应用）",
            severity = Verdict.SUSPICIOUS,
        ) { subject ->
            val p = subject.requestedPermissions
            PERM_OVERLAY in p && PERM_INSTALL_PACKAGES in p
        })
    }

    fun addRule(rule: Rule) {
        rules.add(rule)
    }

    fun clearRules() = rules.clear()

    fun ruleCount(): Int = rules.size

    override fun check(subject: ScanSubject): List<VerdictReason> {
        val hits = mutableListOf<VerdictReason>()
        for (rule in rules) {
            val matched = runCatching { rule.match(subject) }.getOrDefault(false)
            if (matched) {
                hits += VerdictReason(
                    source = "local-rule:${rule.id}",
                    severity = rule.severity,
                    message = rule.label,
                    detail = "rule=${rule.id}",
                )
                // MALICIOUS 级本地规则命中即短路
                if (rule.severity == Verdict.MALICIOUS) break
            }
        }
        return hits
    }

    companion object {
        const val PRIORITY = 20

        // Android 清单权限的全限定名（与 GuardRisk 的画像常量同源）。
        private const val PERM_ACCESSIBILITY = "android.permission.BIND_ACCESSIBILITY_SERVICE"
        private const val PERM_OVERLAY = "android.permission.SYSTEM_ALERT_WINDOW"
        private const val PERM_DEVICE_ADMIN = "android.permission.BIND_DEVICE_ADMIN"
        private const val PERM_INSTALL_PACKAGES = "android.permission.REQUEST_INSTALL_PACKAGES"
    }
}
