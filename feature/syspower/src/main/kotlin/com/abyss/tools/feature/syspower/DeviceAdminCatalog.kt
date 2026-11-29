package com.abyss.tools.feature.syspower

/**
 * N-DO-001 设备管理器能力面板 —— 目录与判定（纯 Kotlin，零 Android 依赖，可单测）。
 *
 * 纪律对齐（AGENTS.md #5 / ADR-006）：动作目录、风险分级、确认策略、
 * 门槛判定全部纯 JVM；DevicePolicyManager 调用隔离在
 * [DevicePolicyGateway] 接口后面的 Android 实现（手动 DI 注入）。
 *
 * FR 覆盖：
 *  - FR-001 只用官方 DevicePolicyManager API —— 目录每个动作都对应公开 API，
 *    无隐藏 API / 无反射；
 *  - FR-002 激活前说明影响 —— [DeviceAdminCatalog.activationImpact] 常量文案；
 *  - FR-003 未激活不可用 + 引导 —— [DeviceAdminCatalog.usable] 三态判定；
 *  - FR-004 与 Shizuku 能力分区展示 —— 独立工具页（不依赖 Shizuku），
 *    面板内身份卡只报 DPM 自身事实。
 */

/** 风险等级（SEC-010 高危动作确认纪律的分级依据）。 */
enum class PolicyRisk(val label: String) {
    LOW("低"),
    MEDIUM("中"),
    HIGH("高"),
    /** 恢复出厂级 —— 必须输入文字二次确认。 */
    DESTRUCTIVE("毁灭性"),
}

/** 动作门槛（FR-001/FR-003：门槛如实，未激活不假装可用）。 */
enum class PolicyRequirement(val label: String) {
    /** 设备管理员（本 App receiver）已激活。 */
    ADMIN_ACTIVE("需设备管理员"),

    /** 本 App 自身是 Device Owner（比普通管理员权限面更宽）。 */
    DEVICE_OWNER("需设备所有者"),
}

/**
 * 确认策略：NONE 直接执行；CONFIRM 弹确认对话框；
 * TYPED 需输入指定文字（[DeviceAdminCatalog.TYPED_PHRASE]）才能执行。
 */
enum class ConfirmPolicy { NONE, CONFIRM, TYPED }

/**
 * 一次可执行的设备策略操作（sealed —— 目录外的操作不存在，
 * UI / 网关 / 单测三方共用同一份代数）。
 */
sealed interface DevicePolicyOp {

    /** 立即锁屏（lockNow）。 */
    data object LockNow : DevicePolicyOp

    /** 禁用 / 恢复全系统相机（setCameraDisabled）。 */
    data class SetCameraDisabled(val disabled: Boolean) : DevicePolicyOp

    /** 禁用 / 恢复屏幕捕获（setScreenCaptureDisabled）。 */
    data class SetScreenCaptureDisabled(val disabled: Boolean) : DevicePolicyOp

    /** 锁屏安全相机开 / 关（setKeyguardDisabledFeatures + KEYGUARD_DISABLE_SECURE_CAMERA）。 */
    data class SetKeyguardSecureCamera(val disabled: Boolean) : DevicePolicyOp

    /** 最长锁屏时限毫秒（setMaximumTimeToLock，0 = 交还系统默认）。 */
    data class SetMaximumTimeToLock(val seconds: Int) : DevicePolicyOp

    /** 最低密码长度（setPasswordMinimumLength，0 = 清除约束）。 */
    data class SetPasswordMinimumLength(val length: Int) : DevicePolicyOp

    /** 取消激活本 App 的设备管理员（removeActiveAdmin）。 */
    data object RemoveActiveAdmin : DevicePolicyOp

    /** 隐藏 / 恢复状态栏（setStatusBarDisabled，API 34+ 且仅设备所有者）。 */
    data class SetStatusBarDisabled(val disabled: Boolean) : DevicePolicyOp

    /** 恢复出厂 / 清除数据（wipeData）—— 毁灭性，TYPED 确认。 */
    data object WipeData : DevicePolicyOp
}

/**
 * 单个动作的展示与门槛描述（人话 + 风险 + 确认策略 + 最低 API）。
 * [minApi] 只影响可用性展示（诚实降级），不影响门槛判定。
 */
data class DevicePolicyAction(
    val op: DevicePolicyOp,
    val title: String,
    /** 影响的一句话（UI-001 精简）。 */
    val summary: String,
    val risk: PolicyRisk,
    val requirement: PolicyRequirement,
    val confirm: ConfirmPolicy,
    /** 执行后可撤销（会话日志记录逆动作）。 */
    val reversible: Boolean,
    /** 最低 Android API（26 = 全域可用；34 = Android 14+）。 */
    val minApi: Int,
    /** 逆动作（reversible 时非空）。 */
    val undo: DevicePolicyOp? = null,
)

/**
 * 网关身份事实：DPM 自身可读的两个真值（adminActive / deviceOwner）。
 * Dhizuku 状态不入本类 —— 它是提供端 DeviceOwner 通道（ARC-011），
 * 属于快照侧事实，面板从 [com.abyss.tools.core.common.PrivilegeSnapshot] 读。
 */
data class DeviceAdminIdentity(
    val adminActive: Boolean,
    val deviceOwner: Boolean,
) {
    companion object {
        val UNKNOWN = DeviceAdminIdentity(adminActive = false, deviceOwner = false)
    }
}

/** 一次动作的执行结果（人话，绝不吞错）。 */
data class PolicyOutcome(val ok: Boolean, val message: String) {
    companion object {
        fun ok(message: String) = PolicyOutcome(true, message)
        fun fail(message: String) = PolicyOutcome(false, message)
    }
}

/**
 * 设备策略网关（FR-001：纯 DPM 官方 API 面；实现持有 Context +
 * ComponentName，经 ServiceRegistry 注入 —— 与 ShellGateway 同构的手动 DI）。
 */
interface DevicePolicyGateway {

    /** DPM 身份真值（isAdminActive / isDeviceOwnerApp）。 */
    fun identity(): DeviceAdminIdentity

    /** 发起系统激活确认页（ACTION_ADD_DEVICE_ADMIN）。 */
    fun requestActivation(): Boolean

    /** 执行一个策略动作。 */
    fun apply(op: DevicePolicyOp): PolicyOutcome
}

object DeviceAdminCatalog {

    /** 毁灭性动作的输入确认词（TYPED 二次确认）。 */
    const val TYPED_PHRASE = "清除"

    /** FR-002：激活 / 取消激活的影响说明（对话框与激活卡共用）。 */
    // keep-text: 授权引导：FR-002 要求激活前完整告知影响与步骤，常驻卡 + 激活对话框共用
    const val ACTIVATION_IMPACT = "激活设备管理员后：系统把本应用登记为设备策略的受管组件，abyss-ultra 档能力（Dhizuku + 设备管理员）随之可判定；取消激活随时可在系统设置完成，不影响已装数据，但激活期间设置的全部策略（如禁用相机）会一并失效。"

    /** 可逆动作的逆映射（sealed 表驱动 —— 单测断言闭环）。 */
    private fun invert(op: DevicePolicyOp): DevicePolicyOp? = when (op) {
        is DevicePolicyOp.SetCameraDisabled -> DevicePolicyOp.SetCameraDisabled(!op.disabled)
        is DevicePolicyOp.SetScreenCaptureDisabled -> DevicePolicyOp.SetScreenCaptureDisabled(!op.disabled)
        is DevicePolicyOp.SetKeyguardSecureCamera -> DevicePolicyOp.SetKeyguardSecureCamera(!op.disabled)
        is DevicePolicyOp.SetStatusBarDisabled -> DevicePolicyOp.SetStatusBarDisabled(!op.disabled)
        is DevicePolicyOp.SetMaximumTimeToLock -> DevicePolicyOp.SetMaximumTimeToLock(seconds = 0)
        is DevicePolicyOp.SetPasswordMinimumLength -> DevicePolicyOp.SetPasswordMinimumLength(length = 0)
        else -> null
    }

    /** 单个操作 → 展示描述（表驱动，全量见 [actions]）。 */
    fun describe(op: DevicePolicyOp): DevicePolicyAction = when (op) {
        DevicePolicyOp.LockNow -> DevicePolicyAction(
            op = op,
            title = "立即锁屏",
            summary = "等同按下电源键，凭密码解锁",
            risk = PolicyRisk.LOW,
            requirement = PolicyRequirement.ADMIN_ACTIVE,
            confirm = ConfirmPolicy.NONE,
            reversible = false,
            minApi = 26,
        )

        is DevicePolicyOp.SetCameraDisabled ->
            if (op.disabled) DevicePolicyAction(
                op = op,
                title = "禁用相机",
                summary = "全系统相机立即不可用",
                risk = PolicyRisk.MEDIUM,
                requirement = PolicyRequirement.ADMIN_ACTIVE,
                confirm = ConfirmPolicy.CONFIRM,
                reversible = true,
                minApi = 26,
                undo = invert(op),
            ) else DevicePolicyAction(
                op = op,
                title = "恢复相机",
                summary = "解除相机禁用",
                risk = PolicyRisk.LOW,
                requirement = PolicyRequirement.ADMIN_ACTIVE,
                confirm = ConfirmPolicy.NONE,
                reversible = true,
                minApi = 26,
                undo = invert(op),
            )

        is DevicePolicyOp.SetScreenCaptureDisabled ->
            if (op.disabled) DevicePolicyAction(
                op = op,
                title = "禁用截屏",
                summary = "系统级屏幕捕获被拒",
                risk = PolicyRisk.MEDIUM,
                requirement = PolicyRequirement.ADMIN_ACTIVE,
                confirm = ConfirmPolicy.CONFIRM,
                reversible = true,
                minApi = 26,
                undo = invert(op),
            ) else DevicePolicyAction(
                op = op,
                title = "恢复截屏",
                summary = "解除截屏禁用",
                risk = PolicyRisk.LOW,
                requirement = PolicyRequirement.ADMIN_ACTIVE,
                confirm = ConfirmPolicy.NONE,
                reversible = true,
                minApi = 26,
                undo = invert(op),
            )

        is DevicePolicyOp.SetKeyguardSecureCamera ->
            if (op.disabled) DevicePolicyAction(
                op = op,
                title = "锁屏相机关闭",
                summary = "锁屏界面不再露出相机",
                risk = PolicyRisk.LOW,
                requirement = PolicyRequirement.ADMIN_ACTIVE,
                confirm = ConfirmPolicy.NONE,
                reversible = true,
                minApi = 26,
                undo = invert(op),
            ) else DevicePolicyAction(
                op = op,
                title = "锁屏相机恢复",
                summary = "锁屏界面重新露出相机",
                risk = PolicyRisk.LOW,
                requirement = PolicyRequirement.ADMIN_ACTIVE,
                confirm = ConfirmPolicy.NONE,
                reversible = true,
                minApi = 26,
                undo = invert(op),
            )

        is DevicePolicyOp.SetMaximumTimeToLock -> DevicePolicyAction(
            op = op,
            title = "最长锁屏时限",
            summary = "超过该时限必锁屏；0 秒清除约束",
            risk = PolicyRisk.LOW,
            requirement = PolicyRequirement.ADMIN_ACTIVE,
            confirm = ConfirmPolicy.NONE,
            reversible = true,
            minApi = 26,
            undo = invert(op),
        )

        is DevicePolicyOp.SetPasswordMinimumLength -> DevicePolicyAction(
            op = op,
            title = "密码最短长度",
            summary = "下次设置密码时生效",
            risk = PolicyRisk.LOW,
            requirement = PolicyRequirement.ADMIN_ACTIVE,
            confirm = ConfirmPolicy.NONE,
            reversible = true,
            minApi = 26,
            undo = invert(op),
        )

        DevicePolicyOp.RemoveActiveAdmin -> DevicePolicyAction(
            op = op,
            title = "取消激活",
            summary = "本应用退出受管，策略全部失效",
            risk = PolicyRisk.MEDIUM,
            requirement = PolicyRequirement.ADMIN_ACTIVE,
            confirm = ConfirmPolicy.CONFIRM,
            reversible = false,
            minApi = 26,
        )

        is DevicePolicyOp.SetStatusBarDisabled ->
            if (op.disabled) DevicePolicyAction(
                op = op,
                title = "隐藏状态栏",
                summary = "仅设备所有者可用，Android 14+",
                risk = PolicyRisk.HIGH,
                requirement = PolicyRequirement.DEVICE_OWNER,
                confirm = ConfirmPolicy.CONFIRM,
                reversible = true,
                minApi = 34,
                undo = invert(op),
            ) else DevicePolicyAction(
                op = op,
                title = "恢复状态栏",
                summary = "解除状态栏隐藏",
                risk = PolicyRisk.LOW,
                requirement = PolicyRequirement.DEVICE_OWNER,
                confirm = ConfirmPolicy.NONE,
                reversible = true,
                minApi = 34,
                undo = invert(op),
            )

        DevicePolicyOp.WipeData -> DevicePolicyAction(
            op = op,
            title = "清除数据",
            summary = "恢复出厂，本机数据全失",
            risk = PolicyRisk.DESTRUCTIVE,
            requirement = PolicyRequirement.ADMIN_ACTIVE,
            confirm = ConfirmPolicy.TYPED,
            reversible = false,
            minApi = 26,
        )
    }

    /** 面板默认渲染序（风险从低到高分组排布，毁灭性动作恒最后）。 */
    val actions: List<DevicePolicyAction> = listOf(
        describe(DevicePolicyOp.LockNow),
        describe(DevicePolicyOp.SetCameraDisabled(disabled = true)),
        describe(DevicePolicyOp.SetScreenCaptureDisabled(disabled = true)),
        describe(DevicePolicyOp.SetKeyguardSecureCamera(disabled = true)),
        describe(DevicePolicyOp.SetMaximumTimeToLock(seconds = 0)),
        describe(DevicePolicyOp.SetPasswordMinimumLength(length = 0)),
        describe(DevicePolicyOp.SetStatusBarDisabled(disabled = true)),
        describe(DevicePolicyOp.RemoveActiveAdmin),
        describe(DevicePolicyOp.WipeData),
    )

    /**
     * FR-003 三态可用判定（纯函数）：
     *  - [android.os.Build.VERSION.SDK_INT] 小于动作 minApi → 不可用（API 不足）；
     *  - 门槛不满足 → 不可用（管理员未激活 / 非设备所有者）；
     *  - 其余 → 可用。
     * API 参数由 UI 传入（保持本层零 Android 依赖）。
     */
    fun usable(action: DevicePolicyAction, identity: DeviceAdminIdentity, sdkInt: Int): Boolean =
        sdkInt >= action.minApi && when (action.requirement) {
            PolicyRequirement.ADMIN_ACTIVE -> identity.adminActive
            PolicyRequirement.DEVICE_OWNER -> identity.adminActive && identity.deviceOwner
        }

    /** API 级别 → 人话版本名（目录 minApi 只用到 26 / 34 两档）。 */
    val API_LABELS: Map<Int, String> = mapOf(26 to "Android 8", 34 to "Android 14")

    /** 门槛不满足时的人话（禁用行说明，不假装生效）。 */
    fun blockedReason(action: DevicePolicyAction, identity: DeviceAdminIdentity, sdkInt: Int): String = when {
        sdkInt < action.minApi ->
            "需 ${API_LABELS[action.minApi] ?: "API ${action.minApi}"} 以上（当前 API $sdkInt）"
        !identity.adminActive && action.requirement == PolicyRequirement.ADMIN_ACTIVE -> "设备管理员未激活"
        action.requirement == PolicyRequirement.DEVICE_OWNER && !identity.deviceOwner -> "本应用不是设备所有者"
        else -> ""
    }

    /** 确认策略 → 是否需要对话框。 */
    fun needsDialog(action: DevicePolicyAction): Boolean = action.confirm != ConfirmPolicy.NONE
}
