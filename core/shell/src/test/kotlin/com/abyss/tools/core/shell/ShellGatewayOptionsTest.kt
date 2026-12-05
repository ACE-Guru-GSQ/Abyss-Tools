package com.abyss.tools.core.shell

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * v0.11.0 exec 选项化（SHL-003 修订）单测：护栏参数 fail-closed 校验、
 * options 重载委托语义、并发闸门峰值约束。纯 JVM，零 Android 依赖。
 */
class ShellGatewayOptionsTest {

    // ── ShellExecOptions：非法值构造即抛（fail-closed）────────────────────

    @Test
    fun `默认选项与历史网关默认一致 - 零行为漂移`() {
        assertEquals(30_000L, ShellExecOptions.DEFAULT.timeoutMs)
        assertEquals(1024 * 1024, ShellExecOptions.DEFAULT.maxStreamBytes)
        assertEquals(ShizukuShellGateway.DEFAULT_TIMEOUT_MS, ShellExecOptions.DEFAULT_TIMEOUT_MS)
        assertEquals(ShizukuShellGateway.MAX_STREAM_BYTES, ShellExecOptions.DEFAULT_MAX_STREAM_BYTES)
    }

    @Test
    fun `零或负超时构造即抛`() {
        assertThrows(IllegalArgumentException::class.java) {
            ShellExecOptions(timeoutMs = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ShellExecOptions(timeoutMs = -1)
        }
    }

    @Test
    fun `零或负流上限构造即抛`() {
        assertThrows(IllegalArgumentException::class.java) {
            ShellExecOptions(maxStreamBytes = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ShellExecOptions(maxStreamBytes = -8)
        }
    }

    // ── fun interface 重载委托：既有 SAM lambda 实现零改动 ────────────────

    @Test
    fun `SAM lambda 的 options 重载默认委托到单参通道`() = runTest {
        val seen = mutableListOf<String>()
        val gateway = ShellGateway { command ->
            seen += command
            Result.success(ShellResult(0, "", ""))
        }
        assertTrue(gateway.exec("无选项").isSuccess)
        assertTrue(gateway.exec("带选项", ShellExecOptions()).isSuccess)
        assertEquals(listOf("无选项", "带选项"), seen)
    }

    @Test
    fun `选项透传到底层网关 - 不经单参通道`() = runTest {
        var seenOptions: ShellExecOptions? = null
        var singleArgCalled = false
        val delegate = object : ShellGateway {
            override suspend fun exec(command: String): Result<ShellResult> {
                singleArgCalled = true
                return Result.success(ShellResult(0, "", ""))
            }

            override suspend fun exec(
                command: String,
                options: ShellExecOptions,
            ): Result<ShellResult> {
                seenOptions = options
                return Result.success(ShellResult(0, "", ""))
            }
        }
        val options = ShellExecOptions(timeoutMs = 5_000, maxStreamBytes = 64)
        assertTrue(ConcurrentShellGateway(delegate).exec("cmd", options).isSuccess)
        assertEquals(options, seenOptions)
        assertTrue(!singleArgCalled)
    }

    // ── ConcurrentShellGateway：并发闸门峰值约束 ──────────────────────────

    @Test
    fun `非法并发上限构造即抛`() {
        assertThrows(IllegalArgumentException::class.java) {
            ConcurrentShellGateway(ShellGateway { Result.success(ShellResult(0, "", "")) }, 0)
        }
    }

    @Test
    fun `并发闸门限制同时在途的 exec 数量`() = runTest {
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val delegate = ShellGateway { _ ->
            val now = active.incrementAndGet()
            peak.updateAndGet { prev -> maxOf(prev, now) }
            delay(1_000) // 虚拟时间：跑满窗口制造真实重叠
            active.decrementAndGet()
            Result.success(ShellResult(0, "", ""))
        }
        val gateway = ConcurrentShellGateway(delegate, maxConcurrent = 2)
        val results = (1..5).map { async { gateway.exec("cmd$it") } }.awaitAll()
        assertTrue(results.all { it.isSuccess })
        // 5 个并发请求、闸门 2 → 在途峰值恰为 2（多一次都不放行）
        assertEquals(2, peak.get())
    }

    @Test
    fun `闸门默认 4 并发`() = runTest {
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val delegate = ShellGateway { _ ->
            val now = active.incrementAndGet()
            peak.updateAndGet { prev -> maxOf(prev, now) }
            delay(500)
            active.decrementAndGet()
            Result.success(ShellResult(0, "", ""))
        }
        val gateway = ConcurrentShellGateway(delegate)
        (1..6).map { async { gateway.exec("cmd$it") } }.awaitAll()
        assertEquals(ConcurrentShellGateway.DEFAULT_MAX_CONCURRENT, peak.get())
    }
}
