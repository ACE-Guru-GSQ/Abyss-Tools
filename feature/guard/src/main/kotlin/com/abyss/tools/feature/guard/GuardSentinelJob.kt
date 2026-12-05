package com.abyss.tools.feature.guard

import android.app.job.JobParameters
import android.app.job.JobService

/**
 * 周期自愈任务（JobScheduler）：应用被普通后台清理扫掉 / 进程被系统回收后，
 * 系统按周期回调本任务，把守护服务重新拉起 —— 这是「让病毒杀不掉」的
 * 主力一环（抗普通清理，且经 setPersisted 跨重启保留）。
 *
 * 平台边界：系统级 `am force-stop` 会连本任务一并注销，此后不再回调 ——
 * 这一层抵抗不了系统级强停（见 FEAT-043 §2）。
 */
class GuardSentinelJob : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        runCatching { GuardSentinel.revive(this) }
        // 同步完成，无需异步回执；周期由 setPeriodic 自管。
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
