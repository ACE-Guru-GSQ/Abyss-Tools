package com.abyss.tools.feature.blueprint

import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShellResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * N-BP-001 调用链与变量单测（纯 JVM，runTest 虚拟时钟 + 可编程 FakeGateway）：
 * 命名变量 / 条件分支 / 跳转 / 循环 / 子蓝图调用 / 防失控 / 旧 JSON 向前兼容。
 */
class BlueprintCallChainTest {

    private class FakeGateway(
        private val handler: suspend (String) -> Result<ShellResult>,
    ) : ShellGateway {
        val commands = mutableListOf<String>()

        override suspend fun exec(command: String): Result<ShellResult> {
            commands += command
            return handler(command)
        }
    }

    private fun okGateway() = FakeGateway {
        Result.success(ShellResult(exitCode = 0, stdout = "out[${it.take(40)}]", stderr = ""))
    }

    private fun manifestOf(vararg steps: BlueprintStep, id: String = "test-bp") =
        BlueprintManifest(id = id, name = "测试蓝图", steps = steps.toList())

    // ── FR-001：命名变量（SET / SHELL 捕获 / {var} 替换）──────────────

    @Test
    fun `SET 变量在后续 SHELL 内容中替换`() = runTest {
        val gateway = okGateway()
        val run = BlueprintEngine.execute(
            manifestOf(
                BlueprintStep(type = StepType.SET, content = "", variable = "pkg", value = "com.demo.app"),
                BlueprintStep(type = StepType.SHELL, content = "pm clear {pkg}"),
            ),
            gateway,
        )
        assertTrue(run.success)
        assertEquals(listOf("pm clear com.demo.app"), gateway.commands)
        assertEquals("com.demo.app", run.variables["pkg"])
    }

    @Test
    fun `SHELL 的 variable 捕获 stdout 供后续引用`() = runTest {
        val gateway = FakeGateway {
            Result.success(ShellResult(exitCode = 0, stdout = "surface-0", stderr = ""))
        }
        val run = BlueprintEngine.execute(
            manifestOf(
                BlueprintStep(
                    type = StepType.SHELL,
                    content = "dumpsys window | grep mCurrentFocus",
                    variable = "focus",
                ),
                BlueprintStep(type = StepType.TOAST, content = "前台 {focus} 已捕获"),
            ),
            gateway,
        )
        assertTrue(run.success)
        assertEquals("前台 surface-0 已捕获", run.results[1].message)
        assertEquals("surface-0", run.variables["focus"])
    }

    @Test
    fun `未知变量占位符原样保留（不静默猜值）`() = runTest {
        val gateway = okGateway()
        val run = BlueprintEngine.execute(
            manifestOf(
                BlueprintStep(type = StepType.SET, content = "", variable = "known", value = "yes"),
                BlueprintStep(type = StepType.SHELL, content = "echo {known} {unknown_var}"),
            ),
            gateway,
        )
        assertTrue(run.success)
        assertEquals("echo yes {unknown_var}", gateway.commands.single())
    }

    @Test
    fun `value 字面值可引用其它变量`() = runTest {
        val gateway = okGateway()
        val run = BlueprintEngine.execute(
            manifestOf(
                BlueprintStep(type = StepType.SET, content = "", variable = "base", value = "/data"),
                BlueprintStep(type = StepType.SET, content = "", variable = "path", value = "{base}/local"),
                BlueprintStep(type = StepType.SHELL, content = "ls {path}"),
            ),
            gateway,
        )
        assertTrue(run.success)
        assertEquals("ls /data/local", gateway.commands.single())
    }

    // ── FR-002：IF / GOTO / REPEAT ───────────────────────────────────

    @Test
    fun `IF 条件真跳目标标签`() = runTest {
        val gateway = okGateway()
        val run = BlueprintEngine.execute(
            manifestOf(
                BlueprintStep(
                    type = StepType.IF,
                    content = "skip-echo",
                    condition = BpCondition(left = "a", op = BpConditionOp.EQ, right = "a"),
                ),
                BlueprintStep(type = StepType.SHELL, content = "echo skipped"),
                BlueprintStep(type = StepType.SHELL, content = "echo kept", label = "skip-echo"),
            ),
            gateway,
        )
        assertTrue(run.success)
        assertEquals(listOf("echo kept"), gateway.commands)
        val ifResult = run.results.first { it.type == StepType.IF }
        assertTrue(ifResult.message!!.contains("真"))
    }

    @Test
    fun `IF 条件假顺序执行`() = runTest {
        val gateway = okGateway()
        val run = BlueprintEngine.execute(
            manifestOf(
                BlueprintStep(
                    type = StepType.IF,
                    content = "far",
                    condition = BpCondition(left = "a", op = BpConditionOp.EQ, right = "b"),
                ),
                BlueprintStep(type = StepType.SHELL, content = "inline-step"),
                BlueprintStep(type = StepType.TOAST, content = "end", label = "far"),
            ),
            gateway,
        )
        assertTrue(run.success)
        assertEquals(listOf("inline-step"), gateway.commands)
    }

    @Test
    fun `IF 操作数先做变量替换再比较`() = runTest {
        val gateway = okGateway()
        val run = BlueprintEngine.execute(
            manifestOf(
                BlueprintStep(type = StepType.SET, content = "", variable = "mode", value = "deep"),
                BlueprintStep(
                    type = StepType.IF,
                    content = "deep-branch",
                    condition = BpCondition(left = "{mode}", op = BpConditionOp.EQ, right = "deep"),
                ),
                BlueprintStep(type = StepType.TOAST, content = "shallow-fallthrough"),
                BlueprintStep(type = StepType.SHELL, content = "echo deep-path", label = "deep-branch"),
            ),
            gateway,
        )
        assertTrue(run.success)
        assertEquals(listOf("echo deep-path"), gateway.commands)
    }

    @Test
    fun `数值比较算子`() = runTest {
        // NUM_LE：数字才判真；非数字判假不抛
        assertTrue(
            BlueprintEngine.evaluateLiteral(BpCondition("5", BpConditionOp.NUM_LE, "10")),
        )
        assertFalse(
            BlueprintEngine.evaluateLiteral(BpCondition("abc", BpConditionOp.NUM_LE, "10")),
        )
        assertTrue(
            BlueprintEngine.evaluateLiteral(BpCondition("20", BpConditionOp.NUM_GE, "10")),
        )
    }

    @Test
    fun `GOTO 前向跳转`() = runTest {
        val gateway = okGateway()
        val run = BlueprintEngine.execute(
            manifestOf(
                BlueprintStep(type = StepType.GOTO, content = "end"),
                BlueprintStep(type = StepType.SHELL, content = "skipped"),
                BlueprintStep(type = StepType.TOAST, content = "落地", label = "end"),
            ),
            gateway,
        )
        assertTrue(run.success)
        assertTrue(gateway.commands.isEmpty())
    }

    @Test
    fun `REPEAT 回跳 n 次后顺序执行`() = runTest {
        val gateway = okGateway()
        val run = BlueprintEngine.execute(
            manifestOf(
                BlueprintStep(type = StepType.SHELL, content = "body", label = "loop-start"),
                BlueprintStep(type = StepType.REPEAT, content = "loop-start", repeatCount = 2),
                BlueprintStep(type = StepType.TOAST, content = "循环结束"),
            ),
            gateway,
        )
        assertTrue(run.success)
        // 首次 + 2 次跳回 = 体执行 3 次；REPEAT 第三次到达时计数耗尽顺序执行
        assertEquals(3, gateway.commands.size)
        assertTrue(gateway.commands.all { it == "body" })
        val repeatResults = run.results.filter { it.type == StepType.REPEAT }
        assertEquals(3, repeatResults.size)
        assertTrue(repeatResults[0].message!!.contains("剩余 2"))
        assertTrue(repeatResults[1].message!!.contains("剩余 1"))
        assertTrue(repeatResults[2].message!!.contains("耗尽"))
        assertEquals("循环结束", run.results.last().message)
    }

    @Test
    fun `REPEAT 0 直接顺序执行`() = runTest {
        val gateway = okGateway()
        val run = BlueprintEngine.execute(
            manifestOf(
                BlueprintStep(type = StepType.SHELL, content = "once", label = "loop-start"),
                BlueprintStep(type = StepType.REPEAT, content = "loop-start", repeatCount = 0),
            ),
            gateway,
        )
        assertTrue(run.success)
        assertEquals(1, gateway.commands.size)
    }

    // ── FR-003：子蓝图调用（深度 / 循环引用 / 失败传导）──────────────

    @Test
    fun `CALL 子蓝图共享变量并平铺结果`() = runTest {
        val gateway = okGateway()
        val sub = manifestOf(
            id = "sub-bp",
            steps = arrayOf(
                BlueprintStep(type = StepType.SHELL, content = "echo {shared}"),
                BlueprintStep(type = StepType.SET, content = "", variable = "done", value = "true"),
            ),
        )
        val main = manifestOf(
            steps = arrayOf(
                BlueprintStep(type = StepType.SET, content = "", variable = "shared", value = "hello"),
                BlueprintStep(type = StepType.CALL, content = "sub-bp"),
                BlueprintStep(type = StepType.TOAST, content = "{done}"),
            ),
        )
        val run = BlueprintEngine.execute(
            main,
            gateway,
            resolver = { id -> if (id == "sub-bp") sub else null },
        )
        assertTrue(run.success)
        assertEquals(listOf("echo hello"), gateway.commands)
        // 子帧步骤的 blueprintId 标注归属
        assertEquals("sub-bp", run.results.first { it.type == StepType.SHELL }.blueprintId)
        assertEquals("true", run.variables["done"])
        assertEquals("true", run.results.last().message)
    }

    @Test
    fun `CALL 自引用被循环检测拒绝`() = runTest {
        val gateway = okGateway()
        val selfCall = BlueprintManifest(
            id = "self-call",
            name = "自调用",
            steps = listOf(BlueprintStep(type = StepType.CALL, content = "self-call")),
        )
        val run = BlueprintEngine.execute(
            selfCall,
            gateway,
            resolver = { id -> if (id == "self-call") selfCall else null },
        )
        assertFalse(run.success)
        assertTrue(run.results.single().message!!.contains("循环引用"))
    }

    @Test
    fun `CALL 相互引用成环被拒绝`() = runTest {
        val gateway = okGateway()
        val a = BlueprintManifest(
            id = "bp-a",
            name = "A",
            steps = listOf(BlueprintStep(type = StepType.CALL, content = "bp-b")),
        )
        val b = BlueprintManifest(
            id = "bp-b",
            name = "B",
            steps = listOf(BlueprintStep(type = StepType.CALL, content = "bp-a")),
        )
        val run = BlueprintEngine.execute(
            a,
            gateway,
            resolver = { id -> when (id) { "bp-a" -> a; "bp-b" -> b; else -> null } },
        )
        assertFalse(run.success)
        assertTrue(run.results.last().message!!.contains("循环引用"))
    }

    @Test
    fun `CALL 深度超上限被拒绝`() = runTest {
        val gateway = okGateway()
        // 链条：chain-0 → chain-1 → … → chain-6（超 5 层上限）
        val chain = (0..6).map { depth ->
            BlueprintManifest(
                id = "chain-$depth",
                name = "链$depth",
                steps = listOf(BlueprintStep(type = StepType.CALL, content = "chain-${depth + 1}")),
            )
        }
        val bottom = BlueprintManifest(
            id = "chain-7",
            name = "底",
            steps = listOf(BlueprintStep(type = StepType.TOAST, content = "到底了")),
        )
        val run = BlueprintEngine.execute(
            chain.first(),
            gateway,
            resolver = { id ->
                chain.firstOrNull { it.id == id } ?: bottom.takeIf { id == it.id }
            },
        )
        assertFalse(run.success)
        assertTrue(run.results.last().message!!.contains("深度超上限"))
    }

    @Test
    fun `CALL 目标不存在给人话失败`() = runTest {
        val run = BlueprintEngine.execute(
            manifestOf(BlueprintStep(type = StepType.CALL, content = "ghost-bp")),
            okGateway(),
            resolver = { null },
        )
        assertFalse(run.success)
        assertTrue(run.results.single().message!!.contains("不存在"))
    }

    @Test
    fun `子蓝图失败传导中断整链`() = runTest {
        val gateway = FakeGateway {
            Result.success(ShellResult(exitCode = 1, stdout = "", stderr = "sub boom"))
        }
        val sub = manifestOf(
            id = "failing-sub",
            steps = arrayOf(BlueprintStep(type = StepType.SHELL, content = "will-fail")),
        )
        val main = manifestOf(
            steps = arrayOf(
                BlueprintStep(type = StepType.CALL, content = "failing-sub"),
                BlueprintStep(type = StepType.SHELL, content = "never-reached"),
            ),
        )
        val run = BlueprintEngine.execute(
            main,
            gateway,
            resolver = { id -> if (id == "failing-sub") sub else null },
        )
        assertFalse(run.success)
        assertEquals("父链后续步骤不执行", 2, run.results.size) // CALL 记录 + 子帧 SHELL 失败
        assertTrue(gateway.commands.single() == "will-fail")
    }

    // ── 防失控：预算闸 ──────────────────────────────────────────────

    @Test
    fun `无界 GOTO 循环被步数预算中止`() = runTest {
        val gateway = okGateway()
        val infinite = manifestOf(
            steps = arrayOf(
                BlueprintStep(type = StepType.SHELL, content = "tick", label = "spin"),
                BlueprintStep(type = StepType.GOTO, content = "spin"),
            ),
        )
        val run = BlueprintEngine.execute(infinite, gateway)
        assertFalse(run.success)
        assertNotNull(run.results.lastOrNull()?.message)
        // 中断时 results 不再增长（预算闸先于执行）
        assertTrue(run.results.size <= BlueprintEngine.MAX_TOTAL_STEPS)
    }

    // ── FR-004：旧 JSON（仅 steps + schedule）100% 向前兼容 ──────────

    @Test
    fun `旧形态 JSON 解析执行零变化`() = runTest {
        val legacyJson = """
            {
              "id": "legacy-bp",
              "name": "旧蓝图",
              "steps": [
                {"type": "SHELL", "content": "echo hi", "timeoutSeconds": 30},
                {"type": "TOAST", "content": "done {prev_output}"},
                {"type": "DELAY", "content": "100"}
              ]
            }
        """.trimIndent()
        val manifest = BlueprintParser.parse(legacyJson).getOrThrow()
        val gateway = FakeGateway {
            Result.success(ShellResult(exitCode = 0, stdout = "hi-stdout", stderr = ""))
        }
        val run = BlueprintEngine.execute(manifest, gateway)
        assertTrue(run.success)
        assertEquals(listOf("echo hi"), gateway.commands)
        assertEquals("done hi-stdout", run.results[1].message)
        // 旧形态不带新字段：blueprintId 全 null、变量终态为空
        assertTrue(run.results.none { it.blueprintId != null })
        assertTrue(run.variables.isEmpty())
    }

    // ── FR-005：字段级人话校验 ──────────────────────────────────────

    @Test
    fun `SET 缺变量名给字段级错误`() {
        val bad = manifestOf(BlueprintStep(type = StepType.SET, content = "", value = "x"))
        val error = BlueprintParser.validateCatching(bad)
        assertTrue(error.contains("variable"))
    }

    @Test
    fun `变量名非法给人话错误`() {
        val bad = manifestOf(
            BlueprintStep(type = StepType.SET, content = "", variable = "1bad-name", value = "x"),
        )
        val error = BlueprintParser.validateCatching(bad)
        assertTrue(error.contains("1bad-name"))
    }

    @Test
    fun `IF 缺条件给字段级错误`() {
        val bad = manifestOf(BlueprintStep(type = StepType.IF, content = "some-label"))
        val error = BlueprintParser.validateCatching(bad)
        assertTrue(error.contains("condition"))
    }

    @Test
    fun `跳转目标不存在给人话错误`() {
        val bad = manifestOf(
            BlueprintStep(type = StepType.GOTO, content = "ghost-label"),
            BlueprintStep(type = StepType.SHELL, content = "x", label = "real-label"),
        )
        val error = BlueprintParser.validateCatching(bad)
        assertTrue(error.contains("ghost-label"))
        assertTrue(error.contains("不存在"))
    }

    @Test
    fun `标签重复定义被拒绝`() {
        val bad = manifestOf(
            BlueprintStep(type = StepType.SHELL, content = "a", label = "dupe"),
            BlueprintStep(type = StepType.SHELL, content = "b", label = "dupe"),
        )
        val error = BlueprintParser.validateCatching(bad)
        assertTrue(error.contains("重复"))
    }

    @Test
    fun `REPEAT 越界次数被拒绝`() {
        val bad = manifestOf(
            BlueprintStep(type = StepType.SHELL, content = "a", label = "loop"),
            BlueprintStep(type = StepType.REPEAT, content = "loop", repeatCount = 1001),
        )
        val error = BlueprintParser.validateCatching(bad)
        assertTrue(error.contains("1001"))
    }

    @Test
    fun `CALL 目标 id 非法被拒绝`() {
        val bad = manifestOf(BlueprintStep(type = StepType.CALL, content = "Bad_ID"))
        val error = BlueprintParser.validateCatching(bad)
        assertTrue(error.contains("Bad_ID"))
    }

    @Test
    fun `完整新特性蓝图解析通过`() {
        val full = manifestOf(
            BlueprintStep(type = StepType.SET, content = "", variable = "app", value = "com.demo"),
            BlueprintStep(
                type = StepType.IF,
                content = "cleanup",
                condition = BpCondition(left = "{app}", op = BpConditionOp.CONTAINS, right = "demo"),
            ),
            BlueprintStep(type = StepType.SHELL, content = "pm clear {app}", label = "cleanup"),
            BlueprintStep(type = StepType.REPEAT, content = "cleanup", repeatCount = 1),
            BlueprintStep(type = StepType.CALL, content = "sub-task"),
        )
        // 校验通过（不抛）
        BlueprintParser.validate(full)
    }
}
