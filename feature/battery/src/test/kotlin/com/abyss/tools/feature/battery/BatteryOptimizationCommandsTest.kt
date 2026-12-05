package com.abyss.tools.feature.battery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 省电优化解析层单测（N-BAT-001 AC-004 / AC-005 / AC-006）—— 纯 JVM。
 *
 * 夹具取自真实 `dumpsys deviceidle whitelist` 输出形态（CSV 三元组为主，
 * 分组列表为辅），以及 `dumpsys deviceidle` / `am get-standby-bucket` 的
 * 典型输出。坏输出一律断言 null —— 解析层不许把「读不到」伪装成「没有」。
 */
class BatteryOptimizationCommandsTest {

    // ── Doze 白名单：CSV 形态（主流）────────────────────────────────

    private val whitelistCsv = """
        system-excidle,com.android.providers.downloads,10020
        system-excidle,com.android.shell,2000
        system,com.android.shell,2000
        user,io.appium.settings,10157
        user,com.abyss.tools,10234
    """.trimIndent()

    @Test
    fun `CSV 白名单解析分组与 UID`() {
        val list = DeviceIdleCommands.parseWhitelist(whitelistCsv)!!
        assertEquals(4, list.size)
        // 同一包跨组：保留更强豁免（system-excidle）
        assertEquals(DozeGroup.SYSTEM_EXCIDLE, list.groupOf("com.android.shell"))
        assertEquals(2000, list.entries.first { it.packageName == "com.android.shell" }.uid)
        assertEquals(DozeGroup.USER, list.groupOf("com.abyss.tools"))
        assertEquals(2, list.userEntries.size)
        // 排序：分组优先级（system-excidle → system → user）
        assertEquals("com.android.providers.downloads", list.entries.first().packageName)
    }

    // ── Doze 白名单：分组列表形态（部分 ROM）────────────────────────

    private val whitelistGrouped = """
        System whitelist (size=1)
          com.android.phone (10143)
        User whitelist (size=1)
          user
            com.android.cts.verifier (10134)
    """.trimIndent()

    @Test
    fun `分组列表白名单解析`() {
        val list = DeviceIdleCommands.parseWhitelist(whitelistGrouped)!!
        assertEquals(2, list.size)
        assertEquals(DozeGroup.SYSTEM, list.groupOf("com.android.phone"))
        assertEquals(10143, list.entries.first { it.packageName == "com.android.phone" }.uid)
        assertEquals(DozeGroup.USER, list.groupOf("com.android.cts.verifier"))
        assertEquals(10134, list.entries.first { it.packageName == "com.android.cts.verifier" }.uid)
    }

    @Test
    fun `白名单空输出与拒绝输出返回 null`() {
        assertNull(DeviceIdleCommands.parseWhitelist(""))
        assertNull(DeviceIdleCommands.parseWhitelist("Unknown command: whitelist"))
        assertNull(DeviceIdleCommands.parseWhitelist("Permission Denial: not allowed"))
    }

    @Test
    fun `白名单写入命令经包名门禁`() {
        assertEquals(
            "dumpsys deviceidle whitelist +com.foo",
            DeviceIdleCommands.addToWhitelist("com.foo"),
        )
        assertEquals(
            "dumpsys deviceidle whitelist -com.foo",
            DeviceIdleCommands.removeFromWhitelist("com.foo"),
        )
        assertThrows(IllegalArgumentException::class.java) {
            DeviceIdleCommands.addToWhitelist("com.foo; rm -rf /")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DeviceIdleCommands.removeFromWhitelist("-com.foo")
        }
    }

    // ── Doze 状态机 ────────────────────────────────────────────────

    private val deviceIdleDump = """
        Settings:
          mEnabled=true
          mState=IDLE
          mLightState=INACTIVE
          mCharging=false
          mScreenOn=false
    """.trimIndent()

    @Test
    fun `Doze 状态解析与深睡判定`() {
        val state = DeviceIdleCommands.parseState(deviceIdleDump)!!
        assertEquals(true, state.enabled)
        assertEquals("IDLE", state.state)
        assertEquals("INACTIVE", state.lightState)
        assertTrue(state.isDeepIdle)
        assertEquals(true, state.canEnterIdleNow)
    }

    @Test
    fun `Doze 状态缺字段不猜`() {
        val partial = DeviceIdleCommands.parseState("  mState=ACTIVE")!!
        assertNull(partial.enabled)
        assertNull(partial.charging)
        assertNull(partial.canEnterIdleNow)
        assertFalse(partial.isDeepIdle)
        assertNull(DeviceIdleCommands.parseState(""))
    }

    // ── 待机桶 ────────────────────────────────────────────────────

    @Test
    fun `待机桶数值与档位名双向解析`() {
        assertEquals(StandbyBucket.ACTIVE, StandbyBucketCommands.parse("10"))
        assertEquals(StandbyBucket.WORKING_SET, StandbyBucketCommands.parse("20"))
        assertEquals(StandbyBucket.RESTRICTED, StandbyBucketCommands.parse("45\n"))
        assertEquals(StandbyBucket.NEVER, StandbyBucketCommands.parse("50"))
        assertEquals(StandbyBucket.RARE, StandbyBucketCommands.parse("rare"))
    }

    @Test
    fun `待机桶坏输出返回 null`() {
        assertNull(StandbyBucketCommands.parse(""))
        assertNull(StandbyBucketCommands.parse("Error: package not found"))
        assertNull(StandbyBucketCommands.parse("java.lang.IllegalArgumentException"))
        // 未登记数值（如 5 = EXEMPTED）不映射成最近似的桶
        assertNull(StandbyBucketCommands.parse("5"))
    }

    @Test
    fun `待机桶命令经包名门禁`() {
        assertEquals("am get-standby-bucket com.foo", StandbyBucketCommands.get("com.foo"))
        assertEquals(
            "am set-standby-bucket com.foo rare",
            StandbyBucketCommands.set("com.foo", StandbyBucket.RARE),
        )
        assertEquals(
            "am set-standby-bucket com.foo working_set",
            StandbyBucketCommands.set("com.foo", StandbyBucket.WORKING_SET),
        )
        assertThrows(IllegalArgumentException::class.java) {
            StandbyBucketCommands.set("com.foo && reboot", StandbyBucket.RARE)
        }
    }

    // ── 诊断建议（纯函数）─────────────────────────────────────────

    private fun estimate(
        apps: List<PowerRow>,
        system: List<PowerRow> = emptyList(),
        drain: Double? = null,
    ): PowerEstimate = PowerEstimate(
        capacityMah = 5000.0,
        computedDrainMah = drain,
        apps = apps,
        system = system,
    )

    @Test
    fun `白名单耗电大户给出移出建议`() {
        val est = estimate(
            apps = listOf(
                PowerRow(owner = "u0a12", mah = 120.0, uid = 10012),
                PowerRow(owner = "u0a13", mah = 40.0, uid = 10013),
            ),
            drain = 300.0,
        )
        val whitelist = DeviceIdleCommands.parseWhitelist("user,com.heavy,10012")!!
        val tips = BatteryOptimizer.tips(est, whitelist, mapOf(10012 to listOf("com.heavy")))
        assertTrue(tips.any { it.packageName == "com.heavy" })
    }

    @Test
    fun `白名单过宽与系统分量占比提示`() {
        val est = estimate(
            apps = listOf(PowerRow(owner = "u0a12", mah = 10.0, uid = 10012)),
            system = listOf(
                PowerRow(owner = "Screen", mah = 150.0),
                PowerRow(owner = "Wifi", mah = 60.0),
            ),
            drain = 300.0,
        )
        val many = (1..9).joinToString("\n") { "user,com.tool$it,${10100 + it}" }
        val whitelist = DeviceIdleCommands.parseWhitelist(many)!!
        val tips = BatteryOptimizer.tips(est, whitelist, mapOf(10012 to listOf("com.one")))
        assertTrue(tips.any { it.title.contains("系统分量") })
        assertTrue(tips.any { it.title.contains("白名单过宽") })
        assertTrue(tips.filter { it.packageName == null }.size >= 2)
    }

    @Test
    fun `无异常时给出兜底建议而不是空列表`() {
        val est = estimate(
            apps = listOf(PowerRow(owner = "u0a12", mah = 1.0, uid = 10012)),
            drain = 300.0,
        )
        val whitelist = DeviceIdleCommands.parseWhitelist("user,com.other,10500")!!
        val tips = BatteryOptimizer.tips(est, whitelist, mapOf(10012 to listOf("com.one")))
        assertTrue(tips.isNotEmpty())
        assertEquals("已受限的耗电应用", tips.first().title)
    }
}