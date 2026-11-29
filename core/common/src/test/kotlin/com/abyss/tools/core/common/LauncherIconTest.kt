package com.abyss.tools.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LauncherIcon fail-closed 解析测试（纯 JVM，FEAT-036 AC-003）。
 */
class LauncherIconTest {

    @Test
    fun `from null 回退 GIRL（键缺失即默认主图标）`() {
        assertEquals(LauncherIcon.GIRL, LauncherIcon.from(null))
        assertEquals(LauncherIcon.GIRL, LauncherIcon.DEFAULT)
    }

    @Test
    fun `from 空串 回退 GIRL`() {
        assertEquals(LauncherIcon.GIRL, LauncherIcon.from(""))
    }

    @Test
    fun `from 未知值 回退 GIRL（fail-closed 不抛）`() {
        assertEquals(LauncherIcon.GIRL, LauncherIcon.from("bogus"))
        assertEquals(LauncherIcon.GIRL, LauncherIcon.from("GIRL"))
    }

    @Test
    fun `from 五档精确命中`() {
        assertEquals(LauncherIcon.GIRL, LauncherIcon.from("girl"))
        assertEquals(LauncherIcon.BOY, LauncherIcon.from("boy"))
        assertEquals(LauncherIcon.CYAN, LauncherIcon.from("cyan"))
        assertEquals(LauncherIcon.RED, LauncherIcon.from("red"))
        assertEquals(LauncherIcon.BLUE, LauncherIcon.from("blue"))
    }

    @Test
    fun `storageValue 与 aliasComponent 两两唯一（manifest 别名不可撞）`() {
        val values = LauncherIcon.entries.map { it.storageValue }
        val aliases = LauncherIcon.entries.map { it.aliasComponent }
        assertEquals(values.size, values.toSet().size)
        assertEquals(aliases.size, aliases.toSet().size)
        assertTrue(LauncherIcon.entries.all { it.aliasComponent.startsWith("Launcher") })
    }
}
