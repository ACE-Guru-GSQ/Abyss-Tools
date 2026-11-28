package com.abyss.tools.core.shell

/**
 * Shizuku 授权请求的结构化结果（NB-SH-001）。
 *
 * 旧实现 `ShizukuMonitor.requestPermission()` 返回 Unit，且用 runCatching 吞掉
 * 一切异常 —— 用户点「立即授权」后可能毫无反应，是「授予 Shizuku 权限用不了」
 * 的直接来源。按 `dev.rikka.shizuku:api:13.1.5` 官方 README 的
 * `checkPermission(int)` 示例，请求前必须区分：binder 未送达 / pre-v11
 * 服务端 / 已授权 / 「拒绝且不再询问」/ 真正可发起请求五类前置状态。
 *
 * 本文件保持纯 Kotlin（零 Android 依赖），可进纯 JVM 单测；UI 只消费
 * [ShizukuPermissionGuide] 的映射，不重复散落判断。
 */
enum class ShizukuPermissionOutcome {
    /** 已向服务端提交请求，等待 OnRequestPermissionResultListener 回调。 */
    SUBMITTED,

    /** 当前已授权，无需再请求。 */
    ALREADY_GRANTED,

    /** binder 未收到：Shizuku 未运行 / provider 未接线 / 服务刚断开。 */
    BINDER_UNAVAILABLE,

    /** 服务端为 pre-v11（旧版 Shizuku / 部分兼容 fork），不支持 requestPermission 事务。 */
    LEGACY_SERVER,

    /** 用户曾勾选「拒绝且不再询问」：再调 requestPermission 不会弹窗，须去管理器手动放行。 */
    DENIED_PERMANENTLY,

    /** 调用本身抛异常（服务断开 / RemoteException / 厂商 ROM 拦截）。 */
    FAILED,
}

/** 结果 → 人话提示 + 下一步动作的唯一映射。 */
object ShizukuPermissionGuide {

    fun message(outcome: ShizukuPermissionOutcome): String = when (outcome) {
        ShizukuPermissionOutcome.SUBMITTED ->
            "已向 Shizuku 发起授权请求，请在弹出的对话框中点「允许」"
        ShizukuPermissionOutcome.ALREADY_GRANTED ->
            "深渊工具已获得 Shizuku 授权"
        ShizukuPermissionOutcome.BINDER_UNAVAILABLE ->
            "Shizuku 未运行或 binder 未送达：请先在 Shizuku 内启动服务，再回来授权"
        ShizukuPermissionOutcome.LEGACY_SERVER ->
            "当前 Shizuku 服务端版本过旧（低于 v11），不支持应用内授权，请升级到 Shizuku 13.x"
        ShizukuPermissionOutcome.DENIED_PERMANENTLY ->
            "此前已拒绝且勾选「不再询问」：请在 Shizuku → 授权管理 中手动允许深渊工具"
        ShizukuPermissionOutcome.FAILED ->
            "授权请求发送失败（服务端可能刚断开），请重试或重启 Shizuku 服务"
    }

    /** 是否应当顺手打开 Shizuku 管理器（而不是让用户干等一个不会出现的弹窗）。 */
    fun openManager(outcome: ShizukuPermissionOutcome): Boolean = when (outcome) {
        ShizukuPermissionOutcome.BINDER_UNAVAILABLE,
        ShizukuPermissionOutcome.DENIED_PERMANENTLY,
        ShizukuPermissionOutcome.FAILED -> true
        else -> false
    }

    /** 旧服务端无解，只能引导升级。 */
    fun openDownloadPage(outcome: ShizukuPermissionOutcome): Boolean =
        outcome == ShizukuPermissionOutcome.LEGACY_SERVER

    /** 是否属于「已成功交出去」的结果（决定诊断日志级别）。 */
    fun isDelivered(outcome: ShizukuPermissionOutcome): Boolean =
        outcome == ShizukuPermissionOutcome.SUBMITTED ||
            outcome == ShizukuPermissionOutcome.ALREADY_GRANTED
}
