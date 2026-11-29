package com.abyss.tools

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import com.abyss.tools.core.common.LauncherIcon
import com.abyss.tools.core.common.diagnostics.DiagnosticsLog

/**
 * N-ICON-001 隐匿模式的恢复入口（FR-004 一键恢复默认 alias）。
 *
 * 为什么是一个「无图标」的普通 Activity 而不是别名：桌面图标隐匿后，
 * 全部 LAUNCHER 别名都 DISABLED，唯一可达入口必须是不依赖 alias 的
 * 深链 —— `abyss://restore`（自定义 scheme，intent-filter 见 Manifest，
 * exported + BROWSABLE：从浏览器 / 笔记链接可拉起）。
 *
 * 行为：恢复默认图标（girl）→ 写回偏好 → Toast 回执 → finish。
 * 失败透传系统错误（Toast 人话），绝不静默（FR-004 / fail-closed）。
 */
class RestoreAliasActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // restore() 返回 Result 不抛（人话在 Result 里）；网关未就绪的极端
        // 场景（Application 初始化竞态）给人话兜底 —— 深链是唯一恢复入口，绝不吞。
        val outcome: Result<Unit> = if (ServiceRegistry.ready) {
            ServiceRegistry.launcherIconGateway.restore()
        } else {
            Result.failure(IllegalStateException("图标网关不可用（应用初始化未完成）"))
        }
        val message = outcome.fold(
            onSuccess = { "桌面图标已恢复（默认档·少女），稍后刷新" },
            onFailure = { it.message ?: "恢复失败：系统拒绝组件状态变更" },
        )
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        // 诊断留痕（本地环形日志，零外传）：谁动了图标，可追溯。
        runCatching {
            DiagnosticsLog.info(
                DiagnosticsLog.Kind.GENERAL,
                "restore-alias",
                if (outcome.isSuccess) "hidden -> ${LauncherIcon.DEFAULT.storageValue}" else "hidden restore FAILED",
            )
        }
        finish()
    }
}
