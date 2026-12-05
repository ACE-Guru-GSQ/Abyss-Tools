package com.abyss.tools.core.shell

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

interface ShellGateway {
    /** 在 adb shell 上下文执行单条命令（sh -c），返回 stdout/stderr/退出码。 */
    suspend fun exec(command: String): Result<ShellResult>

    /**
     * 带单次硬超时（毫秒）的执行：[timeoutMs] 由调用方按语义给出（如蓝图
     * 步骤的 timeoutSeconds），网关看门狗据此强杀进程 —— 让「调用方判定
     * 超时」与「进程真被杀」对齐，消除「调用方已收工、命令仍在服务端跑到
     * 默认 30 秒、副作用照落」的窗口（FIND-04）。
     *
     * 默认忽略该参数、退化为 [exec]（不支持按次超时的实现无需改动）。
     */
    suspend fun exec(command: String, timeoutMs: Long): Result<ShellResult> = exec(command)
}

/** 把 [Result] 失败归一为人话摘要（伪装页面的错误条消费）。 */
fun Result<*>.failureSummary(): String =
    exceptionOrNull()?.message ?: "未知错误"
