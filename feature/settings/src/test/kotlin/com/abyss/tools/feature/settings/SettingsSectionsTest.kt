package com.abyss.tools.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置分区注册表契约（FEAT-035）：id 是返回栈序列化 token 的一部分
 * （`settings:<sectionId>`），AbyssRoot restore 处按本表 fail-closed 丢弃。
 */
class SettingsSectionsTest {

    @Test
    fun `四个分区 id 稳定且入口卡齐备`() {
        assertEquals(4, SettingsSections.ALL.size)
        assertEquals(
            listOf("permission", "appearance", "update", "about"),
            SettingsSections.ALL.map { it.id },
        )
    }

    @Test
    fun `byId 命中与未知 id fail-closed`() {
        assertNotNull(SettingsSections.byId("appearance"))
        assertNull(SettingsSections.byId("bogus"))
        assertNull(SettingsSections.byId(""))
    }

    @Test
    fun `入口卡文案与图标键非空`() {
        SettingsSections.ALL.forEach { entry ->
            assertTrue(entry.title.isNotBlank())
            assertTrue(entry.summary.isNotBlank())
            assertTrue(entry.iconKey.isNotBlank())
        }
    }
}
