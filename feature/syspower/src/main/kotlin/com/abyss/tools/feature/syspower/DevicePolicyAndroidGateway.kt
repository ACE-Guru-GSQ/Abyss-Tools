package com.abyss.tools.feature.syspower

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * [DevicePolicyGateway] 的 Android 实现（FR-001：只调官方
 * DevicePolicyManager 公开 API；无隐藏 API、无反射）。
 *
 * 构造注入 receiver ComponentName —— app 壳用
 * `ComponentName(context, AbyssDeviceAdminReceiver::class.java)` 装配，
 * feature 模块不反向依赖 :app（手动 DI 同构 ShellGateway）。
 *
 * 诚实纪律：任何 SecurityException / 系统拒绝都转成人话 [PolicyOutcome]，
 * 绝不吞错成「成功」；未激活时动作一律先拒绝（FR-003 不假装生效）。
 */
class AndroidDevicePolicyGateway(
    context: Context,
    private val adminComponent: ComponentName,
    private val activateExplanation: String = DeviceAdminCatalog.ACTIVATION_IMPACT,
) : DevicePolicyGateway {

    private val appContext: Context = context.applicationContext

    private val dpm: DevicePolicyManager?
        get() = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager

    override fun identity(): DeviceAdminIdentity {
        val manager = dpm ?: return DeviceAdminIdentity.UNKNOWN
        val active = runCatching { manager.isAdminActive(adminComponent) }.getOrDefault(false)
        val owner = runCatching { manager.isDeviceOwnerApp(appContext.packageName) }.getOrDefault(false)
        return DeviceAdminIdentity(adminActive = active, deviceOwner = owner)
    }

    override fun requestActivation(): Boolean = runCatching {
        appContext.startActivity(
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, activateExplanation)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        true
    }.getOrDefault(false)

    override fun apply(op: DevicePolicyOp): PolicyOutcome {
        val manager = dpm ?: return PolicyOutcome.fail("设备策略服务不可用")
        // FR-003：未激活时所有动作就地拒绝（含 DO 系——DO 必然首先是活跃管理员）。
        if (!runCatching { manager.isAdminActive(adminComponent) }.getOrDefault(false)) {
            return PolicyOutcome.fail("设备管理员未激活")
        }
        return runCatching {
            when (op) {
                DevicePolicyOp.LockNow -> manager.lockNow()

                is DevicePolicyOp.SetCameraDisabled ->
                    manager.setCameraDisabled(adminComponent, op.disabled)

                is DevicePolicyOp.SetScreenCaptureDisabled ->
                    manager.setScreenCaptureDisabled(adminComponent, op.disabled)

                is DevicePolicyOp.SetKeyguardSecureCamera ->
                    manager.setKeyguardDisabledFeatures(
                        adminComponent,
                        if (op.disabled) DevicePolicyManager.KEYGUARD_DISABLE_SECURE_CAMERA else DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_NONE,
                    )

                is DevicePolicyOp.SetMaximumTimeToLock -> {
                    require(op.seconds >= 0) { "时限须非负：${op.seconds}" }
                    manager.setMaximumTimeToLock(adminComponent, op.seconds * 1000L)
                }

                is DevicePolicyOp.SetPasswordMinimumLength -> {
                    require(op.length in 0..16) { "密码长度须在 0..16：${op.length}" }
                    manager.setPasswordMinimumLength(adminComponent, op.length)
                }

                DevicePolicyOp.RemoveActiveAdmin ->
                    manager.removeActiveAdmin(adminComponent)

                is DevicePolicyOp.SetStatusBarDisabled -> {
                    if (Build.VERSION.SDK_INT < 34) {
                        return PolicyOutcome.fail("需 Android 14 以上（当前 API ${Build.VERSION.SDK_INT}）")
                    }
                    manager.setStatusBarDisabled(adminComponent, op.disabled)
                }

                DevicePolicyOp.WipeData -> manager.wipeData(0)
            }
            PolicyOutcome.ok(DeviceAdminCatalog.describe(op).title + " 已生效")
        }.getOrElse { e ->
            PolicyOutcome.fail(humanize(e))
        }
    }

    /** 异常 → 人话（SecurityException 常见 = 门槛不足或系统策略拒绝）。 */
    private fun humanize(e: Throwable): String = when (e) {
        is SecurityException -> "系统拒绝：${e.message ?: "权限不足"}"
        is IllegalArgumentException -> e.message ?: "参数非法"
        else -> "${e.javaClass.simpleName}：${e.message ?: "未知错误"}"
    }
}
