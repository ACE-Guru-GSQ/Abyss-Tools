package com.abyss.tools.core.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NB-SH-001 回归：六种授权前置状态各自有确定的人话提示与自愈动作。
 * 纯 JVM，不依赖 Shizuku AAR / Android 运行时。
 */
class ShizukuPermissionGuideTest {

    @Test
    fun `every outcome has a non blank actionable message`() {
        ShizukuPermissionOutcome.entries.forEach { outcome ->
            val message = ShizukuPermissionGuide.message(outcome)
            assertTrue("${outcome.name} 缺少提示文案", message.isNotBlank())
            assertTrue("${outcome.name} 文案未给出动作", message.length >= 10)
        }
    }

    @Test
    fun `binder unavailable denied permanently and failed all open the manager`() {
        listOf(
            ShizukuPermissionOutcome.BINDER_UNAVAILABLE,
            ShizukuPermissionOutcome.DENIED_PERMANENTLY,
            ShizukuPermissionOutcome.FAILED,
        ).forEach { outcome ->
            assertTrue("${outcome.name} 应引导去管理器", ShizukuPermissionGuide.openManager(outcome))
            assertFalse(
                "${outcome.name} 不应误导去下载页",
                ShizukuPermissionGuide.openDownloadPage(outcome),
            )
        }
    }

    @Test
    fun `legacy server goes to download page instead of manager`() {
        val outcome = ShizukuPermissionOutcome.LEGACY_SERVER
        assertTrue(ShizukuPermissionGuide.openDownloadPage(outcome))
        assertFalse(ShizukuPermissionGuide.openManager(outcome))
        assertTrue(ShizukuPermissionGuide.message(outcome).contains("13.x"))
    }

    @Test
    fun `only submitted and already granted count as delivered`() {
        val delivered = listOf(
            ShizukuPermissionOutcome.SUBMITTED,
            ShizukuPermissionOutcome.ALREADY_GRANTED,
        )
        delivered.forEach { assertTrue(ShizukuPermissionGuide.isDelivered(it)) }
        ShizukuPermissionOutcome.entries.minus(delivered).forEach {
            assertFalse("${it.name} 不应算已交付", ShizukuPermissionGuide.isDelivered(it))
        }
    }

    @Test
    fun `submitted message asks user to confirm the dialog`() {
        assertEquals(
            "已向 Shizuku 发起授权请求，请在弹出的对话框中点「允许」",
            ShizukuPermissionGuide.message(ShizukuPermissionOutcome.SUBMITTED),
        )
    }
}
