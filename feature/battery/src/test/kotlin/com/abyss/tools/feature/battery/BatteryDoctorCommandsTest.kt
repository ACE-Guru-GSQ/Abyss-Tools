package com.abyss.tools.feature.battery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 电池与性能解析层单测（N-BAT-001 AC 侧）—— 纯 JVM、历史形态夹具。
 */
class BatteryDoctorCommandsTest {

    // ── 耗电估算段（两代形态夹具）──────────────────────────────────

    private val statsNew = """
        Battery History (0% used, 12KB used of 256KB, 123 strings using 1KB):
          Statistics since last charge:
            System_uid: 2h
        Estimated power use (mAh):
            Capacity: 4388, Computed drain: 506
            Uid u0a12: 45.2 ( cpu=40.1 wake=5.1 )
            Uid u0a108: 12.5 ( cpu=12.5 )
            Uid 0: 1.2 ( cpu=0.3 )
            Screen: 100.4 ( screen=100.4 )
            Wifi: 22.1 ( wifi=22.1 )
            Phone standby: 3.1

        Battery History done.
    """.trimIndent()

    private val statsOld = """
        Estimated power use (mAh):
            Capacity: 3000
            Computed drain: 210
            Uid u0a5: 33.3
            Screen: 88.8
    """.trimIndent()

    @Test
    fun `新形态估算段解析应用降序与系统分量`() {
        val est = BatteryStatsCommands.parsePowerEstimate(statsNew)!!
        assertEquals(4388.0, est.capacityMah!!, 0.001)
        assertEquals(506.0, est.computedDrainMah!!, 0.001)
        assertEquals(3, est.apps.size)
        // mah 降序：45.2 → 12.5 → 1.2
        assertEquals("u0a12", est.apps[0].owner)
        assertEquals(45.2, est.apps[0].mah, 0.001)
        assertEquals(10012, est.apps[0].uid)
        assertEquals("u0a108", est.apps[1].owner)
        assertEquals(10108, est.apps[1].uid)
        assertEquals(0, est.apps[2].uid)
        // 系统分量：Screen / Wifi / Phone standby（Capacity 行不计入）
        assertEquals(setOf("Screen", "Wifi", "Phone standby"), est.system.map { it.owner }.toSet())
        assertEquals(100.4, est.system[0].mah, 0.001)
    }

    @Test
    fun `旧形态分离 Capacity 与 Computed 行`() {
        val est = BatteryStatsCommands.parsePowerEstimate(statsOld)!!
        assertEquals(3000.0, est.capacityMah!!, 0.001)
        assertEquals(210.0, est.computedDrainMah!!, 0.001)
        assertEquals(1, est.apps.size)
        assertEquals(10005, est.apps[0].uid)
        assertEquals(listOf("Screen"), est.system.map { it.owner })
        assertEquals(88.8, est.system[0].mah, 0.001)
    }

    @Test
    fun `段缺失返回 null 不猜数字`() {
        assertNull(BatteryStatsCommands.parsePowerEstimate("没有估算段的输出"))
        assertNull(BatteryStatsCommands.parsePowerEstimate(""))
    }

    @Test
    fun `空段只有头没有行返回 null`() {
        assertNull(BatteryStatsCommands.parsePowerEstimate("Estimated power use (mAh):\n\n下一段"))
    }

    @Test
    fun `uid 文本转换与 pm 同源编号`() {
        // u0aN = 10000 + N；u1aN = 100000 + 10000 + N（用户 1）；纯数字原样；名字 uid → null
        val est = BatteryStatsCommands.parsePowerEstimate(
            """
            Estimated power use (mAh):
                Uid u0a153: 1.0
                Uid u1a7: 2.0
                Uid 1000: 3.0
                Uid android: 4.0
            """.trimIndent(),
        )!!
        assertEquals(10153, est.apps.first { it.owner == "u0a153" }.uid)
        assertEquals(110007, est.apps.first { it.owner == "u1a7" }.uid)
        assertEquals(1000, est.apps.first { it.owner == "1000" }.uid)
        assertNull(est.apps.first { it.owner == "android" }.uid)
    }

    // ── UID → 包名反查 ──────────────────────────────────────────────

    @Test
    fun `pm list packages -U 解析与多包同 uid`() {
        val out = """
            package:com.android.shell uid:2000
            package:com.foo uid:10123
            package:com.foo.debug uid:10123
            package:com.bar uid:10124
        """.trimIndent()
        val map = PackageUidIndex.parse(out)
        assertEquals(listOf("com.android.shell"), map[2000])
        assertEquals(setOf("com.foo", "com.foo.debug"), map[10123]!!.toSet())
        assertEquals(3, map.size)
    }

    // ── 系统分区判定（FR-002 收编前置）──────────────────────────────

    @Test
    fun `系统分区路径判定系统应用`() {
        assertTrue(BatteryDoctorCommands.isSystemApp("package:/system/app/Shell/Shell.apk"))
        assertTrue(BatteryDoctorCommands.isSystemApp("package:/product/app/Foo/Foo.apk"))
        assertTrue(BatteryDoctorCommands.isSystemApp("package:/vendor/app/V.apk"))
        assertTrue(BatteryDoctorCommands.isSystemApp("package:/odm/app/O.apk"))
        assertTrue(BatteryDoctorCommands.isSystemApp("package:/apex/com.android.foo/foo.apk"))
        // 数据分区应用：不是系统应用
        assertFalse(BatteryDoctorCommands.isSystemApp("package:/data/app/~~abc==/com.foo-HG==/base.apk"))
        // 未装 / 空输出：按不可收编处理
        assertTrue(BatteryDoctorCommands.isSystemApp(""))
        assertTrue(BatteryDoctorCommands.isSystemApp("No package found"))
    }

    // ── /proc/meminfo ──────────────────────────────────────────────

    @Test
    fun `meminfo 解析与可用占比`() {
        val info = BatteryDoctorCommands.parseMeminfo(
            """
            MemTotal:        8058644 kB
            MemFree:         123456 kB
            MemAvailable:   4234567 kB
            Cached:          999999 kB
            SwapTotal:       999999 kB
            SwapFree:        888888 kB
            """.trimIndent(),
        )!!
        assertEquals(8058644L, info.memTotalKb)
        assertEquals(4234567L, info.memAvailableKb)
        assertEquals(52, info.availablePercent)
        assertEquals(888888L, info.swapFreeKb)
    }

    @Test
    fun `meminfo 缺 MemTotal 返回 null`() {
        assertNull(BatteryDoctorCommands.parseMeminfo("MemFree: 1 kB"))
        assertNull(BatteryDoctorCommands.parseMeminfo(""))
    }

    // ── 命令注入门禁（fail-closed）──────────────────────────────────

    @Test
    fun `收编与拉回命令经注入门禁`() {
        assertEquals("am force-stop com.foo", BatteryDoctorCommands.forceStop("com.foo"))
        assertEquals(
            "monkey -p com.foo -c android.intent.category.LAUNCHER 1",
            BatteryDoctorCommands.restartApp("com.foo"),
        )
        assertEquals("am send-trim-memory com.foo all", BatteryDoctorCommands.trimMemory("com.foo"))
        assertEquals("pm path com.foo", BatteryDoctorCommands.pmPath("com.foo"))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            BatteryDoctorCommands.forceStop("com.foo; rm -rf /")
        }
    }
}
