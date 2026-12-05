package com.abyss.tools.core.shell

/**
 * 生效态断言层契约（SHL-009，P0）——《Abyss-Tools 功能实现调研与重写方案》
 * 附录 A「从授权态到生效态」的落地。
 *
 * 三层状态模型（方案 A.1）：
 *  - L1 授权态：`AndroidPrivilegeProbe` / `PrivilegeSnapshot.allows`（已有，不动）；
 *  - L2 下发态：`gateway.exec()` 命令发出且拿到退出码（已有，不动）；
 *  - L3 生效态：**本层**——命令下发后读回断言，读不到 / 不一致绝不猜，
 *    并把「谁看得见、什么时候会失效」显式建模（[EffectScope]）。
 *
 * 「命令下发成功 ≠ 系统接受 ≠ 30 秒后仍然生效」：OEM 会回写 settings、
 * dumpsys battery 会被 ROM 重置、档案导出后没有消费方——这些此前只活在
 * 代码注释里，现在成为一等状态（[EffectState]），由 UI 直接渲染。
 *
 * 工程纪律：本文件纯 Kotlin 零 Android 依赖（AGENTS.md 模块纪律 5），
 * 与 ShizukuCommands 同层可单测；执行器见 [ActionRunner]，伪装四件套
 * 的动作工厂见 [VerifiedShellActions]。
 */

/**
 * 一条能力「生效范围」的诚实声明（方案 A.2）—— 直接渲染到工具卡状态行，
 * 不藏在注释里。每个字段都是给用户看的「改了什么 / 谁看得见 / 何时失效」。
 */
data class EffectScope(
    /** 改了什么：系统全局 / 本应用 / 仅档案文件 / 仅屏幕像素。 */
    val target: String,
    /** 谁看得见：系统界面 / 第三方 App / 截图与屏幕共享 / 无人。 */
    val visibleTo: String,
    /** 失效条件：重启 / ROM 回写 / 锁屏 / 进程被杀 / 重授权。 */
    val invalidatedBy: Set<String>,
    /** 是否需要 FGS 守护（守护循环由既有服务承担，如 BatteryGuardService）。 */
    val needsGuard: Boolean,
    /** 一句话诚实标注（例：「仅导出，待 Hook 层」「锁屏与下拉面板不显示」）。 */
    val honestLabel: String,
) {
    init {
        // fail-closed：失效条件为空 = 声称「永不失效」，那是在撒谎
        require(invalidatedBy.isNotEmpty()) { "EffectScope.invalidatedBy 不能为空：$honestLabel" }
    }
}

/**
 * 断言层错误载体：humanMessage 说人话（UI 直接展示），technicalDetail
 * 保留命令 / 退出码 / stderr 摘要进诊断中心（[com.abyss.tools.core.shell.ActionSink]）。
 */
data class ActionError(
    val code: String,
    val humanMessage: String,
    val technicalDetail: String? = null,
)

/**
 * 一条系统动作的终态（方案 A.2）。**Applied 之外全部不是成功**：
 * Reverted 是「系统没收下，已回滚」；Blocked 是「授权 / 命令层失败」；
 * ProfileOnly 是「只产出档案，无消费方」——用 Result.success 表达后两者
 * 属于虚假宣传，故独立成态。
 */
sealed interface EffectState<out T> {

    /** 读回断言通过：value 为读回值，verifiedAtMs 为断言时刻。 */
    data class Applied<T>(
        val value: T,
        val verifiedAtMs: Long,
        val scope: EffectScope,
    ) : EffectState<T>

    /** 两次读回均不一致 → 已自动回滚；reason 为人话，raw 为耗时等技术细节。 */
    data class Reverted(
        val reason: String,
        val raw: String,
        val scope: EffectScope,
    ) : EffectState<Nothing>

    /** 下发层失败（Shizuku 未就绪 / 命令被拒 / 抛异常）。 */
    data class Blocked(
        val error: ActionError,
        val scope: EffectScope,
    ) : EffectState<Nothing>

    /**
     * 只产出档案 / 数据文件，系统与第三方 App 均不可见（如 Build 指纹档案
     * 导出后无 Hook 层消费）。方案原话：「既不是成功也不是失败」。
     */
    data class ProfileOnly(
        val note: String,
        val scope: EffectScope,
    ) : EffectState<Nothing>
}

/**
 * 一条可断言的系统动作（方案 A.2）：apply 下发 → verify 读回 →
 * rollback 兜底，缺一不可（tools/verified_action_guard.py 静态门禁：
 * 构造点必须显式提供 verify 与 rollback，禁止 `verify = { true }` 假动作）。
 *
 * @param id 稳定标识（诊断中心按 id 归档，如 "disguise.battery-spoof"）
 * @param verify 读回当前值；null = 读不到（绝不猜），由 [expect] 判定一致性
 * @param expect 读回值与期望的一致性判定（默认恒真：verify 自带语义时用）
 */
data class VerifiedAction<T>(
    val id: String,
    val scope: EffectScope,
    val apply: suspend () -> Unit,
    val verify: suspend () -> T?,
    val rollback: suspend () -> Unit,
    val expect: (T) -> Boolean = { true },
) {
    init {
        require(id.isNotBlank()) { "VerifiedAction.id 不能为空（诊断中心按 id 归档）" }
    }
}
