package com.abyss.tools.core.shell

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * VerifiedShellActions 断言工厂单测（SHL-009，方案 A.4 表逐行覆盖）：
 * 伪造网关按命令回放 stdout，断言每条动作的 读回一致 / 不一致回滚 / 下发失败
 * 三条路径。伪造网关纪律：未知命令抛 AssertionError（回放表必须穷尽），
 * 防止「命令拼错仍绿」。
 */
class VerifiedShellActionsTest {

    /** 命令回放表：精确命令优先，其次前缀匹配 → 响应（stdout）。 */
    private class FakeGateway(
        private val responses: Map<String, String>,
        private val failingPrefixes: Set<String> = emptySet(),
    ) : ShellGateway {
        val executed = mutableListOf<String>()
        override suspend fun exec(command: String): Result<ShellResult> {
            executed += command
            if (failingPrefixes.any { command.startsWith(it) }) {
                return Result.success(ShellResult(exitCode = 1, stdout = "", stderr = "denied: $command"))
            }
            // 精确匹配优先（防 "dumpsys battery" 前缀吞掉 "dumpsys battery reset"）
            val stdout = responses[command]
                ?: responses.entries.firstOrNull { command.startsWith(it.key) }?.value
                ?: throw AssertionError("回放表缺命令：$command")
            return Result.success(ShellResult(exitCode = 0, stdout = stdout, stderr = ""))
        }
    }

    private val runner = ActionRunner(verifyDelaysMs = listOf(1L, 1L))

    private fun batteryDump(
        level: Int,
        status: Int,
        ac: Boolean,
        usb: Boolean,
        stopped: Boolean = false,
    ): String = buildString {
        append("Current Battery Service state:\n")
        if (stopped) append("  (UPDATES STOPPED -- use 'reset' to restart)\n")
        append("  AC powered: $ac\n")
        append("  USB powered: $usb\n")
        append("  status: $status\n")
        append("  level: $level\n")
    }

    // ── 电量伪装 ─────────────────────────────────────────────────────

    @Test
    fun `电量伪装读回四项全等 → Applied 且读回值即快照`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "dumpsys battery set" to "",
                "dumpsys battery unplug" to "",
                "dumpsys battery" to batteryDump(level = 42, status = 3, ac = false, usb = false, stopped = true),
            ),
        )
        val state = VerifiedShellActions.batterySpoof(
            runner, gateway,
            level = 42, status = BatteryStatus.DISCHARGING,
            unplug = true, acPower = false, usbPower = false,
        )

        assertTrue(state.toString(), state is EffectState.Applied)
        state as EffectState.Applied
        assertEquals(42, state.value.snapshot.level)
        assertTrue(state.value.updatesStopped)
        assertTrue(state.scope.needsGuard)
        // 下发序列：set level → set status → unplug（读回在延迟后发生）
        assertTrue(gateway.executed.take(3).all { it.startsWith("dumpsys battery") })
    }

    @Test
    fun `电量伪装读回不一致（ROM 回写）→ 自动 reset 回滚`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "dumpsys battery set" to "",
                "dumpsys battery unplug" to "",
                // 读回永远是真实值 87（伪装 42 被 ROM 秒级回写）
                "dumpsys battery" to batteryDump(level = 87, status = 2, ac = true, usb = false),
                "dumpsys battery reset" to "",
            ),
        )
        val state = VerifiedShellActions.batterySpoof(
            runner, gateway,
            level = 42, status = BatteryStatus.DISCHARGING,
            unplug = true, acPower = false, usbPower = false,
        )

        assertTrue(state is EffectState.Reverted)
        assertTrue((state as EffectState.Reverted).reason.contains("已自动回滚"))
        assertTrue("回滚必须发 reset", gateway.executed.any { it == "dumpsys battery reset" })
    }

    @Test
    fun `电量恢复读回更新流已重启（UPDATES STOPPED 消失）→ Applied`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "dumpsys battery reset" to "",
                "dumpsys battery" to batteryDump(level = 87, status = 2, ac = true, usb = false),
            ),
        )
        val state = VerifiedShellActions.batteryReset(runner, gateway)

        assertTrue(state.toString(), state is EffectState.Applied)
        assertFalse((state as EffectState.Applied).value.updatesStopped)
    }

    @Test
    fun `电量恢复读回仍是伪装态 → Reverted`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "dumpsys battery reset" to "",
                "dumpsys battery" to batteryDump(level = 42, status = 3, ac = false, usb = false, stopped = true),
            ),
        )
        val state = VerifiedShellActions.batteryReset(runner, gateway)

        assertTrue(state.toString(), state is EffectState.Reverted)
    }

    // ── batteryMatchesExpected 纯函数（fail-closed 语义）──────────────

    @Test
    fun `读回不到 level 或 status 一律判不一致（绝不猜）`() {
        val snapshot = BatterySnapshot(level = null, status = null, powered = null)
        assertFalse(
            VerifiedShellActions.batteryMatchesExpected(
                snapshot, 42, BatteryStatus.DISCHARGING, unplug = true, acPower = false, usbPower = false,
            ),
        )
    }

    @Test
    fun `unplug 语义 任何可读电源行在供即不一致`() {
        val snapshot = BatterySnapshot(
            level = 42, status = BatteryStatus.DISCHARGING,
            powered = true, acPowered = true, usbPowered = null,
        )
        assertFalse(
            VerifiedShellActions.batteryMatchesExpected(
                snapshot, 42, BatteryStatus.DISCHARGING, unplug = true, acPower = false, usbPower = false,
            ),
        )
    }

    @Test
    fun `老内核电源行缺失不参与断言（null 字段不判失败）`() {
        val snapshot = BatterySnapshot(level = 42, status = BatteryStatus.DISCHARGING, powered = null)
        assertTrue(
            VerifiedShellActions.batteryMatchesExpected(
                snapshot, 42, BatteryStatus.DISCHARGING, unplug = false, acPower = true, usbPower = true,
            ),
        )
    }

    @Test
    fun `充电源可读时必须全等`() {
        val snapshot = BatterySnapshot(
            level = 42, status = BatteryStatus.CHARGING,
            powered = true, acPowered = false, usbPowered = true,
        )
        assertFalse(
            VerifiedShellActions.batteryMatchesExpected(
                snapshot, 42, BatteryStatus.CHARGING, unplug = false, acPower = true, usbPower = true,
            ),
        )
        assertTrue(
            VerifiedShellActions.batteryMatchesExpected(
                snapshot, 42, BatteryStatus.CHARGING, unplug = false, acPower = false, usbPower = true,
            ),
        )
    }

    // ── 设备名 / 蓝牙名 ──────────────────────────────────────────────

    @Test
    fun `设备名写入读回逐字相等 → Applied`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "settings get global device_name" to "Pixel 10 Pro",
                "settings put global device_name" to "",
            ),
        )
        val state = VerifiedShellActions.deviceName(runner, gateway, "Pixel 10 Pro")

        assertTrue(state.toString(), state is EffectState.Applied)
        assertEquals("Pixel 10 Pro", (state as EffectState.Applied).value)
    }

    @Test
    fun `设备名读回不一致 → 回滚恢复下发前原值`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                // 首读（构造期取 previous）与读回都返回旧值：伪装写入被 ROM 拒
                "settings get global device_name" to "旧设备名",
                "settings put global device_name" to "",
            ),
        )
        val state = VerifiedShellActions.deviceName(runner, gateway, "新设备名")

        assertTrue(state.toString(), state is EffectState.Reverted)
        // 回滚：previous 非空 → 重新写回旧值（而非删除）
        assertTrue(
            gateway.executed.any { it.startsWith("settings put global device_name") },
        )
    }

    @Test
    fun `设备名此前未设且回滚走删除通道`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "settings get global device_name" to "null",
                "settings put global device_name" to "",
                "settings delete global device_name" to "",
            ),
        )
        val state = VerifiedShellActions.deviceName(runner, gateway, "新设备名")

        assertTrue(state.toString(), state is EffectState.Reverted)
        assertTrue(
            "回滚未设项应走 settings delete",
            gateway.executed.any { it == "settings delete global device_name" },
        )
    }

    @Test
    fun `设备名恢复 此前未设 → 无事可做且读回未设即 Applied`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "settings get global device_name" to "null",
            ),
        )
        val state = VerifiedShellActions.deviceNameReset(runner, gateway)

        assertTrue(state.toString(), state is EffectState.Applied)
        assertEquals("null", (state as EffectState.Applied).value)
        // 此前未设：只发两次读（构造期首读 + 读回断言），无删除 / 写入
        assertEquals(
            listOf("settings get global device_name", "settings get global device_name"),
            gateway.executed,
        )
    }

    @Test
    fun `设备名恢复 删除生效读回变为未设 → Applied`() = runTest {
        // 动态网关：首读（构造期 previous）返回旧名，删除后读回未设
        var deviceName: String? = "旧设备名"
        val gateway = object : ShellGateway {
            override suspend fun exec(command: String): Result<ShellResult> {
                val stdout = when {
                    command == "settings get global device_name" -> deviceName ?: "null"
                    command == "settings delete global device_name" -> {
                        deviceName = null
                        ""
                    }

                    else -> ""
                }
                return Result.success(ShellResult(exitCode = 0, stdout = stdout, stderr = ""))
            }
        }
        val state = VerifiedShellActions.deviceNameReset(runner, gateway)

        assertTrue(state.toString(), state is EffectState.Applied)
        assertEquals("null", (state as EffectState.Applied).value)
    }

    @Test
    fun `设备名恢复 删除被拒读回仍为原值 → Reverted 且回滚写回原值`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "settings get global device_name" to "旧设备名",
                "settings delete global device_name" to "",
                "settings put global device_name" to "",
            ),
        )
        val state = VerifiedShellActions.deviceNameReset(runner, gateway)

        assertTrue(state.toString(), state is EffectState.Reverted)
        // 回滚：恢复旧名（而非删除）
        assertTrue(
            gateway.executed.any { it.startsWith("settings put global device_name") },
        )
    }

    @Test
    fun `蓝牙名写入读回相等 → Applied`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "settings get secure bluetooth_name" to "Abyss BT",
                "settings put secure bluetooth_name" to "",
            ),
        )
        val state = VerifiedShellActions.bluetoothName(runner, gateway, "Abyss BT")

        assertTrue(state.toString(), state is EffectState.Applied)
        assertEquals("Abyss BT", (state as EffectState.Applied).value)
    }

    @Test
    fun `蓝牙名恢复 删除生效 → Applied`() = runTest {
        var btName: String? = "Abyss BT"
        val gateway = object : ShellGateway {
            override suspend fun exec(command: String): Result<ShellResult> {
                val stdout = when {
                    command == "settings get secure bluetooth_name" -> btName ?: "null"
                    command == "settings delete secure bluetooth_name" -> {
                        btName = null
                        ""
                    }

                    else -> ""
                }
                return Result.success(ShellResult(exitCode = 0, stdout = stdout, stderr = ""))
            }
        }
        val state = VerifiedShellActions.bluetoothNameReset(runner, gateway)

        assertTrue(state.toString(), state is EffectState.Applied)
    }

    // ── 连接性开关 ───────────────────────────────────────────────────

    @Test
    fun `飞行模式开启 读回 1 → Applied 且值等于期望`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "cmd connectivity airplane-mode enable" to "",
                "settings get global airplane_mode_on" to "1",
            ),
        )
        val state = VerifiedShellActions.connectivity(
            runner, gateway, VerifiedShellActions.ConnectivityToggle.AIRPLANE, enable = true,
        )

        assertTrue(state.toString(), state is EffectState.Applied)
        assertEquals(true, (state as EffectState.Applied).value)
    }

    @Test
    fun `Wi-Fi 关闭读回仍为 1 → Reverted 且回滚发反向命令`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "svc wifi disable" to "",
                "svc wifi enable" to "",
                "settings get global wifi_on" to "1",
            ),
        )
        val state = VerifiedShellActions.connectivity(
            runner, gateway, VerifiedShellActions.ConnectivityToggle.WIFI, enable = false,
        )

        assertTrue(state.toString(), state is EffectState.Reverted)
        assertTrue(
            "回滚必须发反向命令",
            gateway.executed.any { it == "svc wifi enable" },
        )
    }

    @Test
    fun `读回 null（ROM 无此设置项）不猜不判成功 → Reverted`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "svc data enable" to "",
                "svc data disable" to "",
                "settings get global mobile_data" to "null",
            ),
        )
        val state = VerifiedShellActions.connectivity(
            runner, gateway, VerifiedShellActions.ConnectivityToggle.MOBILE_DATA, enable = true,
        )

        assertTrue(state.toString(), state is EffectState.Reverted)
    }

    @Test
    fun `飞行模式回退形态 设置项读回一致 → Applied 且诚实标注回退通道`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                // 回退命令是 settings put && am broadcast 复合串，按前缀匹配
                "settings put global airplane_mode_on" to "",
                "settings get global airplane_mode_on" to "1",
            ),
        )
        val state = VerifiedShellActions.connectivityLegacyAirplane(runner, gateway, enable = true)

        assertTrue(state.toString(), state is EffectState.Applied)
        val scope = (state as EffectState.Applied).scope
        assertTrue(scope.honestLabel.contains("回退通道"))
        assertTrue(scope.honestLabel.contains("以系统开关页为准"))
    }

    // ── 下发失败（命令被拒）─────────────────────────────────────────

    @Test
    fun `命令非零退出 → Blocked 且不读回不回滚`() = runTest {
        val gateway = FakeGateway(
            mapOf(
                "settings put global device_name" to "",
                "settings get global device_name" to "whatever",
            ),
            failingPrefixes = setOf("settings put global device_name"),
        )
        val state = VerifiedShellActions.deviceName(runner, gateway, "新名")

        assertTrue(state.toString(), state is EffectState.Blocked)
        assertEquals(ActionRunner.CODE_APPLY_FAILED, (state as EffectState.Blocked).error.code)
        // 只有一次首读（构造 previous），无读回断言、无回滚
        assertEquals(1, gateway.executed.count { it.startsWith("settings get") })
    }

    // ── EffectScope 常量语义（UI 状态行渲染依据）──────────────────────

    @Test
    fun `电量通道需守护 机型档案不把导出当生效`() {
        assertTrue(VerifiedShellActions.BATTERY_SCOPE.needsGuard)
        assertFalse(VerifiedShellActions.DEVICE_NAME_SCOPE.needsGuard)
        assertTrue(VerifiedShellActions.MODEL_PROFILE_SCOPE.honestLabel.contains("仅导出"))
    }
}
