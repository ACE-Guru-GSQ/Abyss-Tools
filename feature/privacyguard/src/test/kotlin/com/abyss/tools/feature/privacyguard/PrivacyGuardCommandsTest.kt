package com.abyss.tools.feature.privacyguard

import com.abyss.tools.feature.syspower.OpUsage
import com.abyss.tools.feature.syspower.SensitiveOpsCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 隐私守卫时序监控引擎单测（N-PRV-001 AC-001 侧）—— 纯 JVM。
 *
 * 差分语义：前后快照对照 → 新记账 / 模式变化 / 条目消失三类事件；
 * 首次采集（previous == null）不产事件（差分自第二次起）。
 */
class PrivacyGuardCommandsTest {

    private fun snapshot(at: Long, vararg entries: Pair<String, List<OpUsage>>) =
        OpsSnapshot(at, entries.toMap())

    private fun usage(pkg: String, mode: String) = OpUsage(pkg, mode)

    @Test
    fun `首次采集差分为空`() {
        val current = snapshot(1000L, "CAMERA" to listOf(usage("com.foo", "allow")))
        assertTrue(PrivacyTimeline.diff(null, current).isEmpty())
    }

    @Test
    fun `新记账事件`() {
        val before = snapshot(1000L, "CAMERA" to listOf(usage("com.foo", "allow")))
        val current = snapshot(2000L, "CAMERA" to listOf(usage("com.foo", "allow"), usage("com.bar", "foreground")))
        val events = PrivacyTimeline.diff(before, current)
        assertEquals(1, events.size)
        assertEquals(OpsEventKind.APPEARED, events[0].kind)
        assertEquals("CAMERA", events[0].op)
        assertEquals("com.bar", events[0].pkg)
        assertEquals(2000L, events[0].atEpochMs)
    }

    @Test
    fun `模式变化事件`() {
        val before = snapshot(1000L, "MICROPHONE" to listOf(usage("com.foo", "default")))
        val current = snapshot(2000L, "MICROPHONE" to listOf(usage("com.foo", "allow")))
        val events = PrivacyTimeline.diff(before, current)
        assertEquals(1, events.size)
        assertEquals(OpsEventKind.MODE_CHANGED, events[0].kind)
        assertTrue(events[0].detail.contains("default"))
        assertTrue(events[0].detail.contains("allow"))
    }

    @Test
    fun `条目消失事件`() {
        val before = snapshot(
            1000L,
            "FINE_LOCATION" to listOf(usage("com.foo", "allow"), usage("com.baz", "foreground")),
        )
        val current = snapshot(2000L, "FINE_LOCATION" to listOf(usage("com.foo", "allow")))
        val events = PrivacyTimeline.diff(before, current)
        assertEquals(1, events.size)
        assertEquals(OpsEventKind.GONE, events[0].kind)
        assertEquals("com.baz", events[0].pkg)
    }

    @Test
    fun `前后一致不产事件`() {
        val before = snapshot(1000L, "CAMERA" to listOf(usage("com.foo", "allow")))
        val current = snapshot(2000L, "CAMERA" to listOf(usage("com.foo", "allow")))
        assertTrue(PrivacyTimeline.diff(before, current).isEmpty())
    }

    @Test
    fun `op 集合增删跨零差分`() {
        val before = snapshot(1000L, "CAMERA" to listOf(usage("com.foo", "allow")))
        val current = snapshot(2000L, "READ_CLIPBOARD" to listOf(usage("com.foo", "allow")))
        val events = PrivacyTimeline.diff(before, current)
        assertEquals(2, events.size)
        assertEquals(setOf(OpsEventKind.GONE, OpsEventKind.APPEARED), events.map { it.kind }.toSet())
    }

    @Test
    fun `采集命令序列与 QUERY_OPS 对齐且经注入门禁`() {
        val commands = PrivacyTimeline.collectCommands()
        assertEquals(SensitiveOpsCommands.QUERY_OPS.size, commands.size)
        // 每条命令都经 requireSafeToken（op 名是白名单 token），形态固定。
        commands.forEach { c ->
            assertTrue(c.startsWith("appops query-op "))
        }
        assertEquals("appops query-op CAMERA", commands[0])
        // 注入门禁：非法 op 名就地抛（fail-closed），不进 shell。
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            SensitiveOpsCommands.queryOp("CAMERA; rm -rf")
        }
    }

    @Test
    fun `时序容量上限截断到 MAX_EVENTS`() {
        val bulk = (1..250).map { i ->
            OpsEvent(1000L + i, "CAMERA", "pkg$i", OpsEventKind.APPEARED, "bulk")
        }
        PrivacyTimeline.clear()
        PrivacyTimeline.record(bulk)
        assertTrue(PrivacyTimeline.size() <= PrivacyTimeline.MAX_EVENTS)
        assertEquals(PrivacyTimeline.MAX_EVENTS, PrivacyTimeline.size())
        PrivacyTimeline.clear()
        assertEquals(0, PrivacyTimeline.size())
    }
}
