package com.abyss.tools.feature.syspower

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * N-DO-001 目录不变量（纯 JVM）：风险 → 确认策略一致性、门槛三态判定、
 * 撤销链闭环、毁灭性动作双保险（DESTRUCTIVE + TYPED + 不可撤销）。
 */
class DeviceAdminCatalogTest {

    private val active = DeviceAdminIdentity(adminActive = true, deviceOwner = false)
    private val owner = DeviceAdminIdentity(adminActive = true, deviceOwner = true)
    private val inactive = DeviceAdminIdentity(adminActive = false, deviceOwner = false)

    @Test
    fun wipeDataIsDestructiveTypedAndIrreversible() {
        val wipe = DeviceAdminCatalog.describe(DevicePolicyOp.WipeData)
        assertEquals(PolicyRisk.DESTRUCTIVE, wipe.risk)
        assertEquals(ConfirmPolicy.TYPED, wipe.confirm)
        assertFalse(wipe.reversible)
        assertNull(wipe.undo)
    }

    @Test
    fun deviceOwnerActionsAreHighRisk() {
        DeviceAdminCatalog.actions
            .filter { it.requirement == PolicyRequirement.DEVICE_OWNER }
            .forEach { assertEquals(PolicyRisk.HIGH, it.risk) }
    }

    @Test
    fun confirmPolicyMatchesRiskLevel() {
        DeviceAdminCatalog.actions.forEach { action ->
            when (action.risk) {
                PolicyRisk.LOW -> assertEquals(ConfirmPolicy.NONE, action.confirm)
                PolicyRisk.MEDIUM -> assertTrue(action.confirm != ConfirmPolicy.NONE)
                PolicyRisk.HIGH -> assertEquals(ConfirmPolicy.CONFIRM, action.confirm)
                PolicyRisk.DESTRUCTIVE -> assertEquals(ConfirmPolicy.TYPED, action.confirm)
            }
        }
    }

    @Test
    fun reversibleActionsCarryUndoAndViceVersa() {
        DeviceAdminCatalog.actions.forEach { action ->
            if (action.reversible) assertNotNull(action.undo) else assertNull(action.undo)
        }
    }

    @Test
    fun everyActionHasTitleAndSummary() {
        DeviceAdminCatalog.actions.forEach { action ->
            assertTrue(action.title.isNotBlank())
            assertTrue(action.summary.isNotBlank())
        }
    }

    @Test
    fun catalogTitlesAreUnique() {
        val titles = DeviceAdminCatalog.actions.map { it.title }
        assertEquals(titles.size, titles.toSet().size)
    }

    @Test
    fun undoInvertsToggleState() {
        val cameraOff = DeviceAdminCatalog.describe(DevicePolicyOp.SetCameraDisabled(disabled = true))
        assertEquals(DevicePolicyOp.SetCameraDisabled(disabled = false), cameraOff.undo)

        val cameraOn = DeviceAdminCatalog.describe(DevicePolicyOp.SetCameraDisabled(disabled = false))
        assertEquals(DevicePolicyOp.SetCameraDisabled(disabled = true), cameraOn.undo)
    }

    @Test
    fun fr003UnactivatedEverythingUnusableWithGuide() {
        DeviceAdminCatalog.actions.forEach { action ->
            assertFalse(DeviceAdminCatalog.usable(action, inactive, sdkInt = 36))
            assertTrue(DeviceAdminCatalog.blockedReason(action, inactive, sdkInt = 36).isNotEmpty())
        }
    }

    @Test
    fun adminActiveUnlocksAdminGatedActionsOnly() {
        DeviceAdminCatalog.actions.forEach { action ->
            val expected = action.requirement == PolicyRequirement.ADMIN_ACTIVE &&
                action.minApi <= 36
            assertEquals(expected, DeviceAdminCatalog.usable(action, active, sdkInt = 36))
        }
    }

    @Test
    fun deviceOwnerActionsNeedOwnerEvenWhenAdminActive() {
        DeviceAdminCatalog.actions
            .filter { it.requirement == PolicyRequirement.DEVICE_OWNER }
            .forEach { action ->
                assertFalse(DeviceAdminCatalog.usable(action, active, sdkInt = 36))
                assertTrue(DeviceAdminCatalog.usable(action, owner, sdkInt = 36))
            }
    }

    @Test
    fun statusBarDisabledNeedsApi34() {
        val statusBar = DeviceAdminCatalog.actions.first { it.op == DevicePolicyOp.SetStatusBarDisabled(disabled = true) }
        assertEquals(34, statusBar.minApi)
        assertFalse(DeviceAdminCatalog.usable(statusBar, owner, sdkInt = 33))
        assertTrue(
            DeviceAdminCatalog.blockedReason(statusBar, owner, sdkInt = 33).contains("Android 14"),
        )
        assertTrue(DeviceAdminCatalog.usable(statusBar, owner, sdkInt = 34))
    }

    @Test
    fun removeActiveAdminIsAdminGated() {
        val remove = DeviceAdminCatalog.describe(DevicePolicyOp.RemoveActiveAdmin)
        assertEquals(PolicyRequirement.ADMIN_ACTIVE, remove.requirement)
        assertTrue(DeviceAdminCatalog.usable(remove, active, sdkInt = 26))
    }

    @Test
    fun journalRecordsAndUndoAtRemovesExactEntry() {
        val journal = DeviceAdminJournal()
        journal.record("禁用相机", DevicePolicyOp.SetCameraDisabled(true), DevicePolicyOp.SetCameraDisabled(false))
        journal.record("立即锁屏", DevicePolicyOp.LockNow, null)
        journal.record("禁用截屏", DevicePolicyOp.SetScreenCaptureDisabled(true), DevicePolicyOp.SetScreenCaptureDisabled(false))
        assertEquals(3, journal.entries().size)

        val undo = journal.undoAt(1)
        assertNull(undo) // 不可撤销条目 → null（且已移除）
        assertEquals(2, journal.entries().size)

        val cameraUndo = journal.undoAt(0)
        assertEquals(DevicePolicyOp.SetCameraDisabled(false), cameraUndo)
        assertEquals(1, journal.entries().size)
        assertEquals("禁用截屏", journal.entries().first().title)
    }

    @Test
    fun typedPhraseIsStable() {
        assertEquals("清除", DeviceAdminCatalog.TYPED_PHRASE)
    }
}
