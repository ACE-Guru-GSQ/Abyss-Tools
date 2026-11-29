package com.abyss.tools.privilege

import com.abyss.tools.ServiceRegistry
import com.abyss.tools.core.common.IconDisguisePolicy
import com.abyss.tools.core.common.LauncherIcon

/**
 * N-ICON-001 场景化自动切换引擎（medium 模式执行体）。
 *
 * 消费方：[AbyssAccessibilityService.onAccessibilityEvent]（前台包名事件，
 * 主线程回调）。判定纯函数在 [IconDisguisePolicy.effectiveIcon]（core:common
 * 可单测）；本类只做「读策略 → 判定 → 防抖落盘」接线，并守住两条纪律：
 *
 *  1. **防抖**：只在前台包跨越触发集边界时才动 PackageManager（进入触发
 *     集且当前图标 ≠ 目标 → 切；离开触发集且当前图标 = 目标（本引擎切过）
 *     → 恢复偏好）。同一集内事件流不产生任何 binder 调用。
 *  2. **不自作主张**：当前图标既非目标档也非偏好档（用户手切了别的档），
 *     引擎不碰 —— 用户偏好与场景目标之外的状态一律尊重现状。
 *
 * 隐匿状态（全部别名 disabled）下 gateway.current() 回退 [LauncherIcon.DEFAULT]
 * —— 视作「非目标档」，若触发集命中会尝试 apply(target)；该行为可接受
 * （隐匿本就是极端形态，恢复入口以深链为准），入口防御：策略未启用时
 * 引擎整体不动作。
 */
object IconAutoSwitch {

    /** 引擎自己切走的标记（离开触发集时据此恢复，不误碰用户手切状态）。 */
    @Volatile
    private var switchedAway: Boolean = false

    /**
     * 前台包名变更事件（主线程）：返回是否发生了图标切换（诊断用）。
     * 全程 runCatching —— 无障碍回调里绝不允许抛异常拖垮事件流。
     */
    fun onForeground(pkg: String): Boolean = runCatching {
        if (!ServiceRegistry.ready) return@runCatching false
        val policy: IconDisguisePolicy = ServiceRegistry.settings.iconAutoSwitchPolicy()
        if (!policy.enabled || policy.triggerPackages.isEmpty()) {
            switchedAway = false
            return@runCatching false
        }
        val preferred = ServiceRegistry.settings.launcherIcon
        val want = policy.effectiveIcon(pkg, preferred)
        val current = ServiceRegistry.launcherIconGateway.current()
        when {
            // 进入触发集：当前不是目标档 → 切到目标
            want != current && want == policy.targetIcon -> {
                val ok = ServiceRegistry.launcherIconGateway.apply(policy.targetIcon).isSuccess
                if (ok) switchedAway = true
                ok
            }
            // 离开触发集：本引擎切过且当前仍是目标档 → 恢复用户偏好
            want != policy.targetIcon && current == policy.targetIcon && switchedAway -> {
                val ok = ServiceRegistry.launcherIconGateway.apply(preferred).isSuccess
                if (ok) switchedAway = false
                ok
            }
            else -> false
        }
    }.getOrDefault(false)
}
