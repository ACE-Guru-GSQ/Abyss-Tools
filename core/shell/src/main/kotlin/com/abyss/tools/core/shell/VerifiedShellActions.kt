package com.abyss.tools.core.shell

/**
 * 伪装四件套的生效态动作工厂（SHL-009，方案附录 A.4 断言表的代码化）。
 *
 * 每条下发命令都配一条读回命令，经 [ActionRunner] 执行
 * apply → wait → verify → 失败回滚，UI 只消费 [EffectState]：
 *
 * | 动作 | 下发 | 读回断言 | 生效范围 |
 * |---|---|---|---|
 * | 电量伪装/恢复 | dumpsys battery set/unplug/reset | read() 解析快照 + UPDATES STOPPED 标记 | 全系统电池服务值，怕 ROM 回写（可守护） |
 * | 设备名 | settings put global device_name | settings get 逐字相等 | 部分系统界面，**非 Build.MODEL** |
 * | 蓝牙名 | settings put secure bluetooth_name | settings get 逐字相等 | 部分 ROM 的 BT 协议栈 |
 * | 连接性开关 | cmd connectivity / svc data / svc wifi | settings get global 对应 key | 整机真实开关，与快捷设置等价 |
 *
 * 机型档案 L2/L3 导出**没有系统消费方**（Hook 层 N-SBX-001 未落地），
 * 在 UI 侧直接渲染 [EffectState.ProfileOnly]，不走本工厂 —— 档案导出
 * 不是系统动作，没有 verify 可言，这正是 ProfileOnly 存在的意义。
 *
 * 工程纪律：纯 Kotlin 零 Android 依赖；回滚一律「恢复下发前的原值」
 * （设置项读原值后写回 / 未设则删除），电量兜底 reset 官方命令。
 */

/** dumpsys battery 的完整读回（快照 + 伪装态标记）。 */
data class BatteryReadout(
    val snapshot: BatterySnapshot,
    val updatesStopped: Boolean,
) {
    companion object {
        fun parse(dump: String): BatteryReadout =
            BatteryReadout(BatteryCommands.parseSnapshot(dump), BatteryCommands.parseUpdatesStopped(dump))
    }
}

/** apply 内命令失败（非零退出 / 网关异常）→ ActionRunner 判 Blocked。 */
class CommandFailedException(message: String) : IllegalStateException(message)

object VerifiedShellActions {

    // ── 生效范围声明（方案 A.4，UI 状态行直接渲染）──────────────────────

    /** 电量（dumpsys battery 官方测试通道）：全局真实生效，怕 ROM 回写。 */
    val BATTERY_SCOPE = EffectScope(
        target = "系统电池服务（dumpsys battery 官方测试通道）",
        visibleTo = "全系统：任何 App 读 BatteryManager 均得伪装值",
        invalidatedBy = setOf("定制 ROM 回写", "重启", "充电事件"),
        needsGuard = true,
        honestLabel = "全局真实生效 · 怕 ROM 回写，可开「持续保持」守护",
    )

    /** 设备名（Settings.Global.DEVICE_NAME）：部分系统界面，非 Build.MODEL。 */
    val DEVICE_NAME_SCOPE = EffectScope(
        target = "Settings.Global.DEVICE_NAME（系统设备名）",
        visibleTo = "部分系统界面（快速分享 / 投放 / 关于手机）",
        invalidatedBy = setOf("重启", "ROM 重置"),
        needsGuard = false,
        honestLabel = "系统设置项 · 不改 Build.MODEL（第三方 App 读不到）",
    )

    /** 蓝牙名（Settings.Secure.BLUETOOTH_NAME）：多数 ROM 协议栈读取。 */
    val BLUETOOTH_NAME_SCOPE = EffectScope(
        target = "Settings.Secure.BLUETOOTH_NAME（蓝牙显示名）",
        visibleTo = "多数 ROM 的蓝牙协议栈（配对 / 扫描列表）",
        invalidatedBy = setOf("重启", "蓝牙协议栈重启"),
        needsGuard = false,
        honestLabel = "部分 ROM 即刻生效 · 非全部 ROM 同步",
    )

    /** 连接性开关（cmd connectivity / svc）：整机真实开关。 */
    val CONNECTIVITY_SCOPE = EffectScope(
        target = "连接性服务（cmd connectivity / svc 官方通道）",
        visibleTo = "整机网络状态（与系统快捷开关完全等价）",
        invalidatedBy = setOf("OEM 策略回写"),
        needsGuard = false,
        honestLabel = "真实开关 · 与系统快捷设置等价",
    )

    /** 机型档案导出（L2/L3）：仅档案文件，无 Hook 消费方（N-SBX-001 未落地）。 */
    val MODEL_PROFILE_SCOPE = EffectScope(
        target = "本应用私有目录内的档案文件（JSON）",
        visibleTo = "无人 —— 待沙箱 Hook 层（N-SBX-001）消费后才对目标 App 生效",
        invalidatedBy = setOf("档案被删除 / 覆盖"),
        needsGuard = false,
        honestLabel = "仅导出 · 已生成档案 ≠ 已生效",
    )

    // ── 内部执行助手 ───────────────────────────────────────────────────

    /** 命令执行：非零退出 / 网关异常 → 抛 [CommandFailedException]（apply fail-fast）。 */
    private suspend fun execOrThrow(gateway: ShellGateway, command: String) {
        val result = gateway.exec(command).getOrElse { e ->
            throw CommandFailedException("命令执行异常：${e.message ?: e.javaClass.simpleName}")
        }
        if (!result.isSuccess) {
            val output = result.stderr.ifBlank { result.stdout }.trim()
            throw CommandFailedException("命令被拒绝（exit=${result.exitCode}）：$output")
        }
    }

    /**
     * settings get 原始读回（SHL-009）：命令成功 → stdout 去首尾空白（未设时为
     * 字面量 "null"，与「读命令失败」区分开）；命令失败 / 网关异常 → null
     * （读不到 ≠ 未设，给 ActionRunner 重试）。**绝不把未设折成 null** ——
     * verify 契约里 null 只能表示「读不到」，否则删除类动作的成功态会被
     * 误判成读失败而回滚。
     */
    private suspend fun readSettingRaw(gateway: ShellGateway, command: String): String? {
        val result = gateway.exec(command).getOrNull() ?: return null
        if (!result.isSuccess) return null
        return result.stdout.trim()
    }

    /** settings get 未设时的字面输出（Android settings 语义）。 */
    private const val SETTINGS_NULL = "null"

    /** settings get 的 0/1 读取（连接性开关读回）。 */
    private suspend fun readFlagValue(gateway: ShellGateway, command: String): Boolean? {
        val result = gateway.exec(command).getOrNull() ?: return null
        if (!result.isSuccess) return null
        return SignalCommands.parseSettingFlag(result.stdout)
    }

    private suspend fun readBattery(gateway: ShellGateway): BatteryReadout? {
        val result = gateway.exec(BatteryCommands.read()).getOrNull() ?: return null
        if (!result.isSuccess) return null
        return BatteryReadout.parse(result.stdout)
    }

    // ── 电量（伪装 / 恢复）────────────────────────────────────────────

    /**
     * 电量伪装：set level/status +（拔电 或 AC/USB 组合），读回四项全等
     * （[batteryMatchesExpected]），失败自动 `dumpsys battery reset`。
     */
    suspend fun batterySpoof(
        runner: ActionRunner,
        gateway: ShellGateway,
        level: Int,
        status: BatteryStatus,
        unplug: Boolean,
        acPower: Boolean,
        usbPower: Boolean,
    ): EffectState<BatteryReadout> {
        val safeLevel = level.coerceIn(0, 100)
        val action = VerifiedAction(
            id = "disguise.battery-spoof",
            scope = BATTERY_SCOPE,
            apply = {
                execOrThrow(gateway, BatteryCommands.setLevel(safeLevel))
                execOrThrow(gateway, BatteryCommands.setStatus(status))
                if (unplug) {
                    execOrThrow(gateway, BatteryCommands.unplug())
                } else {
                    execOrThrow(gateway, BatteryCommands.setAc(acPower))
                    execOrThrow(gateway, BatteryCommands.setUsb(usbPower))
                }
            },
            verify = { readBattery(gateway) },
            rollback = { gateway.exec(BatteryCommands.reset()) },
            expect = { batteryMatchesExpected(it.snapshot, safeLevel, status, unplug, acPower, usbPower) },
        )
        return runner.run(action)
    }

    /** 恢复真实电量：reset 后读回「更新流已重启」（UPDATES STOPPED 消失）。 */
    suspend fun batteryReset(runner: ActionRunner, gateway: ShellGateway): EffectState<BatteryReadout> {
        val action = VerifiedAction(
            id = "disguise.battery-reset",
            scope = BATTERY_SCOPE,
            apply = { execOrThrow(gateway, BatteryCommands.reset()) },
            verify = { readBattery(gateway) },
            // reset 幂等：回滚再发一次 reset 无害（不存在「半 reset」状态）
            rollback = { gateway.exec(BatteryCommands.reset()) },
            expect = { !it.updatesStopped },
        )
        return runner.run(action)
    }

    /**
     * 电量读回与期望的一致性（纯函数，fail-closed）：
     *  - level / status 严格全等（读不到 = 不一致，绝不猜）；
     *  - 电源行：老内核可能缺失（null）→ 该项不参与断言；可读时必须全等
     *    （unplug 语义 = 任何可读电源行不得在供）。
     */
    fun batteryMatchesExpected(
        snapshot: BatterySnapshot,
        level: Int,
        status: BatteryStatus,
        unplug: Boolean,
        acPower: Boolean,
        usbPower: Boolean,
    ): Boolean {
        if (snapshot.level != level) return false
        if (snapshot.status != status) return false
        if (unplug) {
            if (snapshot.acPowered == true) return false
            if (snapshot.usbPowered == true) return false
        } else {
            if (snapshot.acPowered != null && snapshot.acPowered != acPower) return false
            if (snapshot.usbPowered != null && snapshot.usbPowered != usbPower) return false
        }
        return true
    }

    // ── 机型（设备名 / 蓝牙名，settings 官方通道）──────────────────────

    /** 设备名写入：读回逐字相等；回滚恢复下发前原值（未设则删除）。 */
    suspend fun deviceName(
        runner: ActionRunner,
        gateway: ShellGateway,
        newName: String,
    ): EffectState<String> {
        val expected = newName.trim()
        val previous = readSettingRaw(gateway, DeviceIdentityCommands.readDeviceName())
        val action = VerifiedAction(
            id = "disguise.device-name",
            scope = DEVICE_NAME_SCOPE,
            apply = { execOrThrow(gateway, DeviceIdentityCommands.setDeviceName(expected)) },
            verify = { readSettingRaw(gateway, DeviceIdentityCommands.readDeviceName()) },
            rollback = {
                when (previous) {
                    null, SETTINGS_NULL -> gateway.exec(DeviceIdentityCommands.resetDeviceName())
                    else -> gateway.exec(DeviceIdentityCommands.setDeviceName(previous))
                }
            },
            expect = { it == expected },
        )
        return runner.run(action)
    }

    /**
     * 设备名恢复：删除覆写项；读回「未设（null 字面量）/ 出厂默认 / 任意非原值」
     * 即视为覆写已消失（部分 ROM 删除后回退出厂名，不是失败）。此前本就未设
     * → 无事可做且不删别人的值（期间出现的新值非本动作所写）。
     */
    suspend fun deviceNameReset(
        runner: ActionRunner,
        gateway: ShellGateway,
    ): EffectState<String> {
        val previous = readSettingRaw(gateway, DeviceIdentityCommands.readDeviceName())
        val action = VerifiedAction(
            id = "disguise.device-name-reset",
            scope = DEVICE_NAME_SCOPE,
            apply = {
                if (previous != null && previous != SETTINGS_NULL) {
                    execOrThrow(gateway, DeviceIdentityCommands.resetDeviceName())
                }
            },
            verify = { readSettingRaw(gateway, DeviceIdentityCommands.readDeviceName()) },
            rollback = {
                if (previous != null && previous != SETTINGS_NULL) {
                    gateway.exec(DeviceIdentityCommands.setDeviceName(previous))
                }
            },
            expect = { it != previous || previous == SETTINGS_NULL },
        )
        return runner.run(action)
    }

    /** 蓝牙名写入：读回逐字相等；回滚恢复下发前原值（未设则删除）。 */
    suspend fun bluetoothName(
        runner: ActionRunner,
        gateway: ShellGateway,
        newName: String,
    ): EffectState<String> {
        val expected = newName.trim()
        val previous = readSettingRaw(gateway, DeviceIdentityCommands.readBluetoothName())
        val action = VerifiedAction(
            id = "disguise.bluetooth-name",
            scope = BLUETOOTH_NAME_SCOPE,
            apply = { execOrThrow(gateway, DeviceIdentityCommands.setBluetoothName(expected)) },
            verify = { readSettingRaw(gateway, DeviceIdentityCommands.readBluetoothName()) },
            rollback = {
                when (previous) {
                    null, SETTINGS_NULL -> gateway.exec(DeviceIdentityCommands.resetBluetoothName())
                    else -> gateway.exec(DeviceIdentityCommands.setBluetoothName(previous))
                }
            },
            expect = { it == expected },
        )
        return runner.run(action)
    }

    /** 蓝牙名恢复：删除覆写项；读回语义与 [deviceNameReset] 同（未设 / 非原值即成功）。 */
    suspend fun bluetoothNameReset(
        runner: ActionRunner,
        gateway: ShellGateway,
    ): EffectState<String> {
        val previous = readSettingRaw(gateway, DeviceIdentityCommands.readBluetoothName())
        val action = VerifiedAction(
            id = "disguise.bluetooth-name-reset",
            scope = BLUETOOTH_NAME_SCOPE,
            apply = {
                if (previous != null && previous != SETTINGS_NULL) {
                    execOrThrow(gateway, DeviceIdentityCommands.resetBluetoothName())
                }
            },
            verify = { readSettingRaw(gateway, DeviceIdentityCommands.readBluetoothName()) },
            rollback = {
                if (previous != null && previous != SETTINGS_NULL) {
                    gateway.exec(DeviceIdentityCommands.setBluetoothName(previous))
                }
            },
            expect = { it != previous || previous == SETTINGS_NULL },
        )
        return runner.run(action)
    }

    // ── 连接性真实开关（飞行模式 / 移动数据 / Wi-Fi）────────────────────

    /** 连接性开关三件（与系统快捷设置等价，读回 settings get 对应 key）。 */
    enum class ConnectivityToggle(val label: String) {
        AIRPLANE("飞行模式"),
        MOBILE_DATA("移动数据"),
        WIFI("Wi-Fi"),
    }

    /** 连接性切换：apply 官方通道 → verify settings get；回滚发反向命令。 */
    suspend fun connectivity(
        runner: ActionRunner,
        gateway: ShellGateway,
        toggle: ConnectivityToggle,
        enable: Boolean,
    ): EffectState<Boolean> {
        val (write, read) = when (toggle) {
            ConnectivityToggle.AIRPLANE ->
                SignalCommands.setAirplaneMode(enable) to SignalCommands.readAirplaneMode()

            ConnectivityToggle.MOBILE_DATA ->
                SignalCommands.setMobileData(enable) to SignalCommands.readMobileData()

            ConnectivityToggle.WIFI ->
                SignalCommands.setWifi(enable) to SignalCommands.readWifi()
        }
        val rollbackWrite = when (toggle) {
            ConnectivityToggle.AIRPLANE -> SignalCommands.setAirplaneMode(!enable)
            ConnectivityToggle.MOBILE_DATA -> SignalCommands.setMobileData(!enable)
            ConnectivityToggle.WIFI -> SignalCommands.setWifi(!enable)
        }
        val action = VerifiedAction(
            id = "disguise.connectivity." + toggle.name.lowercase().replace('_', '-'),
            scope = CONNECTIVITY_SCOPE,
            apply = { execOrThrow(gateway, write) },
            verify = { readFlagValue(gateway, read) },
            rollback = { gateway.exec(rollbackWrite) },
            expect = { it == enable },
        )
        return runner.run(action)
    }

    /**
     * 飞行模式回退形态（Android 8~10）：设置项 + 定向广播 —— 读回仍走
     * settings get（设置项部分），广播是否被 ROM 放行无法读回，诚实标注
     * 「以系统开关页为准」。
     */
    suspend fun connectivityLegacyAirplane(
        runner: ActionRunner,
        gateway: ShellGateway,
        enable: Boolean,
    ): EffectState<Boolean> {
        val action = VerifiedAction(
            id = "disguise.connectivity.airplane-legacy",
            scope = CONNECTIVITY_SCOPE.copy(
                honestLabel = "回退通道（设置项 + 定向广播）· 部分 ROM 广播受限，以系统开关页为准",
            ),
            apply = { execOrThrow(gateway, SignalCommands.setAirplaneModeLegacy(enable)) },
            verify = { readFlagValue(gateway, SignalCommands.readAirplaneMode()) },
            rollback = { gateway.exec(SignalCommands.setAirplaneModeLegacy(!enable)) },
            expect = { it == enable },
        )
        return runner.run(action)
    }
}
