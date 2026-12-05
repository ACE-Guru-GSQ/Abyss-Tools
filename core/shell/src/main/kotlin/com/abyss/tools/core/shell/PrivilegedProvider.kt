package com.abyss.tools.core.shell

/**
 * 特权 Provider 抽象（SHL-006，v0.11.14）—— 纯 Kotlin，零 Android 依赖。
 *
 * 背景（克隆研究 2026-12-05）：Shizuku 之外存在多个兼容实现（Stellar /
 * Shevery / AxManager / Sui…），客户端 binder 机制对服务端由谁实现透明。
 * 但各变体的**能力面**并不相同：
 *  - Stellar（roro.stellar.manager，MPL-2.0）：多权限模型（stellar /
 *    follow_stellar_startup）、开机伴随启动、双进程互守 —— follow-startup
 *    是「重启后自动重放 L1 阈值」的唯一可行挂点；
 *  - AxManager（frb.axeron.manager，Apache-2.0）：按签名证书 + per-uid
 *    授权、AX-Stealth（未授权即不响应）、插件 WebUI；
 *  - Shevery / Shizuku+ / Sui：既有注册表已覆盖。
 *
 * 设计裁决（延续 SHL-004 v0.2 纪律）：
 *  - **探测失败保守标不可用，不猜测**（SHL-004 FR-001）；
 *  - **不做「活跃 Provider」硬判定**：官方 API 没有「当前活跃服务端」查询，
 *    binder 已送达时任何已装变体都可能是服务端 —— [ProviderState] 全部
 *    字段只作展示 hint，能力放行仍走 `PrivilegeSnapshot.allows(required)`
 *    的能力集合公式（ARC-011），Provider 差异只影响「能不能拿到能力」；
 *  - 纯 JVM 可测：探测输入全部显式传入（binder 存活 / 已授权 / 包管理
 *    可见集合），不直连 PackageManager —— Android 侧装配在
 *    `AndroidProviderDetector`（app 模块），与 PrivilegeProbe 同构的
 *    手动 DI 纪律。
 */
enum class ProviderId(val displayName: String) {
    SHIZUKU("Shizuku"),
    STELLAR("Stellar"),
    SHEVERY("Shevery"),
    AXMANAGER("AxManager"),
    SHIZUKU_PLUS("Shizuku+"),
    SUI("Sui"),
}

/**
 * Provider 能力维度（彼此正交；与 [Capability] 分层 —— 本层描述
 * 「服务端形态能力」，上层描述「本 App 已拿到什么」）。
 */
enum class ProviderCapability {
    /** 远端 binder 调用（全部 Shizuku 兼容形态的基线）。 */
    REMOTE_BINDER,

    /** user service（服务端进程内自定义 Binder 服务）。 */
    USER_SERVICE,

    /** newProcess（远端进程执行 —— 通道即 ShellGateway）。 */
    NEW_PROCESS,

    /** 服务伴随启动（Stellar follow_stellar_startup 独有）。 */
    FOLLOW_STARTUP,

    /**
     * 服务端开机自启能力（Stellar 双进程互守 / AxManager watchdog）——
     * 只描述「该服务端形态支持」，不保证用户已开启对应选项。
     */
    PERSISTENT_CONFIG,
}

/** 探测态（fail-closed：探测异常 → NOT_INSTALLED/DEGRADED，绝不猜）。 */
enum class ProviderStatus(val label: String) {
    AVAILABLE("可用"),
    NEED_AUTH("待授权"),
    NOT_INSTALLED("未安装"),
    /** 已安装但当前形态降级（如 binder 断开、AX-Stealth 未放行）。 */
    DEGRADED("已安装 · 当前不可用"),
}

/** Provider 探测结果（全部字段仅展示 hint，不参与放行判定）。 */
data class ProviderState(
    val id: ProviderId,
    val status: ProviderStatus,
    /** binder / 包管理可见到的 uid 线索（0=root / 2000=shell；null=不可知）。 */
    val uid: Int? = null,
    /** 该 Provider 形态上支持的能力面（静态注册表值，非运行时探测）。 */
    val caps: Set<ProviderCapability> = emptySet(),
    /** 人话备注（仅展示，措辞允许「疑似 / 未确认」）。 */
    val note: String = "",
)

/**
 * 各 Provider 的**静态能力面**注册表（克隆研究核实，非运行时探测）。
 *
 * 为什么静态：运行时探测这些项需要逐服务端发探针（AX-Stealth 语义下
 * 未授权连响应都没有），成本与风险不成比例；注册表值随变体版本演进
 * 需人工复核 —— 注释里写清依据，改值须带来源。
 */
object ProviderRegistry {

    private val BASELINE_CAPS = setOf(
        ProviderCapability.REMOTE_BINDER,
        ProviderCapability.USER_SERVICE,
        ProviderCapability.NEW_PROCESS,
    )

    /** 能力面映射；新增变体必须给出来源注释（README / 集成指南）。 */
    val caps: Map<ProviderId, Set<ProviderCapability>> = mapOf(
        // Shizuku 官方：无 follow-startup —— binder / user service / newProcess
        // 三件套为 Shizuku 兼容基线（dev.rikka.shizuku:api 13.1.5 README）。
        ProviderId.SHIZUKU to BASELINE_CAPS,
        // Stellar INTEGRATION_GUIDE.md「权限说明」节：stellar +
        // follow_stellar_startup；README「双进程互守 / 跟随启动」。
        ProviderId.STELLAR to BASELINE_CAPS + ProviderCapability.FOLLOW_STARTUP + ProviderCapability.PERSISTENT_CONFIG,
        // Shevery README：Device Owner / Dhizuku / 生物锁 —— binder 三件套为
        // Shizuku 兼容基线；follow-startup 未在 README 声明，不虚标。
        ProviderId.SHEVERY to BASELINE_CAPS,
        // AxManager README（v3.0 Security）：axsh / 插件 WebUI / Shizuku 兼容
        // 层；README 未声明 follow-startup，不虚标。
        ProviderId.AXMANAGER to BASELINE_CAPS,
        // Shizuku+（OneUI 适配 fork）：README 无 follow-startup 声明。
        ProviderId.SHIZUKU_PLUS to BASELINE_CAPS,
        // Sui：Root 集成形态（Magisk），自动接线、无需手动激活。
        ProviderId.SUI to BASELINE_CAPS,
    )

    fun supports(id: ProviderId, cap: ProviderCapability): Boolean =
        caps[id]?.contains(cap) == true
}

/** [ProviderState] 的纯 JVM 探测内核（输入显式，输出保守）。 */
object ProviderDetector {

    /**
     * 对单个变体做探测裁决。
     *
     * @param variant 变体注册表项（包名 / displayName / providerId）。
     * @param installedPackage 变体管理器包名是否已安装（包管理可见）。
     * @param binderAlive binder 是否存活（Shizuku 客户端通道是否送达）。
     * @param authorized 本应用是否已获得该通道授权。
     * @param uid binder 通道读到的服务端 uid（null = 不可知）。
     */
    fun probe(
        variant: ShizukuVariant,
        installedPackage: Boolean,
        binderAlive: Boolean,
        authorized: Boolean,
        uid: Int?,
    ): ProviderState {
        val id = variant.providerId
        val caps = ProviderRegistry.caps[id] ?: emptySet()
        // 安装态与授权态正交；binder 在但包不可见（stub 共用包名形态：
        // Shevery / Shizuku-Next 的服务端以 moe.shizuku.privileged.api 出现）
        // → 仍按 binder 通道裁决，包管理可见性只是展示线索。
        return when {
            binderAlive && authorized -> ProviderState(
                id = id,
                status = ProviderStatus.AVAILABLE,
                uid = uid,
                caps = caps,
                note = if (installedPackage) {
                    "疑似活跃通道（官方 API 无「活跃变体」查询）"
                } else {
                    "binder 通道在（stub 共用包名形态，已装管理器不可见）"
                },
            )

            binderAlive && !authorized -> ProviderState(
                id = id,
                status = ProviderStatus.NEED_AUTH,
                uid = uid,
                caps = caps,
                note = "通道在、本应用未获授权",
            )

            installedPackage && !binderAlive -> ProviderState(
                id = id,
                status = ProviderStatus.DEGRADED,
                uid = null,
                caps = caps,
                note = "已安装但服务未运行（重启后需重新激活）",
            )

            installedPackage -> ProviderState(
                id = id,
                status = ProviderStatus.NEED_AUTH,
                uid = uid,
                caps = caps,
                note = "已安装，授权态未知",
            )

            else -> ProviderState(
                id = id,
                status = ProviderStatus.NOT_INSTALLED,
                uid = null,
                caps = caps,
                note = "未检测到（未安装或包不可见）",
            )
        }
    }

    /**
     * 推荐优先序（研究报告 §六「落地要点」）：
     * 已授权且 binder 存活优先 → Stellar（有 follow-startup 时优先做重放）
     * → Shevery → AxManager → Shizuku 官方兜底 → Sui（仅 root）。
     *
     * 只影响展示排序与引导文案，不影响放行公式。
     */
    fun ordering(states: List<ProviderState>): List<ProviderState> =
        states.sortedWith(
            compareByDescending<ProviderState> { it.status == ProviderStatus.AVAILABLE }
                .thenByDescending { it.id == ProviderId.STELLAR }
                .thenByDescending { it.id == ProviderId.SHEVERY }
                .thenByDescending { it.id == ProviderId.AXMANAGER }
                .thenByDescending { it.id == ProviderId.SHIZUKU },
        )

    /** follow-startup 能力可用的 Provider（Stellar 重放引导用）。 */
    fun followStartupCapable(states: List<ProviderState>): List<ProviderState> =
        states.filter {
            it.status == ProviderStatus.AVAILABLE &&
                ProviderRegistry.supports(it.id, ProviderCapability.FOLLOW_STARTUP)
        }
}
