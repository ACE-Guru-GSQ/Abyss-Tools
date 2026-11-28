package com.abyss.tools

import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.abyss.tools.core.common.Capability
import com.abyss.tools.core.common.diagnostics.DiagnosticsLog
import com.abyss.tools.core.shell.ShizukuMonitor
import com.abyss.tools.core.shell.ShizukuPermissionGuide
import com.abyss.tools.core.shell.ShizukuPermissionOutcome
import com.abyss.tools.core.designsystem.theme.AbyssTheme
import com.abyss.tools.feature.onboarding.OnboardingScreen
import com.abyss.tools.privilege.CapabilityGuideIntents
import com.abyss.tools.ui.AbyssRoot
import com.abyss.tools.ui.rememberPrivilegeSnapshot
import com.abyss.tools.ui.rememberShizukuStatus

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // N-PRV-001 FR-001：防截屏开关 —— 首帧即生效（设置仓储在
        // Application.onCreate 已就绪，ServiceRegistry.ready 先于 Activity）。
        if (ServiceRegistry.ready && ServiceRegistry.settings.secureScreen) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        setContent {
            // v0.8.0：动态取色（Material You）—— 读取设置仓储的 Compose 状态，
            // 开关切换即时重换整套色板；老系统 / 关闭档回落深渊默认色板。
            val registry = ServiceRegistry

            // FR-001 后半：开关变更即时生效（隐私守卫页 / 设置页切换 →
            // 窗口 flag 同步重算；幂等 add/clear，重组频次无关紧要）。
            val secureScreen = registry.settings.secureScreen
            SideEffect {
                if (secureScreen) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            AbyssTheme(dynamicColor = registry.settings.dynamicColor) {
                val shizukuStatus by rememberShizukuStatus(ShizukuMonitor)
                // ARC-011（v0.10.2）：权限能力快照 —— 仪表盘档位徽章 / 功能页门禁 /
                // 引导页档位中心 / 伪装模式卡共用的单一事实源。
                val privilegeSnapshot by rememberPrivilegeSnapshot(registry.privilegeRepository)

                val openShizuku: () -> Unit = {
                    runCatching {
                        startActivity(ShizukuMonitor.shizukuEntryIntent(this))
                    }
                }
                // NB-SH-001：授权结果必须可见 + 可自愈。旧实现仅一行
                // `{ ShizukuMonitor.requestPermission() }`，任何失败都被吞成一次
                // 无响应的点击 —— 仪表盘能力片 / 门禁页 / 引导页全部共用这里。
                val requestShizukuPermission: () -> Unit = {
                    val outcome = ShizukuMonitor.requestPermission()
                    val reason = ShizukuMonitor.lastFailure
                    Toast.makeText(
                        this,
                        ShizukuPermissionGuide.message(outcome) +
                            (reason?.let { "\n$it" } ?: ""),
                        Toast.LENGTH_LONG,
                    ).show()
                    if (!ShizukuPermissionGuide.isDelivered(outcome)) {
                        DiagnosticsLog.warn(
                            DiagnosticsLog.Kind.SHIZUKU,
                            "shizuku-permission",
                            "${outcome.name} ${reason ?: ""}",
                        )
                    }
                    // 不会再弹窗的场景直接把用户送到能修的地方，而不是干等。
                    if (ShizukuPermissionGuide.openManager(outcome) ||
                        ShizukuPermissionGuide.openDownloadPage(outcome)
                    ) {
                        openShizuku()
                    }
                    if (outcome == ShizukuPermissionOutcome.ALREADY_GRANTED) {
                        ShizukuMonitor.refresh()
                    }
                }
                // 「去授权」统一落点：能力 → 系统设置页 / 授权请求（FEAT-038 FR-007）
                val openCapability: (Capability) -> Unit = { capability ->
                    CapabilityGuideIntents.open(
                        context = this,
                        capability = capability,
                        shizukuStatus = shizukuStatus,
                        onRequestShizukuPermission = requestShizukuPermission,
                        onOpenShizuku = openShizuku,
                    )
                }

                // 首启新手引导（权限一站式申请）：完成前不进主界面；
                // 设置页「重新运行新手引导」可随时重开。
                var onboardingDone by remember { mutableStateOf(registry.settings.onboardingCompleted) }

                if (!onboardingDone) {
                    OnboardingScreen(
                        shizukuStatus = shizukuStatus,
                        onRequestShizukuPermission = requestShizukuPermission,
                        onOpenShizukuApp = openShizuku,
                        privilegeSnapshot = privilegeSnapshot,
                        onOpenCapability = openCapability,
                        onDone = {
                            registry.settings.onboardingCompleted = true
                            onboardingDone = true
                        },
                    )
                } else {
                    AbyssRoot(
                        shizukuStatus = shizukuStatus,
                        onRequestShizukuPermission = requestShizukuPermission,
                        onOpenShizuku = openShizuku,
                        onReopenOnboarding = { onboardingDone = false },
                        privilegeSnapshot = privilegeSnapshot,
                        onOpenCapability = openCapability,
                        // v0.9.6：移除跨会话 RenderSafeMode 断路器；玻璃能力改为
                        // 单次会话内的 API 能力降级（runCatching + SDK 守卫），
                        // 不再持久化崩溃计数、不再依赖跨进程文件状态机。
                        glassEnabled = true,
                        lensEnabled = true,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // ARC-011 FR-008：从系统设置返回（安装未知应用 / 悬浮窗 / Dhizuku 授权 /
        // 无障碍 / 设备管理员）后重读真值 —— 这几项没有通用广播可用。
        if (ServiceRegistry.ready) ServiceRegistry.privilegeRepository.refresh()
    }
}
