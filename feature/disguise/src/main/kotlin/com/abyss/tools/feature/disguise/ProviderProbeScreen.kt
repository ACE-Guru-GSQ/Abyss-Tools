package com.abyss.tools.feature.disguise

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.designsystem.component.SectionHeader
import com.abyss.tools.core.shell.ProviderCapability
import com.abyss.tools.core.shell.ProviderDetector
import com.abyss.tools.core.shell.ProviderId
import com.abyss.tools.core.shell.ProviderRegistry
import com.abyss.tools.core.shell.ProviderState
import com.abyss.tools.core.shell.ShizukuStatus
import com.abyss.tools.core.shell.ShizukuVariant
import com.abyss.tools.core.shell.ShizukuVariants

/**
 * Provider 能力探测页（SHL-008，v0.11.14）—— 只读诊断工具。
 *
 * 一页诚实扇出「Shizuku 兼容生态」的全部事实：
 *  - 每个变体：安装态 × binder 态 × 授权态的探测裁决（fail-closed）；
 *  - 静态能力面（binder / user service / newProcess / follow-startup /
 *    persistent —— 注册表值，随版本演进人工复核）；
 *  - Stellar follow-startup 挂点提示（P2 重放引导）。
 *
 * 零授权即可打开（只读探测）；能力放行公式不变（ARC-011）。
 */
@Composable
fun ProviderProbeScreen(
    shizukuStatus: ShizukuStatus,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var states by remember { mutableStateOf<List<ProviderState>>(emptyList()) }

    // 探测快照（shizukuStatus 变化即重算 —— 授权 / 断连事件驱动）。
    LaunchedEffect(shizukuStatus) {
        val running = shizukuStatus as? ShizukuStatus.Running
        val installed = runCatching { ShizukuVariants.installed(context) }.getOrDefault(emptyList())
        states = ProviderDetector.ordering(
            ShizukuVariant.entries.map { variant ->
                ProviderDetector.probe(
                    variant = variant,
                    installedPackage = variant in installed,
                    binderAlive = running != null,
                    authorized = running?.authorized == true,
                    uid = running?.serverUid,
                )
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        SpoofHeader(title = "Provider 探测", badge = "只读诊断 · 零授权", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "官方 API 没有「当前活跃服务端」查询 —— 以下全部为展示性事实（hint），能力放行仍走能力集合公式。", // keep-text: 免责声明（探测事实口径）
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                val followCapable = ProviderDetector.followStartupCapable(states)
                SectionHeader(title = "通道与变体")
                KeyValueCard(
                    title = "Shizuku 通道",
                    rows = buildList {
                        add(
                            "binder 状态" to when (shizukuStatus) {
                                ShizukuStatus.NotRunning -> "未运行"
                                is ShizukuStatus.Running -> if (shizukuStatus.authorized) "已送达 · 已授权" else "已送达 · 未授权"
                            },
                        )
                        (shizukuStatus as? ShizukuStatus.Running)?.let { r ->
                            add("服务端 uid" to (r.serverUid?.toString() ?: "不可知"))
                            add("版本线" to (r.version?.toString() ?: "不可知"))
                        }
                        add(
                            "Stellar 挂点" to when {
                                followCapable.isNotEmpty() -> "follow-startup 可用（重放引导见信号伪装页）"
                                else -> "未检测到可用的 follow-startup Provider"
                            },
                        )
                    },
                )
            }
            items(states.size) { index ->
                val state = states[index]
                ProviderStateCard(state)
            }
        }
    }
}

/** 单个 Provider 的状态卡：探测裁决 + 能力面 + 人话备注。 */
@Composable
private fun ProviderStateCard(state: ProviderState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
    ) {
        KeyValueCard(
            title = state.id.displayName,
            rows = buildList {
                add("探测裁决" to state.status.label)
                add("uid 线索" to (state.uid?.toString() ?: "不可知"))
                add("能力面" to capabilitySummary(state.id))
                add("备注" to state.note)
            },
        )
    }
}

/** 能力面的人话摘要（注册表静态值 → 五项是否标记）。 */
private fun capabilitySummary(id: ProviderId): String = buildString {
    append(if (ProviderRegistry.supports(id, ProviderCapability.REMOTE_BINDER)) "binder" else "-")
    append(" · ")
    append(if (ProviderRegistry.supports(id, ProviderCapability.USER_SERVICE)) "userService" else "-")
    append(" · ")
    append(if (ProviderRegistry.supports(id, ProviderCapability.NEW_PROCESS)) "newProcess" else "-")
    append(" · ")
    append(if (ProviderRegistry.supports(id, ProviderCapability.FOLLOW_STARTUP)) "followStartup" else "-")
    append(" · ")
    append(if (ProviderRegistry.supports(id, ProviderCapability.PERSISTENT_CONFIG)) "persistent" else "-")
}
