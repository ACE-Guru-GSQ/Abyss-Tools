package com.abyss.tools.feature.disguise

import com.abyss.tools.core.designsystem.component.EffectBadgeTone
import com.abyss.tools.core.shell.ActionError
import com.abyss.tools.core.shell.EffectScope
import com.abyss.tools.core.shell.EffectState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 生效态 → UI 映射单测（SHL-009）：徽章语气与反馈文案的纯映射规则 ——
 * Applied 之外一律不得映射为绿色「已生效」语气。
 */
class VerifiedEffectUiTest {

    private val scope = EffectScope(
        target = "测试目标",
        visibleTo = "测试可见",
        invalidatedBy = setOf("重启"),
        needsGuard = false,
        honestLabel = "测试标注",
    )

    @Test
    fun `四态徽章语气映射（APPLIED 之外无绿色语义）`() {
        assertEquals(EffectBadgeTone.APPLIED, buildApplied().badgeTone())
        assertEquals(
            EffectBadgeTone.REVERTED,
            EffectState.Reverted("系统未接受", "耗时 1ms", scope).badgeTone(),
        )
        assertEquals(
            EffectBadgeTone.BLOCKED,
            EffectState.Blocked(ActionError("E_APPLY", "命令下发失败"), scope).badgeTone(),
        )
        assertEquals(
            EffectBadgeTone.PROFILE_ONLY,
            EffectState.ProfileOnly("档案已导出", scope).badgeTone(),
        )
    }

    @Test
    fun `Applied 无失败文案（成功文案由页面按上下文组织）`() {
        assertNull(buildApplied().failureHeadline())
        assertNull(buildApplied().failureDetail())
    }

    @Test
    fun `Reverted 反馈取人话 reason 细节取 raw`() {
        val state = EffectState.Reverted("系统未接受本次变更，已自动回滚", "耗时 1500ms", scope)
        assertEquals("系统未接受本次变更，已自动回滚", state.failureHeadline())
        assertEquals("耗时 1500ms", state.failureDetail())
    }

    @Test
    fun `Blocked 反馈取人话 humanMessage 细节取 technicalDetail`() {
        val state = EffectState.Blocked(
            ActionError("E_APPLY", "命令下发失败（Shizuku 未就绪或系统拒绝），详见诊断中心", "Shizuku binder 未连接"),
            scope,
        )
        assertEquals("命令下发失败（Shizuku 未就绪或系统拒绝），详见诊断中心", state.failureHeadline())
        assertEquals("Shizuku binder 未连接", state.failureDetail())
    }

    @Test
    fun `ProfileOnly 反馈取 note 且不带技术细节`() {
        val state = EffectState.ProfileOnly("档案已导出（仅档案，无 Hook 消费方）", scope)
        assertEquals("档案已导出（仅档案，无 Hook 消费方）", state.failureHeadline())
        assertNull(state.failureDetail())
    }

    @Test
    fun `断言时刻格式化为时分秒三段`() {
        val text = formatVerifiedAt(0L)
        assertTrue("应形如 HH:mm:ss：$text", Regex("^\\d{2}:\\d{2}:\\d{2}$").matches(text))
    }

    private fun buildApplied() = EffectState.Applied("value", 0L, scope)
}
