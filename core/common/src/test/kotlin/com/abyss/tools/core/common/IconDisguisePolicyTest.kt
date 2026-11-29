package com.abyss.tools.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * N-ICON-001 场景化自动切换策略（纯 JVM）：解析 fail-closed、round-trip、
 * effectiveIcon 判定表。
 */
class IconDisguisePolicyTest {

    @Test
    fun parseNullAndBlankGiveEmptySet() {
        assertEquals(emptySet<String>(), IconDisguisePolicy.parsePackages(null))
        assertEquals(emptySet<String>(), IconDisguisePolicy.parsePackages(""))
        assertEquals(emptySet<String>(), IconDisguisePolicy.parsePackages("   "))
    }

    @Test
    fun parseTrimsDedupesAndDropsIllegalTokens() {
        val parsed = IconDisguisePolicy.parsePackages(" com.tencent.mm ,com.tencent.mm,,1bad-name")
        // “1bad-name”数字开头且含连字符 → 整 token 丢弃；重复包名去重
        assertEquals(setOf("com.tencent.mm"), parsed)
    }

    @Test
    fun parseRejectsBadStartCharacter() {
        // 包名须字母开头：".leading" / "1abc" 等非法 token 整个丢弃
        assertEquals(emptySet<String>(), IconDisguisePolicy.parsePackages(".leading,1abc"))
        assertEquals(setOf("com.good.one"), IconDisguisePolicy.parsePackages("com.good.one,9x"))
    }

    @Test
    fun packagesStorageRoundTrip() {
        val policy = IconDisguisePolicy(
            enabled = true,
            triggerPackages = setOf("com.tencent.mm", "com.eg.Alipay"),
            targetIcon = LauncherIcon.BLUE,
        )
        val reParsed = IconDisguisePolicy.parsePackages(policy.packagesStorageValue())
        assertEquals(policy.triggerPackages, reParsed)
    }

    @Test
    fun storageValueIsSortedForStableRoundTrip() {
        val policy = IconDisguisePolicy(triggerPackages = setOf("b.a", "a.b", "c.c"))
        assertEquals("a.b,b.a,c.c", policy.packagesStorageValue())
    }

    @Test
    fun disabledPolicyNeverSwitches() {
        val policy = IconDisguisePolicy(
            enabled = false,
            triggerPackages = setOf("com.tencent.mm"),
            targetIcon = LauncherIcon.RED,
        )
        assertEquals(
            LauncherIcon.CYAN,
            policy.effectiveIcon("com.tencent.mm", preferred = LauncherIcon.CYAN),
        )
    }

    @Test
    fun noTriggersNeverSwitches() {
        val policy = IconDisguisePolicy(
            enabled = true,
            triggerPackages = emptySet(),
            targetIcon = LauncherIcon.RED,
        )
        assertEquals(
            LauncherIcon.GIRL,
            policy.effectiveIcon("com.tencent.mm", preferred = LauncherIcon.GIRL),
        )
    }

    @Test
    fun triggerHitYieldsTarget() {
        val policy = IconDisguisePolicy(
            enabled = true,
            triggerPackages = setOf("com.tencent.mm", "com.eg.Alipay"),
            targetIcon = LauncherIcon.BLUE,
        )
        assertEquals(LauncherIcon.BLUE, policy.effectiveIcon("com.tencent.mm", preferred = LauncherIcon.GIRL))
        assertEquals(LauncherIcon.BLUE, policy.effectiveIcon("com.eg.Alipay", preferred = LauncherIcon.GIRL))
    }

    @Test
    fun missOrNullForegroundYieldsPreferred() {
        val policy = IconDisguisePolicy(
            enabled = true,
            triggerPackages = setOf("com.tencent.mm"),
            targetIcon = LauncherIcon.BLUE,
        )
        assertEquals(LauncherIcon.GIRL, policy.effectiveIcon("com.other.app", preferred = LauncherIcon.GIRL))
        assertEquals(LauncherIcon.GIRL, policy.effectiveIcon(null, preferred = LauncherIcon.GIRL))
    }

    @Test
    fun defaultPolicyIsInert() {
        val policy = IconDisguisePolicy()
        assertTrue(!policy.enabled)
        assertEquals(emptySet<String>(), policy.triggerPackages)
        assertEquals(LauncherIcon.BLUE, policy.targetIcon)
        assertEquals(LauncherIcon.GIRL, policy.effectiveIcon("anything", preferred = LauncherIcon.GIRL))
    }
}
