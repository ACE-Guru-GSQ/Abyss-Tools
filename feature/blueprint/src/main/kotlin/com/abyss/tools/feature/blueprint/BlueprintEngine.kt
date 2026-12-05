package com.abyss.tools.feature.blueprint

import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShellResult
import com.abyss.tools.core.shell.ShizukuCommands
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable

/**
 * 单步执行结果（实时回调与 runs.json 历史共用的落盘形态）。
 */
@Serializable
data class StepResult(
    val index: Int,
    val type: StepType,
    val ok: Boolean,
    /** 仅 SHELL：命令退出码；null = 通道失败 / 超时（未拿到退出码）。 */
    val exitCode: Int? = null,
    val stdout: String = "",
    val stderr: String? = null,
    /** 人话备注：TOAST 文案 / DELAY 说明 / 失败原因 / 跳转与变量轨迹。 */
    val message: String? = null,
    val elapsedMs: Long = 0,
    /** N-BP-001（v0.10.22）：该步所属蓝图 id（null = 本体 / 旧数据兼容）。 */
    val blueprintId: String? = null,
)

/** 一次完整执行（含中断链：results 只含已执行的步骤）。 */
@Serializable
data class BlueprintRun(
    val blueprintId: String,
    val startedAt: Long,
    val totalMs: Long,
    val success: Boolean,
    val results: List<StepResult> = emptyList(),
    /** N-BP-001：执行结束时的变量终态（结构化轨迹导出面，FR-006）。 */
    val variables: Map<String, String> = emptyMap(),
)

/**
 * SHELL 占位符「安全 token」判据（FIND-01）：整串全为惰性字符则原样保留
 * （保持既有命令形态），含 shell 元字符（空格 / 引号 / 美元符 / 分号 / 换行 …）
 * 才单引号引用 —— 阻断「上一步 stdout 被当代码拼进 sh -c」的二阶注入。
 *
 * 文件级私有（嵌套类 ExecState 可直接引用；object 实例成员嵌套类不可见）。
 */
private val SHELL_BARE_SAFE_TOKEN = Regex("[A-Za-z0-9._/:-]+")

/**
 * 蓝图执行引擎（纯 suspend 编排，零 Android 依赖 —— 可单测）。
 *
 * 步骤语义：
 *  - SHELL → gateway.exec(content, timeoutSeconds)（Shizuku adb shell 上下文）。
 *    成功判定 = ShellResult.isSuccess（退出码 0 且未超时、未流放弃）且
 *    （successProbe 为空，或输出完整且 stdout 含 successProbe）。超时预算
 *    同时下发网关看门狗（进程按预算被杀），引擎 withTimeout 只作背板；
 *    通道异常 / 超时 / 输出不完整均记为失败（人话原因），continueOnFailure
 *    决定是否中断整链；
 *  - TOAST → 恒成功（message = 文案，UI 层负责真正的 Toast 展示）；
 *  - DELAY → content 毫秒数 delay 后恒成功（非法毫秒 → 该步失败，fail-closed）；
 *  - SET / IF / GOTO / REPEAT / CALL → N-BP-001（v0.10.22）：
 *    · SET：variables[variable] = 替换后的 value（字面值可嵌 {var} / {prev_output}）；
 *    · IF：condition 纯数据比较（先 {var} 替换再比较）—— 真 → 跳 content 指定
 *      label，假 → 顺序执行（真假与跳向逐次写入 message，轨迹可观测）；
 *    · GOTO：跳 content 指定 label；
 *    · REPEAT：剩余次数 > 0 → 递减并跳回 content 指定 label；耗尽 → 顺序执行；
 *    · CALL：经 resolver 解析目标蓝图同上下文内联执行（变量 / prev_output /
 *      结果列表共享；子帧步骤的 StepResult.blueprintId 标注归属蓝图）。
 *
 * 变量替换（{prev_output} + 命名 {name}）：TOAST / SET / successProbe /
 * 条件操作数走数据面（原样替换）；SHELL 命令体走 substituteCommand
 * （占位符值按需单引号引用，阻断二阶命令注入 —— FIND-01）。
 * 未知占位符原样保留（可观察、不静默猜值）。
 *
 * 防失控（N-BP-001 FR-002/003）：全局步数预算 [MAX_TOTAL_STEPS]；CALL 深度
 * 上限 [MAX_CALL_DEPTH] + 调用栈循环引用检测 —— 触顶即中断整链并给人话原因。
 * 子蓝图失败 = 调用链失败：整链中断（调用方语义）。
 *
 * 回调：onStepStart(index) 在每步开始前、onStepDone(result) 在每步结束后
 * 调用（均在调用方协程上下文，UI 层可安全直接更新 Compose 状态）。
 */
object BlueprintEngine {

    /** 引擎内置的链式变量占位符（历史形态，N-BP-001 前唯一支持）。 */
    const val PREV_OUTPUT_VAR = "{prev_output}"

    /** N-BP-001：全局步数预算（防循环失控；触顶中断整链）。 */
    const val MAX_TOTAL_STEPS = 10_000

    /** N-BP-001：子蓝图调用深度上限。 */
    const val MAX_CALL_DEPTH = 5

    /**
     * SHELL 步骤超时背板（FIND-04）：网关看门狗按步骤预算强杀进程，引擎
     * withTimeout 只多留这段兜底 —— 让网关的结构化 timedOut 结果优先落定，
     * 同时不让引擎的短超时先于进程真被杀而「假超时」。
     */
    private const val SHELL_BACKSTOP_GRACE_MS = 2_000L

    /**
     * 条件的无上下文纯求值（单测 / 工具复用）：{var} 占位符按未知保留
     * （与引擎替换纪律一致 —— 未知即原样，不猜）。
     */
    fun evaluateLiteral(condition: BpCondition): Boolean {
        return when (condition.op) {
            BpConditionOp.EQ -> condition.left == condition.right
            BpConditionOp.NE -> condition.left != condition.right
            BpConditionOp.CONTAINS -> condition.left.contains(condition.right)
            BpConditionOp.STARTS_WITH -> condition.left.startsWith(condition.right)
            BpConditionOp.ENDS_WITH -> condition.left.endsWith(condition.right)
            BpConditionOp.EMPTY -> condition.left.isEmpty()
            BpConditionOp.NOT_EMPTY -> condition.left.isNotEmpty()
            BpConditionOp.NUM_LE -> condition.left.toDoubleOrNull() != null &&
                condition.right.toDoubleOrNull() != null &&
                condition.left.toDouble() <= condition.right.toDouble()
            BpConditionOp.NUM_GE -> condition.left.toDoubleOrNull() != null &&
                condition.right.toDoubleOrNull() != null &&
                condition.left.toDouble() >= condition.right.toDouble()
        }
    }

    suspend fun execute(
        manifest: BlueprintManifest,
        gateway: ShellGateway,
        onStepStart: (Int) -> Unit = {},
        onStepDone: (StepResult) -> Unit = {},
        resolver: suspend (String) -> BlueprintManifest? = { null },
    ): BlueprintRun {
        val startedAt = System.currentTimeMillis()
        val startedNanos = System.nanoTime()
        val state = ExecState(gateway, resolver, onStepStart, onStepDone)

        runSteps(manifest, state, depth = 0, callStack = ArrayDeque(listOf(manifest.id)))

        return BlueprintRun(
            blueprintId = manifest.id,
            startedAt = startedAt,
            totalMs = elapsedMs(startedNanos),
            success = state.abort == null &&
                state.results.isNotEmpty() &&
                state.results.all { it.ok },
            // 命名参数漏传会静默吃掉整份结果列表（默认 emptyList）—— 单测
            // 以 results[x] 断言逐条守护，缺一不可
            results = state.results.toList(),
            variables = state.variables.toMap(),
        )
    }

    /**
     * 执行一帧（一张蓝图的步骤序列；CALL 递归复用同一份 [ExecState]）。
     * 返回 false = 链在本帧或子帧中断（预算 / 失败 / 循环 / 深度）；true = 走完。
     */
    private suspend fun runSteps(
        manifest: BlueprintManifest,
        state: ExecState,
        depth: Int,
        callStack: ArrayDeque<String>,
    ): Boolean {
        val steps = manifest.steps
        val labelIndex = steps.withIndex()
            .filter { it.value.label != null }
            .associate { it.value.label!! to it.index }
        // REPEAT 计数（本帧局部 —— CALL 重入即重置，语义正确）
        val repeatCounters = mutableMapOf<Int, Int>()
        // 帧归属标注：depth 0 = null（旧数据兼容），子帧 = 蓝图 id
        val frame = if (depth == 0) null else manifest.id

        var pc = 0
        while (pc in steps.indices) {
            // 预算闸（FR-002/003 防失控；超限 = 中断整链 + 人话，不猜）
            if (state.stepsExecuted >= MAX_TOTAL_STEPS) {
                state.abort = "步数预算耗尽（$MAX_TOTAL_STEPS 步上限，循环疑似失控）"
                return false
            }
            state.stepsExecuted++
            val step = steps[pc]
            state.onStepStart(pc)

            when (step.type) {
                StepType.SHELL -> {
                    val result = state.runShellStep(pc, step, frame)
                    state.results += result
                    state.onStepDone(result)
                    if (!result.ok && !step.continueOnFailure) return false
                    pc++
                }

                StepType.TOAST -> {
                    val result = StepResult(
                        index = pc,
                        type = StepType.TOAST,
                        ok = true,
                        message = state.substitute(step.content),
                        blueprintId = frame,
                    )
                    state.results += result
                    state.onStepDone(result)
                    pc++
                }

                StepType.DELAY -> {
                    val result = state.delayStep(pc, step)
                    state.results += result
                    state.onStepDone(result)
                    if (!result.ok) return false
                    pc++
                }

                // ── N-BP-001：变量 / 分支 / 循环 / 子蓝图 ─────────────────

                StepType.SET -> {
                    val name = step.variable!!
                    state.variables[name] = state.substitute(step.value ?: "")
                    val result = StepResult(
                        index = pc,
                        type = StepType.SET,
                        ok = true,
                        message = "$name = ${state.variables[name]}",
                        blueprintId = frame,
                    )
                    state.results += result
                    state.onStepDone(result)
                    pc++
                }

                StepType.IF -> {
                    val condition = step.condition!!
                    val truth = state.evaluate(condition)
                    val result = StepResult(
                        index = pc,
                        type = StepType.IF,
                        ok = true,
                        message = state.describe(condition) +
                            if (truth) " → 真，跳「${step.content}」" else " → 假，顺序执行",
                        blueprintId = frame,
                    )
                    state.results += result
                    state.onStepDone(result)
                    pc = if (truth) labelIndex.getValue(step.content) else pc + 1
                }

                StepType.GOTO -> {
                    val result = StepResult(
                        index = pc,
                        type = StepType.GOTO,
                        ok = true,
                        message = "跳「${step.content}」",
                        blueprintId = frame,
                    )
                    state.results += result
                    state.onStepDone(result)
                    pc = labelIndex.getValue(step.content)
                }

                StepType.REPEAT -> {
                    val remaining = repeatCounters.getOrPut(pc) { step.repeatCount ?: 0 }
                    val result = if (remaining > 0) {
                        repeatCounters[pc] = remaining - 1
                        StepResult(
                            index = pc,
                            type = StepType.REPEAT,
                            ok = true,
                            message = "剩余 $remaining 次，跳回「${step.content}」",
                            blueprintId = frame,
                        )
                    } else {
                        repeatCounters.remove(pc)
                        StepResult(
                            index = pc,
                            type = StepType.REPEAT,
                            ok = true,
                            message = "次数耗尽，顺序执行",
                            blueprintId = frame,
                        )
                    }
                    state.results += result
                    state.onStepDone(result)
                    pc = if (remaining > 0) labelIndex.getValue(step.content) else pc + 1
                }

                StepType.CALL -> {
                    val targetId = step.content
                    val callFailure: String? = when {
                        targetId in callStack -> "循环引用：蓝图「$targetId」已在调用栈上"
                        depth >= MAX_CALL_DEPTH -> "调用深度超上限（$MAX_CALL_DEPTH）"
                        else -> null
                    }
                    if (callFailure != null) {
                        state.results += StepResult(
                            index = pc,
                            type = StepType.CALL,
                            ok = false,
                            message = callFailure,
                            blueprintId = frame,
                        )
                        return false
                    }
                    val target = state.resolver(targetId)
                    if (target == null) {
                        state.results += StepResult(
                            index = pc,
                            type = StepType.CALL,
                            ok = false,
                            message = "子蓝图「$targetId」不存在（或解析器未提供）",
                            blueprintId = frame,
                        )
                        return false
                    }
                    state.results += StepResult(
                        index = pc,
                        type = StepType.CALL,
                        ok = true,
                        message = "调用子蓝图「$targetId」（变量 / 通道共享）",
                        blueprintId = frame,
                    )
                    callStack.addLast(targetId)
                    val subCompleted = runSteps(target, state, depth + 1, callStack)
                    callStack.removeLast()
                    if (!subCompleted) return false
                    pc++
                }
            }
        }
        return true
    }

    private fun elapsedMs(startedNanos: Long): Long =
        (System.nanoTime() - startedNanos) / 1_000_000

    /** 共享执行态（变量 / prev_output / 结果 / 预算跨帧共享）。 */
    private class ExecState(
        val gateway: ShellGateway,
        val resolver: suspend (String) -> BlueprintManifest?,
        val onStepStart: (Int) -> Unit,
        val onStepDone: (StepResult) -> Unit,
    ) {
        val variables = linkedMapOf<String, String>()
        val results = mutableListOf<StepResult>()
        var prevShellOutput: String? = null
        var stepsExecuted = 0
        var abort: String? = null

        // ── 变量替换（FR-001：{var} 已知替换；未知原样保留）────────────

        fun substitute(raw: String): String {
            var out = raw
            if (prevShellOutput != null && out.contains(PREV_OUTPUT_VAR)) {
                out = out.replace(PREV_OUTPUT_VAR, prevShellOutput!!)
            }
            for ((name, value) in variables) {
                out = out.replace("{$name}", value)
            }
            return out
        }

        /**
         * SHELL 命令专用的占位符替换（FIND-01）：替换值按需单引号安全引用 ——
         * 上一条命令的 stdout / 命名变量值是「数据」，绝不能以「代码」身份
         * 拼进 `sh -c`（stdout 含分号 / 换行 / `$()` 时会成为新命令）。
         *
         * 与 [substitute]（数据面，原样替换）分离：TOAST / SET / successProbe /
         * 条件比较仍走数据面 —— 引号只在命令构造期加，不改变比较与展示语义。
         * 安全 token（包名 / 纯数字 / 路径等）原样保留，既有命令形态零变化。
         */
        fun substituteCommand(raw: String): String {
            var out = raw
            if (prevShellOutput != null && out.contains(PREV_OUTPUT_VAR)) {
                out = out.replace(PREV_OUTPUT_VAR, quoteForShell(prevShellOutput!!))
            }
            for ((name, value) in variables) {
                out = out.replace("{$name}", quoteForShell(value))
            }
            return out
        }

        /** 安全 token 原样；含 shell 元字符才单引号引用（shellQuote 唯一可靠形态）。 */
        private fun quoteForShell(value: String): String =
            if (SHELL_BARE_SAFE_TOKEN.matches(value)) value else ShizukuCommands.shellQuote(value)

        // ── 条件求值（FR-002：纯数据比较，先替换后比较）────────────────

        fun evaluate(condition: BpCondition): Boolean {
            val left = substitute(condition.left)
            val right = substitute(condition.right)
            return when (condition.op) {
                BpConditionOp.EQ -> left == right
                BpConditionOp.NE -> left != right
                BpConditionOp.CONTAINS -> left.contains(right)
                BpConditionOp.STARTS_WITH -> left.startsWith(right)
                BpConditionOp.ENDS_WITH -> left.endsWith(right)
                BpConditionOp.EMPTY -> left.isEmpty()
                BpConditionOp.NOT_EMPTY -> left.isNotEmpty()
                BpConditionOp.NUM_LE -> left.toDoubleOrNull() != null &&
                    right.toDoubleOrNull() != null && left.toDouble() <= right.toDouble()
                BpConditionOp.NUM_GE -> left.toDoubleOrNull() != null &&
                    right.toDoubleOrNull() != null && left.toDouble() >= right.toDouble()
            }
        }

        /** 条件的人话形态（IF 步 message 轨迹，FR-006）。 */
        fun describe(condition: BpCondition): String {
            val left = substitute(condition.left)
            val right = substitute(condition.right)
            val opText = when (condition.op) {
                BpConditionOp.EQ -> "=="
                BpConditionOp.NE -> "!="
                BpConditionOp.CONTAINS -> "contains"
                BpConditionOp.STARTS_WITH -> "startsWith"
                BpConditionOp.ENDS_WITH -> "endsWith"
                BpConditionOp.EMPTY -> "empty"
                BpConditionOp.NOT_EMPTY -> "notEmpty"
                BpConditionOp.NUM_LE -> "<="
                BpConditionOp.NUM_GE -> ">="
            }
            return "「$left」 $opText「$right」"
        }

        // ── SHELL ─────────────────────────────────────────────────────────

        suspend fun runShellStep(index: Int, step: BlueprintStep, frame: String?): StepResult {
            // FIND-01：命令面走安全替换（占位符值按需单引号引用），
            // 数据面（successProbe 比较）仍走原样替换。
            val command = substituteCommand(step.content)
            val probe = step.successProbe?.let(::substitute)
            val budgetMs = step.timeoutSeconds.coerceAtLeast(1) * 1000L
            val startedNanos = System.nanoTime()
            return try {
                // IO 在外、withTimeout 在内：超时计时与命令执行同在 IO 线程，
                // 真实墙钟语义（调度器里无虚拟时钟，单测里也稳定可测）。
                // FIND-04：超时预算同时下发给网关（看门狗按 budgetMs 强杀进程），
                // 引擎 withTimeout 只多留 grace 作背板 —— 消除「引擎已判超时、
                // 命令仍在服务端跑到默认 30 秒、副作用照落」的窗口。
                val outcome = withContext(Dispatchers.IO) {
                    withTimeout(budgetMs + SHELL_BACKSTOP_GRACE_MS) {
                        gateway.exec(command, budgetMs)
                    }
                }
                outcome.fold(
                    onSuccess = { shell ->
                        // FIND-02/03：成功 = isSuccess（退出码 0 且未超时、未流放弃）
                        // 且 successProbe 在「输出完整」时才可信。
                        val exitOk = shell.isSuccess
                        val complete = !shell.truncated && !shell.streamAbandoned
                        val probeOk = probe == null || (complete && shell.stdout.contains(probe))
                        val ok = exitOk && probeOk
                        // 变量捕获（N-BP-001）：stdout 存入命名变量
                        step.variable?.let { name -> variables[name] = shell.stdout }
                        StepResult(
                            index = index,
                            type = StepType.SHELL,
                            ok = ok,
                            exitCode = shell.exitCode,
                            stdout = shell.stdout,
                            stderr = shell.stderr,
                            message = if (ok) null else shellFailureMessage(
                                shell, exitOk, probeOk, probe != null, complete,
                            ),
                            elapsedMs = elapsedMs(startedNanos),
                            blueprintId = frame,
                        )
                    },
                    onFailure = { e ->
                        // Shizuku 未运行 / 未授权 / 通道断开 → 人话失败，fail-closed
                        StepResult(
                            index = index,
                            type = StepType.SHELL,
                            ok = false,
                            exitCode = null,
                            stdout = "",
                            stderr = null,
                            message = "命令通道失败：${e.message ?: e.javaClass.simpleName}",
                            elapsedMs = elapsedMs(startedNanos),
                            blueprintId = frame,
                        )
                    },
                ).also { prevShellOutput = it.stdout }
            } catch (e: TimeoutCancellationException) {
                // 只吞本步超时（精确捕获 TimeoutCancellationException）；
                // 外层协程取消（结构化并发）原样向外传播
                StepResult(
                    index = index,
                    type = StepType.SHELL,
                    ok = false,
                    exitCode = null,
                    stdout = "",
                    stderr = null,
                    message = "执行超时（超过 ${step.timeoutSeconds} 秒），本步已中止",
                    elapsedMs = elapsedMs(startedNanos),
                    blueprintId = frame,
                )
            }
        }

        // ── DELAY ─────────────────────────────────────────────────────────

        suspend fun delayStep(index: Int, step: BlueprintStep): StepResult {
            val startedNanos = System.nanoTime()
            val ms = step.content.trim().toIntOrNull()
            return if (ms == null || ms !in BlueprintParser.DELAY_MIN_MS..BlueprintParser.DELAY_MAX_MS) {
                // parse 阶段已拦截；程序化构造的越值清单在此兜底拒绝（fail-closed）
                StepResult(
                    index = index,
                    type = StepType.DELAY,
                    ok = false,
                    message = "DELAY 毫秒数「${step.content}」无效" +
                        "（必须在 ${BlueprintParser.DELAY_MIN_MS}..${BlueprintParser.DELAY_MAX_MS}）",
                    elapsedMs = elapsedMs(startedNanos),
                )
            } else {
                delay(ms.toLong())
                StepResult(
                    index = index,
                    type = StepType.DELAY,
                    ok = true,
                    message = "等待 $ms 毫秒",
                    elapsedMs = elapsedMs(startedNanos),
                )
            }
        }

        private fun shellFailureMessage(
            shell: ShellResult,
            exitOk: Boolean,
            probeOk: Boolean,
            hasProbe: Boolean,
            complete: Boolean,
        ): String = buildString {
            // 超时 / 流放弃优先于「退出码非 0」—— 后者的退出码在两种情形下都不可信
            if (shell.timedOut) append("命令超时被看门狗强杀（退出码不可信，判失败）")
            if (shell.streamAbandoned) {
                if (isNotEmpty()) append("；")
                append("输出流被放弃（不完整，判失败）")
            }
            if (!exitOk && !shell.timedOut && !shell.streamAbandoned) {
                if (isNotEmpty()) append("；")
                append("命令退出码非 0（失败）")
            }
            if (!probeOk) {
                if (isNotEmpty()) append("；")
                append(
                    if (hasProbe && !complete) "输出被截断，无法确认成功标记（successProbe）"
                    else "输出中未探测到成功标记（successProbe）",
                )
            }
        }

        private fun elapsedMs(startedNanos: Long): Long =
            (System.nanoTime() - startedNanos) / 1_000_000
    }
}
