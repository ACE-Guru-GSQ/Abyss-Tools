package com.abyss.tools.core.plugin

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #126：`repo` 末段必须与插件 id **逐字相等**。
 *
 * 真实约定：索引里的 id 就是仓库名本身（`abyss-plugin-<name>`），所以
 * `abyss-tool/abyss-plugin-app-manager` 对应 id `abyss-plugin-app-manager`。
 * 旧实现用 `endsWith` 判定，于是把 id 写成 `app-manager`（合法 id 形态，且是末段
 * 后缀）也能过校验 —— 索引条目、安装记录、依赖解算都按 id 认插件，等于允许
 * 冒用他仓字节。这里把「逐字相等」固化成用例，并锁住补丁通道归属与 repo 末段
 * 同口径（两处判定不能各自漂移）。
 */
class ChannelPolicyRepoOwnershipTest {

    private fun entry(
        id: String,
        repo: String,
        patchChannel: String? = null,
    ) = PluginIndexEntry(
        id = id,
        name = "测试插件",
        repo = repo,
        category = "tools",
        version = "1.0.0",
        patchChannel = patchChannel,
    )

    @Test
    fun `末段逐字相等 通过`() {
        val why = ChannelPolicy.validateEntry(
            entry("abyss-plugin-app-manager", "abyss-tool/abyss-plugin-app-manager"),
        )
        assertNull("合规条目不应被拒，实测理由：$why", why)
    }

    @Test
    fun `id 只是末段后缀 拒收（旧 endsWith 会放行）`() {
        // 旧实现：repo.endsWith("app-manager") 成立 → 放行；
        // 新实现：末段 abyss-plugin-app-manager ≠ app-manager → 拒收
        val why = ChannelPolicy.validateEntry(
            entry("app-manager", "abyss-tool/abyss-plugin-app-manager"),
        )
        assertNotNull("子串冒充必须被拒", why)
        assertTrue("拒收理由要说清是逐字相等问题 → $why", why!!.contains("逐字相等"))
    }

    @Test
    fun `末段多出尾巴 拒收`() {
        assertNotNull(
            ChannelPolicy.validateEntry(
                entry("abyss-plugin-app-manager", "abyss-tool/abyss-plugin-app-manager-v2"),
            ),
        )
    }

    @Test
    fun `补丁通道必须落在同一个末段仓库`() {
        val ok = entry(
            "abyss-plugin-app-manager",
            "abyss-tool/abyss-plugin-app-manager",
            "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-app-manager/main/patches/index.json",
        )
        val whyOk = ChannelPolicy.validateEntry(ok)
        assertNull("合规条目不应被拒，实测理由：$whyOk", whyOk)

        val foreign = entry(
            "abyss-plugin-app-manager",
            "abyss-tool/abyss-plugin-app-manager",
            "https://raw.githubusercontent.com/abyss-tool/abyss-plugin-old-app-manager/main/patches/index.json",
        )
        assertNotNull("别人的补丁通道不能被认领", ChannelPolicy.validateEntry(foreign))
    }
}