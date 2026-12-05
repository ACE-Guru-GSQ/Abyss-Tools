package com.abyss.tools.core.common

/**
 * 工具目录（导航页的数据底座）。
 *
 * 承载形态三分法（v0.8.0 大内置化重构定型）：
 *  - [ToolStatus.READY]      壳内已可用（词汇位保留；插件中心入口已于 v0.9.13
 *                            升级为底部导航「插件」独立 tab，见 FEAT-034）
 *  - [ToolStatus.BUILT_IN]   主壳内置功能 —— v0.8.0 起承载形态大迁移：除
 *                            应用构建器外的全部原重型插件（终端 / 脚本 /
 *                            沙箱 / 媒体 / 网络 / 备份）全部内置化落地真实
 *                            功能页（Shizuku Shell 终端 / 脚本实验室 /
 *                            多用户隔离空间 / MediaMuxer 媒体实验室 /
 *                            netstats 流量审计 / 备份迁移），外加 v0.8.0
 *                            新增的系统控制中心（授权总管 AppOps + pm
 *                            grant/revoke）与组件工坊（黑洞时钟桌面组件）
 *  - [ToolStatus.PLUGIN]     由大插件承载 —— v0.8.0 起只保留「引擎级」重
 *                            型能力：应用构建器（旗舰）+ 病毒拦截（新）+
 *                            虚拟机（新）。曾经的六仓（终端 / Python /
 *                            沙箱 / 媒体 / 网络 / 备份）已归档
 *
 *  FRAMEWORK（框架占位）词汇位已删除：v0.10.16 目录内清零（FEAT-041）
 *  后渲染层死分支随 SHL-009 P0 一并退役 —— 占位语义统一由能力门禁
 *  （CapabilityGuardCard + fix action）表达，不再有「路线图中」状态卡。
 *
 * 分界纪律（v0.8.0 收紧）：**只有「自带完整引擎」的能力才做成插件**——
 * 构建底座（Alpine+PRoot）、病毒特征引擎（ClamAV 级）、整机虚拟机
 * （QEMU 级）；其余一律内置，避免插件中心碎片化。
 *
 * 插件承载形态分界（v0.9.13 起，FEAT-034）：**引擎级插件能力由底部导航
 * 「插件」独立 tab 承载**；工具目录只登记主壳内置 / 插件承载的工具行，
 * 不再为插件中心保留分类与入口行。
 *
 * UI-001（功能文案精简）：ToolCategory.description 与 ToolDef.summary
 * 装饰字段删除 —— 目录数据只保留 id / title / status / pluginId /
 * iconKey；状态语义经 [ToolStatus.label] 供无障碍朗读。
 *
 * FEAT-039（v0.10.2）：每条工具附带 [ToolAccess]（最小能力集合 + 多模式），
 * 仪表盘 / 功能页 / 工具详情页三处消费同一份权限矩阵（required 能力集合与
 * 《Abyss-Tools-权限矩阵.csv》逐条对齐；矩阵 display_tier 列与代码派生档位
 * 的差异属设计裁决 —— ARC-011 定稿「特殊授权（安装未知应用）与 APP_OBSERVE
 * 不升档」，故含特殊授权的工具（app-builder / linux-runtime / virus-guard）
 * 代码侧最低档位派生为 SENIOR 而非矩阵标注的 ABYSS_MAX，以 ARC-011 为准）；
 * 门禁判定唯一公式 `snapshot.allows(tool.access.required)`。
 */
enum class ToolCategory(
    val id: String,
    val title: String,
) {
    SYSTEM("system", "系统工具"),
    TERMINAL("terminal", "终端与脚本"),
    DEV("dev", "开发与构建"),
    SANDBOX("sandbox", "沙箱与多开"),
    DISGUISE("disguise", "伪装与隐私"),
    MEDIA("media", "媒体工具"),
    AUTOMATION("automation", "自动化"),
    DESKTOP("desktop", "桌面美化"),
    NETWORK("network", "网络守护"),
    DATA("data", "数据与备份"),
}

enum class ToolStatus(val label: String) {
    READY("可用"),
    BUILT_IN("内置"),
    PLUGIN("插件承载"),
}

data class ToolDef(
    val id: String,
    val title: String,
    val category: ToolCategory,
    val status: ToolStatus,
    /** 插件承载形态对应的插件 id（status == PLUGIN 时必填）。 */
    val pluginId: String? = null,
    /** designsystem 侧图标键（AbyssIcons.icon(key) 映射）。 */
    val iconKey: String,
    /**
     * 功能级门禁与多模式（FEAT-039）：打开该工具所需的最小能力集合 +
     * 降级 / 增强路径。默认零权限 —— 既有构造零改动。
     */
    val access: ToolAccess = ToolAccess(),
)

object ToolCatalog {

    /** 伪装四件套的稳定 id（AbyssRoot 路由消费，避免散落字符串）。 */
    const val ID_BATTERY_DISGUISE = "battery-disguise"
    const val ID_MODEL_DISGUISE = "model-disguise"
    const val ID_SIGNAL_DISGUISE = "signal-disguise"
    const val ID_LOCATION_DISGUISE = "location-disguise"

    /** 内置功能页的稳定 id。 */
    const val ID_APP_MANAGER = "app-manager"
    const val ID_SHIZUKU_KIT = "shizuku-kit"
    const val ID_QR_CRAFT = "qr-craft"
    const val ID_TASK_BLUEPRINT = "task-blueprint"
    const val ID_AUTOMATION = "automation"
    const val ID_DYNAMIC_ISLAND = "dynamic-island"
    const val ID_LIVE_WALLPAPER = "live-wallpaper"

    /** N-DO-001（v0.10.19）：设备管理器能力面板（官方 DPM 通道，零 Shizuku 依赖）。 */
    const val ID_DEVICE_ADMIN = "device-admin"

    /** N-PRV-001（v0.10.10）：隐私守卫占位转正。 */
    const val ID_PRIVACY_GUARD = "privacy-guard"

    /** N-BAT-001（v0.10.11）：电池与性能占位转正。 */
    const val ID_BATTERY_DOCTOR = "battery-doctor"

    /** v0.8.0 大内置化：原六插件 + 新能力的稳定 id。 */
    const val ID_TERMINAL = "terminal"
    const val ID_SCRIPT_LAB = "script-lab"
    const val ID_SANDBOX_SPACE = "sandbox-space"
    const val ID_DUAL_OPEN = "dual-open"
    const val ID_MEDIA_LAB = "media-lab"
    const val ID_NET_AUDIT = "network-audit"
    const val ID_BACKUP = "backup-master"
    const val ID_SYS_CONTROL = "system-control"
    const val ID_WIDGET_STUDIO = "widget-studio"

    /** 病毒拦截插件（abyss-plugin-virus-guard）的稳定 id。 */
    const val ID_VIRUS_GUARD = "virus-guard"

    /** 深渊护盾（病毒拦截 / 锁机自救：音量键快捷触发 + 应急处置 + 自保护）。 */
    const val ID_ABYSS_GUARD = "abyss-guard"

    /** SHL-008（v0.11.14）：Provider 能力探测页（变体 × 能力面只读诊断）。 */
    const val ID_PROVIDER_PROBE = "provider-probe"

    /**
     * 仪表盘快捷工具单一数据源（FEAT-039 FR-007）：此前 `items(count = 4)`
     * 与 `listOf(...)` 双源，增删项必出 off-by-one；现在 count / key 全部
     * 由本列表推导，缺条目 mapNotNull 诚实跳过。
     */
    val QUICK_TOOL_IDS: List<String> = listOf(
        ID_SYS_CONTROL, ID_TERMINAL, ID_MEDIA_LAB, "app-builder",
    )

    // ── 能力缩写（权限矩阵可读性）──────────────────────────────────
    private val SH = Capability.SHIZUKU_SHELL
    private val ACC = Capability.ACCESSIBILITY
    private val INST = Capability.INSTALL_UNKNOWN
    private val OV = Capability.OVERLAY
    private val OBS = Capability.APP_OBSERVE
    private val DHZ = Capability.DHIZUKU_ACTIVE
    private val DAD = Capability.DEVICE_ADMIN_ACTIVE
    private val NONE: Set<Capability> = emptySet()
    private val DO: Set<Capability> = setOf(DHZ, DAD)

    private fun mode(name: String, required: Set<Capability>, note: String) =
        ToolMode(name = name, required = required, note = note)

    /** 只读 / 预览零权限 + 执行需 Shizuku 的标准双模式。 */
    private fun shizukuDual(readonly: String, exec: String, vararg extra: ToolMode): List<ToolMode> =
        listOf(
            mode(readonly, NONE, "无需授权"),
            mode(exec, setOf(SH), "系统级执行"),
        ) + extra

    val categories: List<ToolCategory> = ToolCategory.entries.toList()

    val tools: List<ToolDef> = listOf(
        // ── 开发与构建（引擎级插件：构建底座）──────────────────────────
        ToolDef(
            id = "app-builder",
            title = "应用构建器",
            category = ToolCategory.DEV,
            status = ToolStatus.PLUGIN,
            pluginId = "abyss-plugin-app-builder",
            iconKey = "construction",
            access = ToolAccess(
                required = setOf(SH, INST),
                modes = listOf(
                    mode("构建态", setOf(SH), "需 Linux 底座插件"),
                    mode("安装态", setOf(INST), "安装构建产物"),
                ),
                guide = ToolGuide.PLUGINS,
            ),
        ),
        ToolDef(
            id = "linux-runtime",
            title = "Linux 运行环境",
            category = ToolCategory.DEV,
            status = ToolStatus.PLUGIN,
            pluginId = "abyss-plugin-linux",
            iconKey = "terminal",
            access = ToolAccess(
                required = setOf(SH, INST),
                modes = listOf(
                    mode("PRoot 域", NONE, "用户态执行，仅本地"),
                    mode("Shizuku 域", setOf(SH), "挂载与网络"),
                ),
                guide = ToolGuide.PLUGINS,
            ),
        ),

        // ── 系统工具 ───────────────────────────────────────────────────
        ToolDef(
            id = ID_APP_MANAGER,
            title = "应用管理器",
            category = ToolCategory.SYSTEM,
            status = ToolStatus.BUILT_IN,
            iconKey = "apps",
            access = ToolAccess(
                required = setOf(SH),
                modes = shizukuDual("只读列表", "冻结 / 隐藏 / 强停", mode("恢复安装", setOf(INST), "装回备份 APK")),
            ),
        ),
        ToolDef(
            id = ID_SYS_CONTROL,
            title = "系统控制中心",
            category = ToolCategory.SYSTEM,
            status = ToolStatus.BUILT_IN,
            iconKey = "tune",
            access = ToolAccess(required = setOf(SH), modes = shizukuDual("只读诊断", "写入 settings / appops"), guide = ToolGuide.SHIZUKU),
        ),
        ToolDef(
            id = ID_SHIZUKU_KIT,
            title = "Shizuku 工具箱",
            category = ToolCategory.SYSTEM,
            status = ToolStatus.BUILT_IN,
            iconKey = "security",
            access = ToolAccess(required = setOf(SH), modes = shizukuDual("说明卡", "执行指令"), guide = ToolGuide.SHIZUKU),
        ),
        ToolDef(
            id = ID_BATTERY_DOCTOR,
            title = "电池与性能",
            category = ToolCategory.SYSTEM,
            status = ToolStatus.BUILT_IN,
            iconKey = "bolt",
            access = ToolAccess(
                required = NONE,
                modes = listOf(
                    mode("实时读数", NONE, "本地 BatteryManager"),
                    mode("耗电排行", setOf(SH), "batterystats 尽力而为"),
                    mode("收编与内存", setOf(SH), "force-stop / trim-memory"),
                ),
                guide = ToolGuide.SHIZUKU,
            ),
        ),
        ToolDef(
            id = ID_VIRUS_GUARD,
            title = "深渊守护",
            category = ToolCategory.SYSTEM,
            status = ToolStatus.PLUGIN,
            pluginId = "abyss-plugin-virus-guard",
            iconKey = "shield",
            access = ToolAccess(
                required = setOf(SH, INST, OBS),
                modes = listOf(
                    mode("扫描", setOf(OBS), "特征比对与观察"),
                    mode("处置", setOf(SH), "隔离 / 卸载"),
                ),
                guide = ToolGuide.PLUGINS,
            ),
        ),
        ToolDef(
            id = ID_DEVICE_ADMIN,
            title = "设备管理器",
            category = ToolCategory.SYSTEM,
            status = ToolStatus.BUILT_IN,
            iconKey = "shield",
            access = ToolAccess(
                required = NONE,
                modes = listOf(
                    mode("身份查看", NONE, "零授权，激活引导"),
                    mode("策略动作", setOf(DAD), "官方 DPM API"),
                    mode("隐藏状态栏", setOf(DAD), "设备所有者 + Android 14"),
                ),
                guide = ToolGuide.DEVICE_ADMIN,
            ),
        ),
        ToolDef(
            id = ID_ABYSS_GUARD,
            title = "深渊护盾",
            category = ToolCategory.SYSTEM,
            status = ToolStatus.BUILT_IN,
            iconKey = "shield",
            access = ToolAccess(
                required = NONE,
                modes = listOf(
                    mode("自动防护", NONE, "本地巡检 + 开关，无需授权"),
                    mode("锁屏自救", setOf(OV), "被病毒包裹时唤出拦截窗（需悬浮窗）"),
                    mode("一键处置", setOf(SH), "强停 / 卸载并清理病毒进程"),
                ),
                guide = ToolGuide.SHIZUKU,
            ),
        ),
        ToolDef(
            id = ID_PROVIDER_PROBE,
            title = "Provider 探测",
            category = ToolCategory.SYSTEM,
            status = ToolStatus.BUILT_IN,
            iconKey = "security",
            access = ToolAccess(
                required = NONE,
                modes = listOf(
                    mode("只读探测", NONE, "零授权，包管理可见性即可"),
                    mode("通道读数", setOf(SH), "binder / uid / 版本线"),
                ),
                guide = ToolGuide.SHIZUKU,
            ),
        ),

        // ── 终端与脚本（v0.8.0 内置化：Shizuku Shell 真实执行）──────────
        ToolDef(
            id = ID_TERMINAL,
            title = "内置终端",
            category = ToolCategory.TERMINAL,
            status = ToolStatus.BUILT_IN,
            iconKey = "terminal",
            access = ToolAccess(required = setOf(SH), modes = shizukuDual("查看历史", "执行命令"), guide = ToolGuide.SHIZUKU),
        ),
        ToolDef(
            id = ID_SCRIPT_LAB,
            title = "脚本实验室",
            category = ToolCategory.TERMINAL,
            status = ToolStatus.BUILT_IN,
            iconKey = "code",
            access = ToolAccess(required = setOf(SH), modes = shizukuDual("编辑脚本", "运行脚本"), guide = ToolGuide.SHIZUKU),
        ),
        ToolDef(
            id = ID_TASK_BLUEPRINT,
            title = "任务蓝图",
            category = ToolCategory.TERMINAL,
            status = ToolStatus.BUILT_IN,
            iconKey = "account_tree",
            access = ToolAccess(
                required = setOf(SH),
                modes = shizukuDual(
                    "编排 JSON", "执行步骤链",
                    mode("自动确认", setOf(SH, ACC), "代点系统弹窗"),
                ),
                guide = ToolGuide.SHIZUKU,
            ),
        ),

        // ── 沙箱与多开（v0.8.0 内置化：多用户隔离引擎）──────────────────
        ToolDef(
            id = ID_SANDBOX_SPACE,
            title = "隔离空间",
            category = ToolCategory.SANDBOX,
            status = ToolStatus.BUILT_IN,
            iconKey = "layers",
            access = ToolAccess(
                required = setOf(SH),
                modes = listOf(
                    mode("多用户基础", setOf(SH), "pm install --user"),
                    mode("DO 托管", DO, "设备所有者策略"),
                ),
                guide = ToolGuide.SHIZUKU,
            ),
        ),
        ToolDef(
            id = ID_DUAL_OPEN,
            title = "应用双开",
            category = ToolCategory.SANDBOX,
            status = ToolStatus.BUILT_IN,
            iconKey = "copy",
            access = ToolAccess(
                required = setOf(SH),
                modes = listOf(
                    mode("多用户基础", setOf(SH), "pm install --user"),
                    mode("DO 托管", DO, "设备所有者策略"),
                ),
                guide = ToolGuide.SHIZUKU,
            ),
        ),
        // ── 虚拟机（已收编 · HUB-014 归档纪律）────────────────────────
        // ADR-100 D-4：abyss-plugin-virtual-machine 归档，QEMU 整机能力由
        // Linux 插件的 QEMU_VM 执行域承接（见 DEV 分类的「Linux 运行环境」）。
        // 归档能力不得复活为插件（SRS-004 FR-005）—— 此条目仅作历史索引。

        // ── 伪装与隐私（v0.3：四件套内置，Shizuku 免 Root）────────────
        ToolDef(
            id = ID_BATTERY_DISGUISE,
            title = "电量伪装",
            category = ToolCategory.DISGUISE,
            status = ToolStatus.BUILT_IN,
            iconKey = "battery",
            access = ToolAccess(required = setOf(SH), modes = shizukuDual("配置预览", "dumpsys battery"), guide = ToolGuide.SHIZUKU),
        ),
        ToolDef(
            id = ID_LOCATION_DISGUISE,
            title = "定位伪装",
            category = ToolCategory.DISGUISE,
            status = ToolStatus.BUILT_IN,
            iconKey = "location",
            access = ToolAccess(required = setOf(SH), modes = shizukuDual("配置预览", "mock_location appops"), guide = ToolGuide.SHIZUKU),
        ),
        ToolDef(
            id = ID_SIGNAL_DISGUISE,
            title = "信号伪装",
            category = ToolCategory.DISGUISE,
            status = ToolStatus.BUILT_IN,
            iconKey = "signal",
            access = ToolAccess(
                required = setOf(SH),
                modes = shizukuDual(
                    "配置预览", "连通性开关",
                    mode("状态栏覆盖层", setOf(OV), "悬浮窗或 Shizuku appops"),
                ),
                guide = ToolGuide.SHIZUKU,
            ),
        ),
        ToolDef(
            id = ID_MODEL_DISGUISE,
            title = "机型伪装",
            category = ToolCategory.DISGUISE,
            status = ToolStatus.BUILT_IN,
            iconKey = "smartphone",
            access = ToolAccess(
                required = setOf(SH),
                modes = shizukuDual(
                    "配置预览", "NAME_ONLY 设备名",
                    mode("STANDARD / DEEP 档案", setOf(SH), "仅导出，待 Hook 层"),
                    mode("档案注入", DO, "设备所有者策略"),
                ),
                guide = ToolGuide.SHIZUKU,
            ),
        ),
        ToolDef(
            id = ID_PRIVACY_GUARD,
            title = "隐私守卫",
            category = ToolCategory.DISGUISE,
            status = ToolStatus.BUILT_IN,
            iconKey = "visibility_off",
            access = ToolAccess(
                required = NONE,
                modes = listOf(
                    mode("防护开关", NONE, "FLAG_SECURE 本地生效"),
                    mode("权限审计", setOf(SH), "dumpsys 危险权限"),
                    mode("时序监控", setOf(SH), "appops 差分记录"),
                ),
                guide = ToolGuide.SHIZUKU,
            ),
        ),

        // ── 媒体工具（v0.8.0 内置化：MediaMuxer 无重编码引擎）──────────
        ToolDef(
            id = ID_MEDIA_LAB,
            title = "媒体实验室",
            category = ToolCategory.MEDIA,
            status = ToolStatus.BUILT_IN,
            iconKey = "movie",
            access = ToolAccess(),
        ),
        ToolDef(
            id = ID_QR_CRAFT,
            title = "二维码工坊",
            category = ToolCategory.MEDIA,
            status = ToolStatus.BUILT_IN,
            iconKey = "qr",
            access = ToolAccess(),
        ),

        // ── 自动化 ────────────────────────────────────────────────────
        ToolDef(
            id = ID_AUTOMATION,
            title = "自动化编排",
            category = ToolCategory.AUTOMATION,
            status = ToolStatus.BUILT_IN,
            iconKey = "bolt",
            access = ToolAccess(
                required = setOf(SH, ACC),
                modes = listOf(
                    mode("编排编辑", NONE, "无需授权"),
                    mode("命令编排", setOf(SH), "系统级执行"),
                    mode("代点", setOf(ACC), "无障碍点击"),
                ),
                guide = ToolGuide.ACCESSIBILITY,
            ),
        ),

        // ── 桌面美化（v0.9.0 引力场：组件银河四成员）───────────────
        ToolDef(
            id = ID_WIDGET_STUDIO,
            title = "组件工坊",
            category = ToolCategory.DESKTOP,
            status = ToolStatus.BUILT_IN,
            iconKey = "widgets",
            access = ToolAccess(),
        ),
        ToolDef(
            id = ID_DYNAMIC_ISLAND,
            title = "灵动岛与悬浮球",
            category = ToolCategory.DESKTOP,
            status = ToolStatus.BUILT_IN,
            iconKey = "swap",
            access = ToolAccess(
                required = setOf(OV),
                modes = listOf(
                    mode("手动授权", setOf(OV), "系统设置开启悬浮窗"),
                    mode("一键授予", setOf(SH), "Shizuku appops"),
                ),
                guide = ToolGuide.OVERLAY,
            ),
        ),
        ToolDef(
            id = ID_LIVE_WALLPAPER,
            title = "动态壁纸",
            category = ToolCategory.DESKTOP,
            status = ToolStatus.BUILT_IN,
            iconKey = "wallpaper",
            access = ToolAccess(),
        ),

        // ── 网络守护（v0.8.0 内置化：netstats 流量审计）────────────────
        ToolDef(
            id = ID_NET_AUDIT,
            title = "流量审计",
            category = ToolCategory.NETWORK,
            status = ToolStatus.BUILT_IN,
            iconKey = "lan",
            access = ToolAccess(
                required = NONE,
                modes = shizukuDual("netstats 只读", "细粒度审计"),
            ),
        ),

        // ── 数据与备份（v0.8.0 内置化：APK 库 + zip 引擎）──────────────
        ToolDef(
            id = ID_BACKUP,
            title = "备份迁移",
            category = ToolCategory.DATA,
            status = ToolStatus.BUILT_IN,
            iconKey = "backup",
            access = ToolAccess(
                required = NONE,
                modes = listOf(
                    mode("zip / APK 库", NONE, "无需授权"),
                    mode("恢复安装", setOf(INST), "装回备份 APK"),
                ),
            ),
        ),

        // ── 系统工具：临时时间修改（保留占位）──────────────────────────
    )

    fun toolsOf(category: ToolCategory): List<ToolDef> =
        tools.filter { it.category == category }

    fun byId(id: String): ToolDef? = tools.firstOrNull { it.id == id }

    /** 插件承载形态的工具数（仪表盘统计用）。 */
    val pluginDrivenCount: Int get() = tools.count { it.status == ToolStatus.PLUGIN }

    /** 主壳内置形态的工具数（v0.8 大内置化后的一等公民）。 */
    val builtInCount: Int get() = tools.count { it.status == ToolStatus.BUILT_IN }
}
