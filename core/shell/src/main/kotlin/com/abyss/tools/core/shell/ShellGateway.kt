package com.abyss.tools.core.shell

import kotlinx.coroutines.sync.withPermit

/**
 * Shell 执行网关（伪装四件套 / 内置工具共用的系统级指令通道）。
 *
 * 工程纪律（对齐 ApkInstallGateway 的隔离模式）：指令编排（哪个工具发
 * 哪条命令、怎么解析输出）全部落在纯 Kotlin 的 [ShizukuCommands]，
 * 可单测；本接口的实现只负责「以什么身份跑命令」—— 当前是 Shizuku
 * （adb shell 上下文），未来接 Root / 本地 Runtime.exec 时零业务改动。
 */
data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    /** 输出超过单流上限被截断（StreamGuards 上报，UI 如实提示）。 */
    val truncated: Boolean = false,
    /**
     * 硬超时触发：看门狗强杀（B-08/B-17 修复）。此时 exitCode 是被杀码，
     * 不再可信 —— [isSuccess] 恒为 false（超时 ≠ 成功，fail-closed 纪律）。
     */
    val timedOut: Boolean = false,
    /**
     * 流放弃：进程退出后读取线程未在有界时间内收尾（孙进程继承管道等
     * 极端场景）。该流的输出不完整（同时 truncated=true），不得当完整
     * 成功消费（B-08：原实现返回 truncated=false 的空文本 = fail-open）。
     * FIND-03（v0.10.25）：[isSuccess] 同步排除该位 —— 此前只排除 timedOut，
     * 「不得当完整成功消费」的注释承诺与实现相悖。
     */
    val streamAbandoned: Boolean = false,
) {
    val isSuccess: Boolean get() = exitCode == 0 && !timedOut && !streamAbandoned
}

/** Shizuku 不可用（未运行 / 未授权）时的人话错误 —— UI 直接展示。 */
class ShizukuUnavailableException(message: String) : IllegalStateException(message)

/**
 * 单次 exec 的护栏参数（v0.11.0 选项化，SHL-003 修订）。
 *
 * 为什么按调用点配置：dumpsys package 全量可达数百 KB（要 1MB 上限），
 * 而开机恢复等后台批量动作只想要 8KB 流 + 5s 快速失败 —— 一刀切的
 * 30s/1MB 要么浪费要么卡死。既有调用点零改动：无选项的 exec 重载
 * 委托到 [DEFAULT]。
 *
 * 非法值构造即抛（fail-closed 纪律）：错误配置应该在开发期炸出来，
 * 而不是运行期被静默改写成「看似合理」的值。
 */
data class ShellExecOptions(
    val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    val maxStreamBytes: Int = DEFAULT_MAX_STREAM_BYTES,
) {
    init {
        require(timeoutMs > 0) { "timeoutMs 必须为正数：$timeoutMs" }
        require(maxStreamBytes > 0) { "maxStreamBytes 必须为正数：$maxStreamBytes" }
    }

    companion object {
        /** 默认 30s / 1MB —— 与 ShizukuShellGateway 历史默认一致（零行为漂移）。 */
        val DEFAULT = ShellExecOptions()

        const val DEFAULT_TIMEOUT_MS: Long = 30_000

        const val DEFAULT_MAX_STREAM_BYTES: Int = 1024 * 1024
    }
}

fun interface ShellGateway {
    /** 在 adb shell 上下文执行单条命令（sh -c），返回 stdout/stderr/退出码。 */
    suspend fun exec(command: String): Result<ShellResult>

    /**
     * v0.11.0：按调用点配置护栏（超时 / 单流上限）的执行。
     * 默认委托单参通道 —— fun interface 保持单抽象方法，既有 lambda 实现
     * （BlueprintEngineTest 的假网关等）零改动。
     */
    suspend fun exec(command: String, options: ShellExecOptions): Result<ShellResult> =
        exec(command)

    /**
     * 带单次硬超时（毫秒）的执行：[timeoutMs] 由调用方按语义给出（如蓝图
     * 步骤的 timeoutSeconds），网关看门狗据此强杀进程 —— 让「调用方判定
     * 超时」与「进程真被杀」对齐，消除「调用方已收工、命令仍在服务端跑到
     * 默认 30 秒、副作用照落」的窗口（FIND-04）。
     *
     * v0.11.0 起统一桥接到选项通道：按次超时 = [ShellExecOptions] 仅改
     * timeoutMs、流上限取默认，语义与 FIND-04 修复一致（不再忽略该参数）。
     */
    suspend fun exec(command: String, timeoutMs: Long): Result<ShellResult> =
        exec(command, ShellExecOptions(timeoutMs = timeoutMs))
}

/**
 * 并发闸门装饰器（v0.11.0）：全进程同一时刻最多 [maxConcurrent] 条在途 exec。
 *
 * 为什么需要：电量守护（20s 周期重申）、开机恢复批量动作与 UI 页面命令
 * 共享同一条 Shizuku 通道 —— 无闸门时后台批量动作可以挤占前台交互命令。
 * 纯 Kotlin 装饰器（零 Android 依赖），可单测；进程级共享实例见
 * [ShizukuShellGateway.shared]。
 */
class ConcurrentShellGateway(
    private val delegate: ShellGateway,
    maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
) : ShellGateway {

    init {
        require(maxConcurrent > 0) { "maxConcurrent 必须为正数：$maxConcurrent" }
    }

    private val semaphore = kotlinx.coroutines.sync.Semaphore(maxConcurrent)

    override suspend fun exec(command: String): Result<ShellResult> =
        semaphore.withPermit { delegate.exec(command) }

    override suspend fun exec(command: String, options: ShellExecOptions): Result<ShellResult> =
        semaphore.withPermit { delegate.exec(command, options) }

    companion object {
        /** 经验值：Shizuku 远端进程本身有开销，4 并发足够覆盖 UI + 守护场景。 */
        const val DEFAULT_MAX_CONCURRENT = 4
    }
}

/** 把 [Result] 失败归一为人话摘要（伪装页面的错误条消费）。 */
fun Result<*>.failureSummary(): String =
    exceptionOrNull()?.message ?: "未知错误"
