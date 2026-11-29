package com.abyss.tools

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.abyss.tools.core.common.LauncherIcon
import com.abyss.tools.core.common.LauncherIconGateway

/**
 * [LauncherIconGateway] PackageManager 实现（FEAT-036）。
 *
 * 图标档位 = activity-alias（.LauncherGirl/.LauncherBoy/.LauncherCyan/
 * .LauncherRed/.LauncherBlue）互斥启停：目标 ENABLED、其余 DISABLED、
 * DONT_KILL_APP（桌面即时刷新，进程是否重启由 ROM 决定 —— UI 侧做预期
 * 管理）。MainActivity 组件恒 enabled，永不禁用 Activity 本体（否则桌面点
 * 图标无响应）。
 *
 * current() 读组件态推导：恰一个 ENABLED 即命中；全部 DEFAULT 状态 /
 * 多个 ENABLED / 读态失败 → fail-closed 回退 [LauncherIcon.DEFAULT]（不猜）。
 */
class PackageLauncherIconGateway(context: Context) : LauncherIconGateway {

    private val appContext = context.applicationContext
    private val packageManager: PackageManager = appContext.packageManager

    private fun componentOf(icon: LauncherIcon): ComponentName =
        ComponentName(appContext, "${appContext.packageName}.${icon.aliasComponent}")

    override fun current(): LauncherIcon = runCatching {
        LauncherIcon.entries.filter { icon ->
            val state = packageManager.getComponentEnabledSetting(componentOf(icon))
            state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }.singleOrNull()
    }.getOrNull() ?: LauncherIcon.DEFAULT

    override fun apply(icon: LauncherIcon): Result<Unit> = runCatching {
        LauncherIcon.entries.forEach { candidate ->
            val target = if (candidate == icon) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            packageManager.setComponentEnabledSetting(
                componentOf(candidate),
                target,
                PackageManager.DONT_KILL_APP,
            )
        }
    }.recoverCatching { e ->
        // 失败回执给人话（UI Snackbar 直显），不抛堆栈。
        throw IllegalStateException("图标切换失败：${e.message ?: "系统拒绝组件状态变更"}")
    }

    override fun reconcile(preferred: LauncherIcon): Boolean = runCatching {
        val enabledCount = LauncherIcon.entries.count { icon ->
            packageManager.getComponentEnabledSetting(componentOf(icon)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        // 恰一枚 = 现状自洽，绝不多动（用户可能正因为多枚才触发本次自愈）
        if (enabledCount == 1) false else apply(preferred).isSuccess
    }.getOrDefault(false)

    override fun hide(): Result<Unit> = runCatching {
        // N-ICON-001 隐匿：全部别名 DISABLED —— 桌面图标消失；MainActivity
        // 本体与 RestoreAliasActivity（深链恢复入口）恒 enabled 不动。
        LauncherIcon.entries.forEach { icon ->
            packageManager.setComponentEnabledSetting(
                componentOf(icon),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }.recoverCatching { e ->
        throw IllegalStateException("隐匿失败：${e.message ?: "系统拒绝组件状态变更"}")
    }

    override fun currentHidden(): Boolean = runCatching {
        // 隐匿真值：零枚别名 enabled（恰一枚 = 正常态；多枚 = 自愈域）。
        LauncherIcon.entries.none { icon ->
            packageManager.getComponentEnabledSetting(componentOf(icon)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
    }.getOrDefault(false)

    override fun restore(): Result<Unit> =
        // 隐匿反操作：恢复默认档（girl）；错误经 apply 的人话通道透传（FR-004）。
        apply(LauncherIcon.DEFAULT)
}
